package dev.chainlink.shared;

import dev.chainlink.core.world.WorldFiles;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.core.world.WorldVersion;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.CopyMessages.Ask;
import dev.chainlink.shared.CopyMessages.Offer;
import dev.chainlink.shared.CopyMessages.Piece;
import dev.chainlink.shared.CopyMessages.Progress;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * The host's side of a shared world: takes a copy when the host leaves, and sends members the parts they don't have.
 * Members who missed that get the copy from the host's last session when they next join.
 *
 * <p>One object per loaded shared world. Everything runs on the server thread, except reading and hashing files,
 * which has its own thread.
 */
public final class SharedWorld {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/shared");
    private static final long RETRY_MS = TimeUnit.MINUTES.toMillis(1);
    /** For all members together, so play stays smooth on an ordinary home connection. */
    private static final int BYTES_PER_TICK = 512 * 1024 / 20;
    /** While the host waits to leave. Members only ask for a little at a time, so a slow connection isn't flooded. */
    private static final int BYTES_PER_TICK_LEAVING = 4 * 1024 * 1024 / 20;
    private static final int MAX_ASKS = 64;
    /** Someone whose copy hasn't moved for this long doesn't hold the host up any more. */
    private static final long STUCK_MS = TimeUnit.MINUTES.toMillis(1);
    /** How long an "up to date" may still be about the copy before this one. */
    private static final long LATE_MS = 5_000;

    private static volatile SharedWorld current;

    private final MinecraftServer server;
    private final Path folder;
    private final WorldStore store;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Chain Link world copy");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private final Map<UUID, Deque<Ask>> asks = new LinkedHashMap<>();
    private final Map<UUID, Progress> progress = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile SharedWorldFile shared;
    private volatile boolean stopping;
    private boolean copying;
    private long nextCopyAt;
    /** Members playing now who can get a copy, with their names. */
    private volatile Map<UUID, String> reachable = Map.of();
    private boolean leaving, leavingCopied, leavingFailed;
    private volatile Leaving leavingState;
    /** While leaving: when each member's copy last moved. */
    private final Map<UUID, Long> movedAt = new java.util.HashMap<>();
    /** Members who asked for the newest copy's file list, so what they report is about that copy. */
    private final Set<UUID> askedLatest = new HashSet<>();
    private long offeredAt;
    private WorldStore.Copy latest;
    /** Files of the newest copy and the one before it, which someone may still be fetching. */
    private Set<String> sendable = Set.of(), sendableBefore = Set.of();
    private long allowance;
    private int ticks;

    private SharedWorld(MinecraftServer server, SharedWorldFile shared) {
        this.server = server;
        this.folder = folder(server);
        // Leaves time for a copy that was just cancelled to turn saving back on.
        this.nextCopyAt = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(10);
        this.shared = shared;
        this.store = WorldCopies.store(shared.version().world());
    }

