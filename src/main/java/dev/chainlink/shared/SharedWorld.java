package dev.chainlink.shared;

import dev.chainlink.core.world.WorldFiles;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.core.world.WorldVersion;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.CopyMessages.Ask;
import dev.chainlink.shared.CopyMessages.Offer;
import dev.chainlink.shared.CopyMessages.Piece;
import dev.chainlink.shared.CopyMessages.Progress;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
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
 * The host's side of a shared world: takes a copy of the open world every few minutes while a member is playing, and
 * once more when the world closes, and sends members the parts they don't have.
 *
 * <p>One object per loaded shared world. Everything runs on the server thread, except reading and hashing files,
 * which has its own thread.
 */
public final class SharedWorld {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/shared");
    private static final long COPY_EVERY_MS = TimeUnit.MINUTES.toMillis(10);
    private static final long RETRY_MS = TimeUnit.MINUTES.toMillis(1);
    /** For all members together, so play stays smooth on an ordinary home connection. */
    private static final int BYTES_PER_TICK = 512 * 1024 / 20;
    private static final int MAX_ASKS = 64;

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
        if (++ticks % 20 != 0 || stopping || copying || System.currentTimeMillis() < nextCopyAt) return;
        boolean someone = false;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) someone |= canCopy(p);
        if (someone) startCopy();
    }

    private boolean canCopy(ServerPlayer p) {
        return shared.members().containsKey(p.getUUID()) && !server.isSingleplayerOwner(p.getGameProfile())
                && p.connection.hasChannel(Offer.TYPE);
    }

    // ---- copying ----

    /**
     * Saves the world, then copies its files while chunk saving is paused, the way backup tools use
     * {@code /save-off}: the files on disk stay as they were at one moment while play goes on.
     */
    private void startCopy() {
        copying = true;
        nextCopyAt = System.currentTimeMillis() + COPY_EVERY_MS;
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
            return;
        }
        WorldVersion version = shared.version();
        Set<String> inUse = new HashSet<>(sendable);
        worker.execute(() -> {
            WorldStore.Copy made = null;
            Set<String> files = new HashSet<>();
            try {
                made = store.capture(folder, version, () -> stopping);
                files.add(made.id());
                for (WorldFiles.Entry e : store.files(made).entries()) files.add(e.sha256());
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
            });
        });
    }

    private void copied(WorldStore.Copy copy, Set<String> files) {
        if (latest != null && latest.id().equals(copy.id())) return;
        latest = copy;
        sendableBefore = sendable;
        sendable = files;
        LOG.info("Copied the shared world: {} files, {} MB", files.size() - 1, copy.bytes() >> 20);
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
        allowance = Math.min(allowance + BYTES_PER_TICK, BYTES_PER_TICK * 4L);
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
