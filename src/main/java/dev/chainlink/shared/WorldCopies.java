package dev.chainlink.shared;

import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.world.CopyReceiver;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.core.world.WorldVersion;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.CopyMessages.Ask;
import dev.chainlink.shared.CopyMessages.Offer;
import dev.chainlink.shared.CopyMessages.Piece;
import dev.chainlink.shared.CopyMessages.Progress;
import dev.chainlink.shared.CopyMessages.State;
import net.minecraft.FileUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * The shared worlds on this computer, in {@code chainlink-worlds} next to {@code saves}, and the member's side of
 * fetching a copy from the host. A copy is only fetched after the player says yes, having seen its size.
 *
 * <p>File work runs on one worker thread; fields marked "worker" belong to it.
 */
public final class WorldCopies {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/shared");
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Chain Link world copies");
        t.setDaemon(true);
        return t;
    });
    /** How much a copy may always grow without asking the player again. */
    private static final long GROWTH = 512L << 20;
    /** One store object per world, so its lock covers everyone who uses it. */
    private static final Map<UUID, WorldStore> STORES = new ConcurrentHashMap<>();

    /** Worlds the player agreed to host, so their copy is fetched without asking again. Worker. */
    private static final Set<UUID> AGREED = new java.util.HashSet<>();

    /** The offer waiting for the player's yes or no. Client thread. */
    private static Offer asking;
    private static CopyReceiver receiver; // worker
    private static Progress lastSent; // worker
    private static boolean announced; // worker

    private WorldCopies() {}

    // ---- on this computer ----

    public static Path root() {
        return FMLPaths.GAMEDIR.get().resolve("chainlink-worlds");
    }

    /** Where a world's copies are, with what else Chain Link knows about it. */
    public static Path folder(UUID world) {
        return root().resolve(world.toString());
    }

    public static WorldStore store(UUID world) {
        return STORES.computeIfAbsent(world, id -> new WorldStore(folder(id), Clock.systemUTC()));
    }

    /** Whether there can be copies of any world on this computer. Quick, so it can be asked while a screen opens. */
    public static boolean any() {
        try (var worlds = Files.list(root())) {
            return worlds.findAny().isPresent();
        } catch (IOException e) {
            return false;
        }
    }

    /** A shared world with copies on this computer. */
    public record World(UUID id, String name, List<WorldStore.Copy> copies) {}

    /** Reads what's on this computer. Completes on the client thread. */
    public static CompletableFuture<List<World>> list() {
        return CompletableFuture.supplyAsync(WorldCopies::read, WORKER).thenApplyAsync(l -> l, Minecraft.getInstance());
    }

    static List<World> read() { // worker
        List<World> out = new ArrayList<>();
        if (!Files.isDirectory(root())) return out;
        try (Stream<Path> found = Files.list(root())) {
            for (Path p : found.toList()) {
                try {
                    UUID id = UUID.fromString(p.getFileName().toString());
                    List<WorldStore.Copy> copies = store(id).copies();
                    if (!copies.isEmpty()) out.add(new World(id, about(id).getProperty("name", "?"), copies));
                } catch (IllegalArgumentException | IOException skip) {
                    LOG.debug("Skipping {}", p.getFileName());
                }
            }
        } catch (IOException e) {
            LOG.warn("Couldn't list the shared worlds: {}", e.toString());
        }
        out.sort(java.util.Comparator.comparing(w -> w.name().toLowerCase(java.util.Locale.ROOT)));
        return out;
    }

    /** The newest copy of a world, if there is one. Completes on the client thread. */
    public static CompletableFuture<Optional<WorldStore.Copy>> newest(UUID world) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return store(world).latest();
            } catch (IOException e) {
                LOG.warn("Couldn't look for a copy: {}", e.toString());
                return Optional.<WorldStore.Copy>empty();
            }
        }, WORKER).thenApplyAsync(c -> c, Minecraft.getInstance());
    }

    /**
     * Puts a copy into Singleplayer as a new, ordinary world. Completes on the client thread with the new world's
     * name, or empty when it didn't work.
     */
    public static CompletableFuture<Optional<String>> restore(World world, WorldStore.Copy copy) {
        Path saves = Minecraft.getInstance().getLevelSource().getBaseDir();
        String wanted = Component.translatable("chainlink.copies.restored_name", world.name()).getString();
        return CompletableFuture.supplyAsync(() -> {
            try {
                Files.createDirectories(saves);
                String free = FileUtil.findAvailableName(saves, wanted, "");
                Path folder = saves.resolve(free);
                // A second copy's folder ends in (1), and its name should too. Otherwise keep the name as written:
                // the folder's can have characters replaced.
                String name = free.startsWith(wanted) ? free : wanted;
                store(world.id()).restore(copy, folder);
                NewerWorld.refuseCopy(folder);
                rename(folder, name);
                return Optional.of(name);
            } catch (Throwable t) {
                LOG.error("Couldn't restore a shared world: {}", t.toString());
                return Optional.<String>empty();
            }
        }, WORKER).thenApplyAsync(r -> r, Minecraft.getInstance());
    }

    /** Its own name, and nobody's inventory but each player's own. */
    private static void rename(Path world, String name) throws IOException {
        HostedWorlds.prepare(world);
        Path levelDat = world.resolve("level.dat");
        CompoundTag root = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap());
        root.getCompound("Data").putString("LevelName", name);
        NbtIo.writeCompressed(root, levelDat);
    }

    /** Removes all copies of a world from this computer. Completes on the client thread. */
    public static CompletableFuture<Boolean> delete(UUID world) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (receiver != null && receiver.offer().version().world().equals(world)) receiver = null;
                store(world).deleteAll();
                return true;
            } catch (IOException e) {
                LOG.warn("Couldn't delete a shared world's copies: {}", e.toString());
                return false;
            }
        }, WORKER).thenApplyAsync(r -> r, Minecraft.getInstance());
    }

    // ---- what the player chose for each world ----

    private static Path aboutFile(UUID world) {
        return root().resolve(world.toString()).resolve("about.properties");
    }

    private static synchronized Properties about(UUID world) {
        Properties p = new Properties();
        Path f = aboutFile(world);
        if (Files.isRegularFile(f)) {
            try (Reader in = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                p.load(in);
            } catch (IOException | IllegalArgumentException e) {
                LOG.debug("Ignoring a damaged {}", f);
            }
        }
        return p;
    }

    private static synchronized void remember(UUID world, String key, String value) {
        Properties p = about(world);
        if (value.equals(p.getProperty(key))) return;
        p.setProperty(key, value);
        try {
            Files.createDirectories(aboutFile(world).getParent());
            try (Writer out = Files.newBufferedWriter(aboutFile(world), StandardCharsets.UTF_8)) {
                p.store(out, null);
            }
        } catch (IOException e) {
            LOG.warn("Couldn't save a choice about a shared world: {}", e.toString());
        }
    }

    public static void setName(UUID world, String name) {
        remember(world, "name", name);
    }

    // ---- fetching (from the host's game) ----

    static void onOffer(Offer offer) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSingleplayerServer() != null) return;
        asking = null;
        WORKER.execute(() -> {
            lastSent = null; // the host needs to hear about this copy, even if the answer is the same
            try {
                CopyReceiver.Offer o = read(offer);
                UUID world = o.version().world();
                Optional<WorldStore.Copy> mine = store(world).latest();
                if (mine.isPresent() && o.version().relationTo(mine.get().version()) == WorldVersion.Relation.OLDER) {
                    LOG.info("The host's version is older than this computer's copy; keeping ours");
                    return;
                }
                if (AGREED.contains(world)) {
                    setName(world, clean(offer.world()));
                    agree(world, o.bytes());
                    fetch(o);
                    return;
                }
                Properties about = about(world);
                if ("no".equals(about.getProperty("keep"))) {
                    tell(new Progress(State.DECLINED, 0));
                    return;
                }
                // Worlds grow, new ones quickly. Asked again only when it's far bigger than what the player agreed to,
                // so the question doesn't come up just as the host is leaving.
                long agreed = Long.parseLong(about.getProperty("agreedBytes", "-1"));
                if (agreed >= 0 && o.bytes() <= Math.max(agreed * 2, agreed + GROWTH)) {
                    fetch(o);
                    return;
                }
                tell(new Progress(State.ASKED, 0));
                mc.execute(() -> {
                    asking = offer;
                    ChainLinkClient.askToKeepCopy(clean(offer.world()), size(offer.bytes()));
                });
            } catch (Throwable t) {
                failed(t);
            }
        });
    }

    /** Keeps a copy of this world from now on, without asking until it's far bigger than this. */
    static void agree(UUID world, long bytes) {
        remember(world, "keep", "yes");
        remember(world, "agreedBytes", Long.toString(bytes));
    }

    /** The player said yes to hosting this world, which takes the newest copy. */
    static void agreeToHost(UUID world) {
        WORKER.execute(() -> AGREED.add(world));
    }

    private static CopyReceiver.Offer read(Offer o) {
        return new CopyReceiver.Offer(WorldVersion.decode(o.version()), o.listId(), o.listSize(), o.bytes());
    }

    /** The player's answer to the question in chat. Returns false when nothing was being asked. */
    public static boolean answer(boolean keep) {
        Offer offer = asking;
        asking = null;
        if (offer == null) return false;
        WORKER.execute(() -> {
            try {
                CopyReceiver.Offer o = read(offer);
                UUID world = o.version().world();
                setName(world, clean(offer.world()));
                if (!keep) {
                    remember(world, "keep", "no");
                    tell(new Progress(State.DECLINED, 0));
                    return;
                }
                agree(world, o.bytes());
                fetch(o);
            } catch (Throwable t) {
                failed(t);
            }
        });
        return true;
    }

    private static void fetch(CopyReceiver.Offer offer) throws IOException { // worker
        receiver = new CopyReceiver(store(offer.version().world()), offer, (sha, offset) -> send(new Ask(sha, offset)));
        report(receiver.start(System.currentTimeMillis()));
    }

    static void onPiece(Piece p) {
        WORKER.execute(() -> {
            if (receiver == null) return;
            try {
                report(receiver.piece(p.sha256(), p.offset(), p.bytes(), System.currentTimeMillis()));
            } catch (Throwable t) {
                failed(t);
            }
        });
    }

    private static void report(Optional<WorldStore.Copy> done) throws IOException { // worker
        if (done.isEmpty()) {
            long all = Math.max(1, receiver.offer().bytes());
            tell(new Progress(State.COPYING, (int) Math.min(99, 100 - receiver.remaining() * 100 / all)));
            return;
        }
        UUID world = receiver.offer().version().world();
        receiver = null;
        tell(new Progress(State.DONE, 100));
        store(world).prune(ChainLinkSettings.get().worldBackups(), Set.of());
        LOG.info("The copy of the shared world is up to date ({} MB)", done.get().bytes() >> 20);
        if (announced) return;
        announced = true; // once per visit, not for every update
        String name = about(world).getProperty("name", "?");
        Minecraft.getInstance().execute(() -> ChainLinkClient.say(Component.translatable("chainlink.copies.done", name)));
    }

    private static void failed(Throwable t) { // worker
        LOG.error("Couldn't fetch the shared world's copy: {}", t.toString());
        receiver = null;
        tell(new Progress(State.FAILED, 0));
        Minecraft.getInstance().execute(() -> ChainLinkClient.say(Component.translatable("chainlink.copies.failed")));
    }

    private static void tell(Progress p) { // worker
        if (p.equals(lastSent)) return;
        lastSent = p;
        send(p);
    }

    static void send(CustomPacketPayload message) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && connection.hasChannel(message.type())) connection.send(message);
    }

    /** Every second from the client tick. */
    public static void tick() {
        WORKER.execute(() -> {
            if (receiver != null) receiver.tick(System.currentTimeMillis());
        });
    }

    /** Left the world. What already arrived is kept for next time. */
    public static void onDisconnected() {
        asking = null;
        WORKER.execute(() -> {
            receiver = null;
            lastSent = null;
            announced = false;
            AGREED.clear();
        });
    }

    // ---- text ----

    /** A world name from another computer, safe to show. */
    static String clean(String name) {
        String s = name.replaceAll("[\\p{Cntrl}\u00a7]", "").strip();
        return s.isEmpty() ? "?" : s;
    }

    public static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(java.util.Locale.getDefault(), "%.1f GB", bytes / (double) (1L << 30));
        return Math.max(1, bytes >> 20) + " MB";
    }
}
