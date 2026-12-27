package dev.chainlink.shared;

import dev.chainlink.core.world.SharedInfo;
import dev.chainlink.core.world.WorldFiles;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.core.world.WorldVersion;
import dev.chainlink.host.WorldAllowLists;
import dev.chainlink.mods.LocalMods;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.CopyMessages.Ask;
import dev.chainlink.shared.CopyMessages.DriveAnswer;
import dev.chainlink.shared.CopyMessages.DriveAsk;
import dev.chainlink.shared.CopyMessages.HostAnswer;
import dev.chainlink.shared.CopyMessages.HostAsk;
import dev.chainlink.shared.CopyMessages.InDrive;
import dev.chainlink.shared.CopyMessages.InWorld;
import dev.chainlink.shared.CopyMessages.Moving;
import dev.chainlink.shared.CopyMessages.Offer;
import dev.chainlink.shared.CopyMessages.Piece;
import dev.chainlink.shared.CopyMessages.Progress;
import dev.chainlink.sync.SharedCloud;
import dev.chainlink.ui.OreToast;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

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

    /** Only to leave out what can't be one. Google checks the rest. */
    private static final Pattern ADDRESS = Pattern.compile("[^\\s@\\p{Cntrl}]{1,64}@[^\\s@\\p{Cntrl}]{3,189}");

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
    /** When the last copy was finished or given up on. The first one counts from when the world was opened. */
    private long lastCopyAt = System.currentTimeMillis();
    /** Written into every copy, see {@link SharedInfo#session}. */
    private final UUID session = UUID.randomUUID();
    /** Members playing now who can get a copy, with their names. */
    private volatile Map<UUID, String> reachable = Map.of();
    private boolean leaving, leavingCopied, leavingFailed;
    private volatile Leaving leavingState;
    /** While leaving: when each member's copy last moved. */
    private final Map<UUID, Long> movedAt = new java.util.HashMap<>();
    /** Members who asked for the newest copy's file list, so what they report is about that copy. */
    private final Set<UUID> askedLatest = new HashSet<>();
    private long offeredAt;
    /** Members whose Google account is being let in. */
    private final Set<UUID> sharingWith = new HashSet<>();
    private WorldStore.Copy latest;
    /** Files of the newest copy and the one before it, which someone may still be fetching. */
    private Set<String> sendable = Set.of(), sendableBefore = Set.of();
    private long allowance;
    private int ticks;
    /** The newest copy is of the version being played now, so playing on has to make a new version. */
    private boolean copiedThisVersion;
    /** The host is on the way out, so nothing more is played here. */
    private boolean closing;
    private Run run;
    private volatile HandOver handOver;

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

    /**
     * Copies that are on their way continue while the world is open.
     *
     * @param playOn the host goes on playing in this world, and isn't about to close it
     */
    public static void stopLeaving(boolean playOn) {
        SharedWorld s = current;
        if (s == null) return;
        s.server.execute(() -> {
            s.leaving = false;
            s.leavingState = null;
            s.closing = !playOn;
            if (!s.copying) s.playOn();
        });
    }

    /**
     * Friends may have a copy of this version now and could host it. What's played from here on is a new version, so
     * that the two can be told apart.
     */
    private void playOn() {
        if (!copiedThisVersion || stopping || closing || leaving || run != null) return;
        SharedWorldFile next = new SharedWorldFile(shared.version().next(), shared.members());
        try {
            next.write(folder);
            shared = next;
            copiedThisVersion = false;
        } catch (IOException e) {
            LOG.error("Couldn't note the new version of this world", e);
        }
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
                current.tellEveryone(true);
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
                s.failHandOver(Problem.STOPPED);
                s.shared.turnOff(s.folder);
                s.tellEveryone(false);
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
            if (player != null) s.tell(player, true);
            if (!member) {
                s.asks.remove(id);
                s.progress.remove(id);
                SharedCloud.remove(s.shared.version().world(), id);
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
        if (s == null || s.server != player.server) return;
        s.tell(player, true);
        s.offerTo(player);
    }

    public static void onPlayerLeft(ServerPlayer player) {
        SharedWorld s = current;
        if (s == null || s.server != player.server) return;
        s.asks.remove(player.getUUID());
        s.progress.remove(player.getUUID());
        s.askedLatest.remove(player.getUUID());
        s.updateReachable(player);
        if (s.run != null && s.run.to.equals(player.getUUID())) s.failHandOver(Problem.LEFT);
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
            s.writeInfo();
            WorldStore.Copy copy = s.store.capture(s.folder, s.shared.version(), () -> false);
            WorldCopies.agree(s.shared.version().world(), copy.bytes()); // so it stays up to date when a friend hosts
            s.store.prune(ChainLinkSettings.get().worldBackups(), Set.of());
            LOG.info("Copied the shared world after closing it");
            SharedCloud.closed(copy.version().world(), copy.version());
        } catch (Throwable t) {
            LOG.error("Couldn't copy the shared world after closing it: {}", t.toString());
        }
    }

    private void tick() {
        send();
        ticks++;
        if (leaving && ticks % 5 == 0) leavingState = leavingNow();
        if (run != null && ticks % 5 == 0) handOverTick();
        if (ticks % 20 != 0) return;
        updateReachable(null);
        if (stopping || copying || reachable.isEmpty() || System.currentTimeMillis() < nextCopyAt) return;
        if (latest == null) findLatest();
        else if (timeToCopy()) startCopy();
    }

    /**
     * Whether friends' copies are due for an update during play, if the host turned that on. Waits until everyone has
     * the one before, so a slow connection still gets a complete copy.
     */
    private boolean timeToCopy() {
        int minutes = ChainLinkSettings.get().copyMinutes();
        if (minutes == 0 || leaving || closing || run != null) return false;
        if (System.currentTimeMillis() - lastCopyAt < TimeUnit.MINUTES.toMillis(minutes)) return false;
        List<UUID> friends = reachable.keySet().stream().filter(this::wantsCopy).toList();
        return !friends.isEmpty() && friends.stream().allMatch(id -> hasLatest(id) || stuck(id));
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
        List<Friend> friends = new ArrayList<>();
        boolean done = true;
        for (var e : reachable.entrySet()) {
            UUID id = e.getKey();
            if (!wantsCopy(id)) continue;
            Progress p = progress.get(id);
            boolean has = hasLatest(id);
            if (!has && stuck(id)) continue;
            friends.add(new Friend(e.getValue(), p == null ? 0 : Math.min(99, p.percent()), has));
            done &= has;
        }
        return new Leaving(false, false, done, friends);
    }

    /** Whether this member has the newest copy, and didn't just say so about the one before. */
    private boolean hasLatest(UUID id) {
        Progress p = progress.get(id);
        return p != null && p.state() == CopyMessages.State.DONE
                && (askedLatest.contains(id) || System.currentTimeMillis() - offeredAt > LATE_MS);
    }

    private boolean stuck(UUID id) {
        return System.currentTimeMillis() - Math.max(offeredAt, movedAt.getOrDefault(id, 0L)) > STUCK_MS;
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
        Run forRun = run;
        List<ServerLevel> paused = new ArrayList<>();
        try {
            writeInfo();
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
            if (forRun != null) failHandOver(Problem.COPY);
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
                lastCopyAt = System.currentTimeMillis();
                if (done == null) nextCopyAt = System.currentTimeMillis() + RETRY_MS;
                else if (forRun != null && run == forRun) copiedFor(forRun, done, files);
                else copied(done, files);
                copiedThisVersion |= done != null;
                if (done == null && forRun != null && run == forRun) failHandOver(Problem.COPY);
                if (forLeaving) {
                    leavingCopied = done != null;
                    leavingFailed = done == null;
                } else if (leaving && !stopping) {
                    startCopy(); // the host started leaving while this one was being made
                }
                playOn();
            });
        });
    }

    /** Returns false when it's the same as the copy before it, so there's nothing new to offer. */
    private boolean copied(WorldStore.Copy copy, Set<String> files) {
        offeredAt = System.currentTimeMillis();
        if (latest != null && latest.id().equals(copy.id())) return false;
        askedLatest.clear();
        latest = copy;
        sendableBefore = sendable;
        sendable = files;
        LOG.info("Newest copy of the shared world: {} files, {} MB", files.size() - 1, copy.bytes() >> 20);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) offerTo(p);
        return true;
    }

    private void offerTo(ServerPlayer p) {
        if (latest == null || stopping || !canCopy(p)) return;
        asks.remove(p.getUUID());
        PacketDistributor.sendToPlayer(p, new Offer(shortName(),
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
        int perTick = leaving || run != null ? BYTES_PER_TICK_LEAVING : BYTES_PER_TICK;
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

    // ---- what friends know about this world ----

    private void tellEveryone(boolean isShared) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) tell(p, isShared);
    }

    private void tell(ServerPlayer p, boolean isShared) {
        if (server.isSingleplayerOwner(p.getGameProfile()) || !p.connection.hasChannel(InWorld.TYPE)) return;
        boolean mayHost = isShared && shared.members().containsKey(p.getUUID());
        PacketDistributor.sendToPlayer(p, new InWorld(shared.version().world(), shortName(), hostName(), mayHost));
        if (mayHost) tellAboutDrive(p);
    }

    private void tellAboutDrive(ServerPlayer p) {
        if (!p.connection.hasChannel(InDrive.TYPE)) return;
        UUID world = shared.version().world();
        SharedCloud.link(world).ifPresent(l -> PacketDistributor.sendToPlayer(p, new InDrive(world, l.file(), l.keeper())));
    }

    /** The world has just been put in Google Drive: tells the members who are playing. */
    public static void nowInDrive() {
        SharedWorld s = current;
        if (s == null) return;
        s.server.execute(() -> {
            for (ServerPlayer p : s.server.getPlayerList().getPlayers()) {
                if (s.shared.members().containsKey(p.getUUID()) && !s.server.isSingleplayerOwner(p.getGameProfile())) s.tellAboutDrive(p);
            }
        });
    }

    /** A member wants to use the world in Google Drive too. The host picked them already, so there's no question. */
    static void onDriveAsk(ServerPlayer player, DriveAsk ask) {
        SharedWorld s = current;
        UUID id = player.getUUID();
        if (s == null || s.server != player.server || !s.shared.members().containsKey(id)) return;
        UUID world = s.shared.version().world();
        if (!world.equals(ask.world()) || !ADDRESS.matcher(ask.address()).matches() || !s.sharingWith.add(id)) return;
        String name = player.getGameProfile().getName();
        SharedCloud.share(world, id, ask.address(), (ok, problem) -> {
            if (problem == null) OreToast.info(Component.translatable("chainlink.cloud.title"), Component.translatable("chainlink.cloud.shared", name));
            else OreToast.info(Component.translatable("chainlink.cloud.title"), problem.text());
            s.server.execute(() -> {
                s.sharingWith.remove(id);
                ServerPlayer p = s.server.getPlayerList().getPlayer(id);
                if (p != null) PacketDistributor.sendToPlayer(p, new DriveAnswer(problem == null));
            });
        });
    }

    private String shortName() {
        String name = server.getWorldData().getLevelName();
        return name.substring(0, Math.min(60, name.length()));
    }

    private String hostName() {
        var host = server.getSingleplayerProfile();
        return host == null ? "?" : host.getName();
    }

    /** What the next host needs, written into the world so it's part of the copy. */
    private void writeInfo() {
        try {
            var profile = server.getSingleplayerProfile();
            SharedInfo.Player host = new SharedInfo.Player(profile.getId(), profile.getName());
            List<SharedInfo.Player> members = new ArrayList<>(List.of(host)), allowed = new ArrayList<>();
            shared.members().forEach((id, name) -> add(members, id, name));
            WorldAllowLists.saved(server).forEach(p -> add(allowed, p.id(), p.name()));
            Files.writeString(folder.resolve(SharedInfo.FILE),
                    new SharedInfo(host, members, allowed, session, LocalMods.get().forOthers().encode()).encode(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            LOG.error("Couldn't write down who shares this world; friends can restore it but not host it", e);
        }
    }

    private static void add(List<SharedInfo.Player> to, UUID id, String name) {
        try {
            to.add(new SharedInfo.Player(id, name));
        } catch (IllegalArgumentException odd) {
            LOG.debug("Leaving out a player whose name isn't a Minecraft name");
        }
    }

    // ---- handing over ----

    public enum Phase {
        /** Waiting for the friend's yes. */
        ASKING,
        /** They're getting the newest copy while everyone plays on. */
        COPYING,
        /** Everyone else has left, and the last changes are on their way. */
        LAST,
        /** They have everything, so this computer can let go. */
        DONE
    }

    /** Why it didn't work. The host still has the world. */
    public enum Problem { NO, NO_ANSWER, LEFT, COPY, STUCK, STOPPED }

    /** @param problem null while it's going well */
    public record HandOver(String name, Phase phase, int percent, Problem problem) {}

    static final long ANSWER_MS = TimeUnit.MINUTES.toMillis(1);
    /** Time for the others' games to leave by themselves. */
    private static final long GOODBYE_MS = 4_000;
    /** An answer that was already on its way when a copy was offered has arrived by then. */
    private static final long SURE_MS = 1_500;

    /** The hand-over that's going on. Server thread. */
    private static final class Run {
        final UUID to;
        final String name;
        Phase phase = Phase.ASKING;
        long since = System.currentTimeMillis();
        boolean copyStarted, copied;

        Run(UUID to, String name) {
            this.to = to;
            this.name = name;
        }

        void next(Phase phase) {
            this.phase = phase;
            since = System.currentTimeMillis();
            copyStarted = false;
            copied = false;
        }
    }

    /** Null when nothing is being handed over. */
    public static HandOver handOver() {
        SharedWorld s = current;
        return s == null ? null : s.handOver;
    }

    /** Whether this member is playing with a Chain Link that can take over the world. Client thread, for the screen. */
    public static boolean canHandOver(UUID id) {
        SharedWorld s = current;
        if (s == null || !s.reachable.containsKey(id)) return false;
        ServerPlayer p = s.server.getPlayerList().getPlayer(id);
        return p != null && p.connection.hasChannel(HostAsk.TYPE);
    }

    /** The world is on its way to someone else, so friends shouldn't join it here any more. */
    public static boolean movingAway() {
        HandOver h = handOver();
        return h != null && h.problem() == null && (h.phase() == Phase.LAST || h.phase() == Phase.DONE);
    }

    /** The open shared world, for friends' games to recognize. */
    public static Optional<UUID> world() {
        SharedWorld s = current;
        return s == null ? Optional.empty() : Optional.of(s.shared.version().world());
    }

    /** Asks a member to host from now on. {@link #handOver} says how it goes. */
    public static void startHandOver(UUID id, String name) {
        SharedWorld s = current;
        if (s == null) return;
        s.handOver = new HandOver(name, Phase.ASKING, 0, null);
        s.server.execute(() -> {
            s.run = new Run(id, name);
            ServerPlayer p = s.server.getPlayerList().getPlayer(id);
            if (p == null) s.failHandOver(Problem.LEFT);
            else PacketDistributor.sendToPlayer(p, new HostAsk(s.shared.version().world()));
        });
    }

    /** The host changed their mind, or has seen that it didn't work. */
    public static void stopHandOver() {
        SharedWorld s = current;
        if (s == null) return;
        s.server.execute(() -> {
            if (s.run != null && s.run.phase == Phase.DONE) return;
            s.failHandOver(Problem.STOPPED);
            s.handOver = null;
        });
    }

    static void onHostAnswer(ServerPlayer player, HostAnswer answer) {
        SharedWorld s = current;
        if (s == null || s.server != player.server || s.run == null || s.run.phase != Phase.ASKING
                || !s.run.to.equals(player.getUUID())) return;
        if (!answer.yes()) {
            s.failHandOver(Problem.NO);
            return;
        }
        s.run.next(Phase.COPYING);
    }

    private void failHandOver(Problem problem) {
        if (run == null || run.phase == Phase.DONE) return;
        handOver = new HandOver(run.name, run.phase, 0, problem);
        run = null;
        if (!copying) playOn();
    }

    private void handOverTick() {
        Run r = run;
        ServerPlayer to = server.getPlayerList().getPlayer(r.to);
        long waited = System.currentTimeMillis() - r.since;
        switch (r.phase) {
            case ASKING -> {
                if (waited > ANSWER_MS) failHandOver(Problem.NO_ANSWER);
            }
            case COPYING -> {
                if (sendNewestCopy(r)) {
                    r.next(Phase.LAST);
                    sayGoodbye(r);
                }
            }
            case LAST -> {
                boolean alone = server.getPlayerList().getPlayers().stream().allMatch(p -> staying(r, p));
                if (!alone && waited < GOODBYE_MS) break;
                if (!alone) {
                    for (ServerPlayer p : List.copyOf(server.getPlayerList().getPlayers())) if (!staying(r, p)) disconnect(p, r.name);
                }
                if (sendNewestCopy(r)) {
                    PacketDistributor.sendToPlayer(to, new Moving(shared.version().world(), r.name, true));
                    r.next(Phase.DONE);
                }
            }
            case DONE -> { }
        }
        if (run != r) return; // it failed
        Progress p = progress.get(r.to);
        handOver = new HandOver(r.name, r.phase, p == null || !r.copied ? 0 : p.percent(), null);
    }

    /** Makes a copy, then waits until the next host has it. */
    private boolean sendNewestCopy(Run r) {
        if (!r.copyStarted) {
            if (copying) return false;
            r.copyStarted = true;
            startCopy();
            return false;
        }
        if (!r.copied) return false;
        Progress p = progress.get(r.to);
        boolean aboutThisCopy = askedLatest.contains(r.to) || System.currentTimeMillis() - offeredAt > SURE_MS;
        if (p != null && p.state() == CopyMessages.State.DONE && aboutThisCopy) return true;
        if (p != null && p.state() == CopyMessages.State.FAILED) failHandOver(Problem.COPY);
        else if (stuck(r.to)) failHandOver(Problem.STUCK);
        return false;
    }

    /** The next host has to say that they have exactly this copy, even if it's the same as the one before. */
    private void copiedFor(Run r, WorldStore.Copy copy, Set<String> files) {
        progress.remove(r.to);
        ServerPlayer to = server.getPlayerList().getPlayer(r.to);
        if (!copied(copy, files) && to != null) offerTo(to);
        r.copied = true;
    }

    private boolean staying(Run r, ServerPlayer p) {
        return p.getUUID().equals(r.to) || server.isSingleplayerOwner(p.getGameProfile());
    }

    /** Friends with Chain Link go and wait for the new host. The others are told whom to ask. */
    private void sayGoodbye(Run r) {
        for (ServerPlayer p : List.copyOf(server.getPlayerList().getPlayers())) {
            if (staying(r, p)) continue;
            if (p.connection.hasChannel(Moving.TYPE)) {
                PacketDistributor.sendToPlayer(p, new Moving(shared.version().world(), r.name, false));
            } else disconnect(p, r.name);
        }
    }

    private static void disconnect(ServerPlayer p, String newHost) {
        p.connection.disconnect(Component.translatableWithFallback("chainlink.moving.kick",
                "This world is moving to %s's computer. Ask them for the new link.", newHost));
    }
}