    private static Path folder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
    }

    // ---- for the screen (client thread) ----

    public static boolean isShared() {
        return current != null;
    }

    public static boolean isMember(UUID id) {
        SharedWorld s = current;
        return s != null && s.shared.members().containsKey(id);
    }

    /** How far a member's copy is, or null when their game hasn't said. */
    public static Progress progress(UUID id) {
        SharedWorld s = current;
        return s == null ? null : s.progress.get(id);
    }

    /**
     * Updating friends' copies before the host leaves.
     *
     * @param saving the copy is still being made
     * @param failed it couldn't be made
     * @param done   nobody is left to wait for
     */
    public record Leaving(boolean saving, boolean failed, boolean done, List<Friend> friends) {}

    public record Friend(String name, int percent, boolean done) {}

    /** Starts bringing friends' copies up to date. False when there's nobody playing who keeps one. */
    public static boolean startLeaving() {
        SharedWorld s = current;
        if (s == null) return false;
        boolean anyone = s.reachable.keySet().stream().anyMatch(s::wantsCopy);
        if (!anyone) return false;
        s.leavingState = new Leaving(true, false, false, List.of());
        s.server.execute(() -> {
            s.leaving = true;
            s.leavingCopied = false;
            s.leavingFailed = false;
            for (UUID id : s.reachable.keySet()) {
                ServerPlayer p = s.server.getPlayerList().getPlayer(id);
                if (p != null && s.wantsCopy(id)) {
                    p.sendSystemMessage(Component.translatable("chainlink.leaving.friend").withStyle(ChatFormatting.AQUA));
                }
            }
            if (!s.copying) s.startCopy(); // else once that one is finished
        });
        return true;
    }

    /** The host left or went on playing. Copies that are on their way continue while the world is open. */
    public static void stopLeaving() {
        SharedWorld s = current;
        if (s == null) return;
        s.server.execute(() -> {
            s.leaving = false;
            s.leavingState = null;
        });
    }

    /** Null when the host isn't leaving. */
    public static Leaving leaving() {
        SharedWorld s = current;
        return s == null ? null : s.leavingState;
    }

    /** Makes the open world a shared one. Nobody gets a copy until they are picked with {@link #setMember}. */
    public static void turnOn() {
        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            if (current != null) return;
            try {
                SharedWorldFile file = SharedWorldFile.turnOn(folder(server));
                current = new SharedWorld(server, file);
                WorldCopies.setName(file.version().world(), server.getWorldData().getLevelName());
                LOG.info("This world is now shared");
            } catch (IOException e) {
                LOG.error("Couldn't make this world shared", e);
            }
        });
    }

    /** Stops making and sending copies. Copies friends already have stay with them, and so do this computer's. */
    public static void turnOff() {
        SharedWorld s = current;
        if (s == null) return;
        s.server.execute(() -> {
            if (current != s) return;
            try {
                s.shared.turnOff(s.folder);
                s.stopping = true;
                s.worker.shutdown();
                current = null;
                LOG.info("This world is no longer shared");
            } catch (IOException e) {
                LOG.error("Couldn't stop sharing this world", e);
            }
        });
    }

    public static void setMember(UUID id, String name, boolean member) {
        SharedWorld s = current;
        if (s == null) return;
        s.server.execute(() -> {
            Map<UUID, String> members = new LinkedHashMap<>(s.shared.members());
            if (member) members.put(id, name);
            else members.remove(id);
            SharedWorldFile next = new SharedWorldFile(s.shared.version(), members);
            try {
                next.write(s.folder);
                s.shared = next;
            } catch (IOException e) {
                LOG.error("Couldn't save who gets copies", e);
                return;
            }
            ServerPlayer player = s.server.getPlayerList().getPlayer(id);
            if (!member) {
                s.asks.remove(id);
                s.progress.remove(id);
            } else if (player != null) {
                s.offerTo(player);
            }
        });
    }

    // ---- server events (server thread) ----

    public static void onServerStarted(MinecraftServer server) {
        current = null;
        if (!(server instanceof IntegratedServer)) return;
        try {
            Path folder = folder(server);
            var file = SharedWorldFile.read(folder);
            if (file.isEmpty()) return;
            // Playing changes the world, so each session is a new version.
            SharedWorldFile now = new SharedWorldFile(file.get().version().next(), file.get().members());
            now.write(folder);
            current = new SharedWorld(server, now);
            WorldCopies.setName(now.version().world(), server.getWorldData().getLevelName());
            LOG.info("Shared world, version {}", now.version().number());
        } catch (Throwable t) {
            LOG.error("Couldn't load this shared world; no copies will be made", t);
        }
    }

    public static void onPlayerJoined(ServerPlayer player) {
        SharedWorld s = current;
        if (s != null && s.server == player.server) s.offerTo(player);
    }

    public static void onPlayerLeft(ServerPlayer player) {
        SharedWorld s = current;
        if (s == null || s.server != player.server) return;
        s.asks.remove(player.getUUID());
        s.progress.remove(player.getUUID());
        s.askedLatest.remove(player.getUUID());
        s.updateReachable(player);
    }

    public static void onServerTick(MinecraftServer server) {
        SharedWorld s = current;
        if (s != null && s.server == server) s.tick();
    }

    public static void onServerStopping(MinecraftServer server) {
        SharedWorld s = current;
        if (s != null && s.server == server) s.stopping = true;
    }

    /** The world is fully saved and closed. Takes the last copy before "Saving world" goes away. */
    public static void onServerStopped(MinecraftServer server) {
        SharedWorld s = current;
        if (s == null || s.server != server) return;
        current = null;
        s.worker.shutdown();
        try {
            if (!s.worker.awaitTermination(30, TimeUnit.SECONDS)) LOG.warn("The last copy is still being written");
            s.store.capture(s.folder, s.shared.version(), () -> false);
            s.store.prune(ChainLinkSettings.get().worldBackups(), Set.of());
            LOG.info("Copied the shared world after closing it");
        } catch (Throwable t) {
            LOG.error("Couldn't copy the shared world after closing it: {}", t.toString());
        }
    }

    private void tick() {
        send();
        ticks++;
        if (leaving && ticks % 5 == 0) leavingState = leavingNow();
        if (ticks % 20 != 0) return;
        updateReachable(null);
        if (latest != null || stopping || copying || reachable.isEmpty() || System.currentTimeMillis() < nextCopyAt) return;
        findLatest();
    }

    private void updateReachable(ServerPlayer gone) {
        Map<UUID, String> now = new LinkedHashMap<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p != gone && canCopy(p)) now.put(p.getUUID(), p.getGameProfile().getName());
        }
        reachable = now;
    }

    /** False for someone who said no, hasn't answered yet, or whose computer couldn't store it. */
    private boolean wantsCopy(UUID id) {
        Progress p = progress.get(id);
        return p == null || p.state() == CopyMessages.State.COPYING || p.state() == CopyMessages.State.DONE;
    }

    private Leaving leavingNow() {
        if (leavingFailed) return new Leaving(false, true, false, List.of());
        if (!leavingCopied) return new Leaving(true, false, reachable.isEmpty(), List.of());
        long now = System.currentTimeMillis();
        List<Friend> friends = new ArrayList<>();
        boolean done = true;
        for (var e : reachable.entrySet()) {
            UUID id = e.getKey();
            if (!wantsCopy(id)) continue;
            Progress p = progress.get(id);
            boolean has = p != null && p.state() == CopyMessages.State.DONE
                    && (askedLatest.contains(id) || now - offeredAt > LATE_MS);
            if (!has && now - Math.max(offeredAt, movedAt.getOrDefault(id, 0L)) > STUCK_MS) continue;
            friends.add(new Friend(e.getValue(), p == null ? 0 : Math.min(99, p.percent()), has));
            done &= has;
        }
        return new Leaving(false, false, done, friends);
    }

    private boolean canCopy(ServerPlayer p) {
        return shared.members().containsKey(p.getUUID()) && !server.isSingleplayerOwner(p.getGameProfile())
                && p.connection.hasChannel(Offer.TYPE);
    }

    // ---- copying ----

    /**
     * Someone who may need a copy is here. Uses the one made when the world last closed, so play isn't interrupted.
     * A world that has just been shared has none yet, so one is made now and leaving only has to send what changed.
     */
    private void findLatest() {
        copying = true;
        WorldVersion version = shared.version();
        worker.execute(() -> {
            WorldStore.Copy found = null;
            Set<String> files = new HashSet<>();
            try {
                WorldStore.Copy c = store.latest().orElse(null);
                if (c != null) {
                    var relation = version.relationTo(c.version());
                    if (relation == WorldVersion.Relation.NEWER || relation == WorldVersion.Relation.SAME) {
                        files = fileIds(c);
                        found = c;
                    }
                }
            } catch (Throwable t) {
                LOG.warn("Couldn't read the last copy, making a new one: {}", t.toString());
            }
            WorldStore.Copy last = found;
            Set<String> ids = files;
            server.execute(() -> {
                copying = false;
                if (stopping || current != this) return;
                if (last != null && !leaving) copied(last, ids);
                else startCopy();
            });
        });
    }

    private Set<String> fileIds(WorldStore.Copy copy) throws IOException {
        Set<String> ids = new HashSet<>();
        ids.add(copy.id());
        for (WorldFiles.Entry e : store.files(copy).entries()) ids.add(e.sha256());
        return ids;
    }

    /**
     * Saves the world, then copies its files while chunk saving is paused, the way backup tools use
     * {@code /save-off}: the files on disk stay as they were at one moment while play goes on.
     */
    private void startCopy() {
        copying = true;
        boolean forLeaving = leaving;
        List<ServerLevel> paused = new ArrayList<>();
        try {
            server.saveEverything(true, true, true);
            for (ServerLevel level : server.getAllLevels()) {
                if (level.noSave) continue; // the host turned saving off; leave it that way
                level.noSave = true;
                paused.add(level);
            }
        } catch (Throwable t) {
            LOG.error("Couldn't save the world for a copy", t);
            paused.forEach(l -> l.noSave = false);
            copying = false;
            nextCopyAt = System.currentTimeMillis() + RETRY_MS;
            leavingFailed = forLeaving;
            return;
        }
        WorldVersion version = shared.version();
        Set<String> inUse = new HashSet<>(sendable);
        worker.execute(() -> {
            WorldStore.Copy made = null;
            Set<String> files = new HashSet<>();
            try {
                made = store.capture(folder, version, () -> stopping);
                files.addAll(fileIds(made));
                store.prune(ChainLinkSettings.get().worldBackups(), inUse);
            } catch (Throwable t) {
                if (!stopping) LOG.error("Couldn't copy the shared world: {}", t.toString());
            }
            WorldStore.Copy done = made;
            // While the server stops this may never run; it turns saving back on by itself then.
            server.execute(() -> {
                if (!stopping || current != this) paused.forEach(l -> l.noSave = false);
                copying = false;
                if (done == null) nextCopyAt = System.currentTimeMillis() + RETRY_MS;
                else copied(done, files);
                if (forLeaving) {
                    leavingCopied = done != null;
                    leavingFailed = done == null;
                } else if (leaving && !stopping) {
                    startCopy(); // the host started leaving while this one was being made
                }
            });
        });
    }

    private void copied(WorldStore.Copy copy, Set<String> files) {
        offeredAt = System.currentTimeMillis();
        if (latest != null && latest.id().equals(copy.id())) return;
        askedLatest.clear();
        latest = copy;
        sendableBefore = sendable;
        sendable = files;
        LOG.info("Newest copy of the shared world: {} files, {} MB", files.size() - 1, copy.bytes() >> 20);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) offerTo(p);
    }

    private void offerTo(ServerPlayer p) {
        if (latest == null || stopping || !canCopy(p)) return;
        asks.remove(p.getUUID());
        String name = server.getWorldData().getLevelName();
        PacketDistributor.sendToPlayer(p, new Offer(name.substring(0, Math.min(60, name.length())),
                latest.version().encode(), latest.id(), latest.listSize(), latest.bytes()));
    }

    // ---- sending ----

    static void onAsk(ServerPlayer player, Ask ask) {
        SharedWorld s = current;
        if (s == null || s.server != player.server || !s.shared.members().containsKey(player.getUUID())) return;
        if (!s.sendable.contains(ask.sha256()) && !s.sendableBefore.contains(ask.sha256())) return;
        s.movedAt.put(player.getUUID(), System.currentTimeMillis());
        if (s.latest != null && ask.sha256().equals(s.latest.id())) {
            // They're starting on this copy, so an earlier "up to date" was about the one before.
            s.askedLatest.add(player.getUUID());
            s.progress.put(player.getUUID(), new Progress(CopyMessages.State.COPYING, 0));
        }
        Deque<Ask> queue = s.asks.computeIfAbsent(player.getUUID(), id -> new ArrayDeque<>());
        if (queue.size() < MAX_ASKS) queue.add(ask);
    }

    static void onProgress(ServerPlayer player, Progress p) {
        SharedWorld s = current;
        if (s != null && s.server == player.server && s.shared.members().containsKey(player.getUUID())) {
            s.progress.put(player.getUUID(), p);
        }
    }

    /** Sends queued pieces, one member after the other, within the speed limit. */
    private void send() {
        int perTick = leaving ? BYTES_PER_TICK_LEAVING : BYTES_PER_TICK;
        allowance = Math.min(allowance + perTick, perTick * 4L);
        while (allowance > 0 && !asks.isEmpty()) {
            var next = asks.entrySet().iterator().next();
            UUID id = next.getKey();
            Deque<Ask> queue = asks.remove(id);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            Ask ask = queue.poll();
            if (player == null || ask == null) continue;
            if (!queue.isEmpty()) asks.put(id, queue); // back of the line
            try {
                byte[] bytes = store.piece(ask.sha256(), ask.offset());
                allowance -= Math.max(1024, bytes.length);
                PacketDistributor.sendToPlayer(player, new Piece(ask.sha256(), ask.offset(), bytes));
            } catch (IOException | RuntimeException e) {
                allowance -= 1024;
                LOG.warn("Couldn't send part of the shared world: {}", e.toString());
            }
        }
    }
}
