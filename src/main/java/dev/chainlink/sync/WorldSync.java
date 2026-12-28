package dev.chainlink.sync;

import com.google.gson.JsonParser;
import dev.chainlink.core.drive.DriveClient;
import dev.chainlink.core.drive.DriveClient.DriveFile;
import dev.chainlink.core.drive.DriveClient.DriveFileId;
import dev.chainlink.core.drive.DriveException;
import dev.chainlink.core.drive.DriveException.Kind;
import dev.chainlink.core.drive.DriveFolders;
import dev.chainlink.core.drive.PackName;
import dev.chainlink.core.drive.SyncRecord;
import dev.chainlink.core.drive.SyncRecord.Plan;
import dev.chainlink.core.drive.SyncRecord.Step;
import dev.chainlink.core.mods.ModCheck;
import dev.chainlink.core.mods.ModSet;
import dev.chainlink.core.world.WorldPreview;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.core.world.WorldSwap;
import dev.chainlink.core.world.WorldVersion;
import dev.chainlink.core.world.WorldZip;
import dev.chainlink.mods.LocalMods;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.NewerWorld;
import dev.chainlink.shared.WorldCopies;
import dev.chainlink.ui.OreToast;
import dev.chainlink.ui.SyncUploadScreen;
import net.minecraft.FileUtil;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Keeps the player's own worlds the same on their computers, through one zip per world in their Google Drive. A world is
 * uploaded after it closes, and before it opens Chain Link looks for a newer version. Nothing is ever merged or quietly
 * replaced: when a world was played on two computers, the player chooses and the other version stays as a backup.
 *
 * <p>Whether a world is synced is written in its own folder ({@code <world>/chainlink/sync.txt}). All file and network
 * work runs on one worker thread, so two jobs never touch a world at once.
 */
public final class WorldSync {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/sync");
    private static final int STILL_OPEN_EVERY = 5 * 60; // seconds
    /** The modpack a world was last played in. */
    private static final String PACK_FILE = "pack.txt";
    /** Chain Link's files that go along, so sharing with friends continues from the other computer. */
    private static final List<String> OURS = List.of("shared.json", "allowed.json");
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Chain Link world sync");
        t.setDaemon(true);
        return t;
    });

    /** Something going on with one world, for the screens. */
    public static final class Job {
        public final Path world;
        public final boolean upload;
        private final Work work;
        volatile int percent;
        private volatile boolean finished, cancelled;
        volatile Problem problem;

        private Job(Path world, boolean upload, Work work) {
            this.world = world;
            this.upload = upload;
            this.work = work;
        }

        /** A world synced on this computer whose file in Drive is gone: trying again puts a new one there. */
        public boolean uploadsAgain() {
            return upload && problem == Problem.MISSING && record(world).isPresent();
        }

        /** Only from a button the player pressed, since a file they deleted comes back this way. */
        public Job again() {
            return run(world, upload, uploadsAgain() ? WorldSync::continueSync : work);
        }

        boolean cancelled() {
            return cancelled;
        }

        public int percent() {
            return percent;
        }

        public boolean finished() {
            return finished;
        }

        /** Null when it worked, or isn't finished. */
        public Problem problem() {
            return problem;
        }

        /** Stops it. The versions in Drive and on this computer stay as they were. */
        public void cancel() {
            cancelled = true;
        }
    }

    public enum Problem {
        OFFLINE, SIGNED_OUT, NOT_ALLOWED, FULL, MISSING, NEWER, OTHER,
        /** Played on two computers: the player has to choose when they open it. */
        CHOOSE,
        /** A friend uploaded their version of a shared world first. */
        FRIEND_FIRST,
        /** The Drive that a shared world is in belongs to a friend, and it's full. */
        FRIEND_FULL;

        static Problem of(Throwable t) {
            return t instanceof NewerWorld ? NEWER : t instanceof DriveException d ? valueOf(d.kind().name()) : OTHER;
        }

        public static Problem of(Kind k) {
            return valueOf(k.name());
        }

        public Component text() {
            return Component.translatable("chainlink.sync.problem." + name().toLowerCase(Locale.ROOT));
        }
    }

    /** One row of the list. {@code folder} is null for a world that is only in Drive. {@code file} is null when it isn't there.
     * {@code stopped} is for one in Drive that a world on this computer was synced with before. */
    public record World(Path folder, String name, SyncRecord record, DriveFile file, boolean stopped) {}

    public record Found(List<World> worlds, List<DriveFile> folders, Problem problem) {}

    private static final Map<Path, Job> JOBS = new ConcurrentHashMap<>();
    /** The world that just closed, to show its upload once the menu is back. Any thread. */
    private static volatile Job justClosed;
    private static volatile Path open;
    private static volatile String openFile = "";
    private static boolean started; // client thread
    private static int seconds; // client thread
    private static String computerId; // worker
    private static final DriveFolders FOLDERS = new DriveFolders(); // worker

    private WorldSync() {}

    // ---- places ----

    private static Path saves() {
        return Minecraft.getInstance().getLevelSource().getBaseDir();
    }

    private static Path work() {
        return FMLPaths.GAMEDIR.get().resolve("chainlink-worlds");
    }

    private static Path key(Path world) {
        return world.toAbsolutePath().normalize();
    }

    private static Path recordFile(Path world) {
        return world.resolve("chainlink").resolve("sync.txt");
    }

    /** What {@link #recordFile} becomes when the player stops syncing, so they can continue with the same file in Drive. */
    private static Path stoppedFile(Path world) {
        return world.resolve("chainlink").resolve("sync-stopped.txt");
    }

    /** Empty when the world isn't synced. */
    public static Optional<SyncRecord> record(Path world) {
        return read(world, recordFile(world));
    }

    private static Optional<SyncRecord> read(Path world, Path f) {
        try {
            if (!Files.isRegularFile(f)) return Optional.empty();
            return Optional.of(SyncRecord.decode(Files.readString(f, StandardCharsets.UTF_8)));
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("Couldn't read how {} is synced: {}", world.getFileName(), e.toString());
            return Optional.empty();
        }
    }

    private static void write(Path world, SyncRecord r) throws IOException {
        note(world, "sync.txt", r.encode());
    }

    private static void note(Path world, String name, String text) throws IOException {
        Path f = world.resolve("chainlink").resolve(name);
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling(name + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String nameOf(Path world) {
        try {
            String name = NbtIo.readCompressed(world.resolve("level.dat"), NbtAccounter.unlimitedHeap())
                    .getCompound("Data").getString("LevelName");
            if (!name.isBlank()) return name;
        } catch (IOException | RuntimeException e) {
            LOG.debug("No name in {}", world.getFileName());
        }
        return world.getFileName().toString();
    }

    /** Tells the player's computers apart. Copying the game folder to another computer doesn't make them the same. */
    private static String computer() throws IOException {
        if (computerId == null) {
            Path f = work().resolve("computer.txt");
            if (!Files.isRegularFile(f)) {
                Files.createDirectories(f.getParent());
                Files.writeString(f, UUID.randomUUID().toString().substring(0, 18));
            }
            computerId = Files.readString(f).strip() + "@" + Integer.toHexString(computerName().hashCode());
        }
        return computerId;
    }

    private static String computerName() {
        String name;
        try {
            name = InetAddress.getLocalHost().getHostName().replaceFirst("\\.local$", "");
        } catch (IOException e) {
            name = System.getProperty("os.name", "?");
        }
        while (name.getBytes(StandardCharsets.UTF_8).length > 60) name = name.substring(0, name.length() - 1);
        return name;
    }

    // ---- the game ----

    /** Every second from the client tick. */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (!started) {
            if (!(mc.screen instanceof TitleScreen)) return;
            started = true;
            Path saves = saves();
            WORKER.execute(() -> start(saves));
        }
        if (!GoogleAccount.available()) return;
        Job closed = justClosed;
        if (closed != null && mc.level == null && mc.screen instanceof TitleScreen) {
            justClosed = null;
            if (!closed.finished() || closed.problem() != null) mc.setScreen(new SyncUploadScreen(mc.screen, closed));
        }
        if (++seconds % STILL_OPEN_EVERY == 0 && open != null) WORKER.execute(WorldSync::sayOpen);
    }

    private static void start(Path saves) {
        try {
            WorldSwap.recover(saves);
            Path tmp = work().resolve("sync-tmp");
            WorldSwap.delete(tmp);
        } catch (IOException e) {
            LOG.warn("Couldn't tidy up after the last sync: {}", e.toString());
        }
        if (!GoogleAccount.available()) return;
        GoogleAccount.load();
        GoogleAccount.readAddress();
        if (!GoogleAccount.signedIn()) return;
        SharedCloud.uploadWaiting();
        // Worlds whose upload didn't happen last time, because the game was closed or crashed.
        try {
            for (Path world : worldFolders(saves)) {
                SyncRecord r = record(world).orElse(null);
                if (r == null) continue;
                if (r.changed()) upload(world);
                else if (!r.fileId().isEmpty()) WORKER.execute(() -> sortExisting(world, r.fileId()));
            }
        } catch (IOException e) {
            LOG.warn("Couldn't look for worlds to upload: {}", e.toString());
        }
    }

    public static void onServerStarted(MinecraftServer server) {
        open = null;
        if (!GoogleAccount.available() || !(server instanceof IntegratedServer)) return;
        try {
            Path world = key(server.getWorldPath(LevelResource.ROOT));
            Job job = JOBS.get(world);
            if (job != null) job.cancel();
            // Also for worlds that aren't synced yet, so it's known when they are.
            note(world, PACK_FILE, PackName.find(FMLPaths.GAMEDIR.get(), System.getenv()).encode());
            Optional<SyncRecord> r = record(world);
            if (r.isEmpty()) return;
            write(world, r.get().opened()); // from now on this computer has something Drive doesn't
            note(world, "mods.txt", LocalMods.get().encode());
            openFile = r.get().fileId();
            open = world;
            WORKER.execute(WorldSync::sayOpen);
        } catch (Throwable t) {
            LOG.error("Couldn't note that this world is being played", t);
        }
    }

    /** The world is saved and closed. */
    public static void onServerStopped(MinecraftServer server) {
        if (!GoogleAccount.available() || !(server instanceof IntegratedServer)) return;
        open = null;
        Path world = key(server.getWorldPath(LevelResource.ROOT));
        if (record(world).isPresent()) justClosed = upload(world);
    }

    /** Shows this upload once the world is closed and the menu is back. */
    static void showWhenClosed(Job upload) {
        justClosed = upload;
    }

    /** Leaves a note in Drive for the player's other computers. */
    private static void sayOpen() {
        String file = openFile;
        if (open == null || file.isEmpty() || !GoogleAccount.signedIn()) return;
        try {
            GoogleAccount.drive().note(new DriveFileId(file), Map.of(SyncRecord.OPEN_BY, computer(),
                    SyncRecord.OPEN_NAME, computerName(), SyncRecord.OPEN_AT, Long.toString(System.currentTimeMillis())));
        } catch (IOException | IllegalArgumentException e) {
            LOG.info("Couldn't note in Drive that this world is open: {}", e.getMessage());
        }
    }

    // ---- jobs ----

    public static Job job(Path world) {
        return JOBS.get(key(world));
    }

    public static boolean isOpen(Path world) {
        return key(world).equals(open);
    }

    interface Work {
        void run(Job job) throws Exception;
    }

    static Job run(Path world, boolean upload, Work work) {
        Job job = new Job(key(world), upload, work);
        Job before = JOBS.put(job.world, job);
        if (before != null) before.cancel();
        WORKER.execute(() -> {
            try {
                if (!job.cancelled) work.run(job);
            } catch (Throwable t) {
                if (!job.cancelled) {
                    job.problem = job.problem == null ? Problem.of(t) : job.problem;
                    if (t instanceof DriveException) LOG.warn("Sync of {}: {}", world.getFileName(), t.getMessage());
                    else LOG.error("Sync of {} failed", world.getFileName(), t);
                }
            } finally {
                job.finished = true;
                JOBS.remove(job.world, job);
            }
        });
        return job;
    }

    /** Sends a closed world to Drive, if Drive doesn't have it already. */
    public static Job upload(Path world) {
        return run(world, true, WorldSync::upload);
    }

    private static void upload(Job job) throws IOException {
        SyncRecord r = record(job.world).orElseThrow(() -> new IOException("Not synced"));
        DriveClient drive = GoogleAccount.drive();
        DriveFileId id = null;
        if (!r.fileId().isEmpty()) {
            id = new DriveFileId(r.fileId());
            DriveFile there = drive.get(id);
            Plan plan = r.plan(there.notes(), computer(), System.currentTimeMillis());
            if (plan.step() == Step.CHOOSE) {
                job.problem = Problem.CHOOSE;
                return;
            }
            if (plan.step() == Step.DOWNLOAD) return; // Drive is ahead, and nothing here is new
        }
        if (!r.changed()) return;
        Path zip = temp();
        try {
            Map<String, String> ours = new HashMap<>();
            ours.put("version.txt", r.version().encode());
            for (String name : List.of(OURS.get(0), OURS.get(1), "mods.txt", PACK_FILE)) {
                Path f = job.world.resolve("chainlink").resolve(name);
                if (Files.isRegularFile(f)) ours.put(name, Files.readString(f, StandardCharsets.UTF_8));
            }
            ours.put(WorldZip.PREVIEW, readPreview(job.world).encode());
            // Packing is quick next to sending, so it gets the first tenth of the bar.
            long size = Math.max(1, WorldZip.size(job.world));
            WorldZip.pack(job.world, zip, ours, n -> job.percent = (int) (n * 10 / size), () -> job.cancelled);
            long zipped = Math.max(1, Files.size(zip));
            Map<String, String> notes = new HashMap<>();
            notes.put(SyncRecord.KIND, SyncRecord.KIND_VALUE);
            notes.put(SyncRecord.WORLD, r.version().world().toString());
            notes.put(SyncRecord.VERSION, r.version().id());
            notes.put(SyncRecord.UPLOADED_AT, Long.toString(System.currentTimeMillis()));
            notes.put(SyncRecord.UPLOADED_BY, computerName());
            notes.put(SyncRecord.FOLDER, PackName.clean(job.world.getFileName().toString()));
            PackName.Pack pack = pack(job.world);
            notes.put(SyncRecord.PACK, pack.name().isEmpty() ? null : pack.name());
            notes.put(SyncRecord.PACK_VERSION, pack.version().isEmpty() ? null : pack.version());
            notes.put(SyncRecord.OPEN_BY, null);
            notes.put(SyncRecord.OPEN_NAME, null);
            notes.put(SyncRecord.OPEN_AT, null);
            if (id == null) notes.values().removeIf(v -> v == null);
            DriveFile sent = drive.upload(id, nameOf(job.world) + ".zip", notes, zip,
                    n -> job.percent = 10 + (int) (n * 90 / zipped), () -> job.cancelled);
            if (sent.size() != Files.size(zip)) throw new DriveException(Kind.OTHER, "Drive has a different size");
            // The world may have been opened again just now, which makes a newer version than the one that was sent.
            SyncRecord now = record(job.world).orElse(null);
            if (now == null) return; // sync was turned off meanwhile
            write(job.world, new SyncRecord(sent.id(), r.version().id(), now.version()));
            if (job.world.equals(open)) openFile = sent.id();
            LOG.info("Uploaded {} ({} MB)", job.world.getFileName(), sent.size() >> 20);
            sort(drive, job.world, sent, true);
        } finally {
            Files.deleteIfExists(zip);
        }
    }

    /** The modpack this world was last played in here. Unknown when it hasn't been played since this was noted. */
    private static PackName.Pack pack(Path world) {
        try {
            Path f = world.resolve("chainlink").resolve(PACK_FILE);
            return Files.isRegularFile(f) ? PackName.Pack.decode(Files.readString(f, StandardCharsets.UTF_8)) : PackName.Pack.UNKNOWN;
        } catch (IOException e) {
            return PackName.Pack.UNKNOWN;
        }
    }

    /** The modpack of a world in the list. */
    public static PackName.Pack pack(World world) {
        if (world.folder() != null) {
            PackName.Pack noted = pack(world.folder());
            if (!noted.name().isEmpty()) return noted;
            // Each pack keeps its own saves, so a world here belongs to the pack that is running. Which version of the
            // pack it was last played in is only known for the one being played.
            PackName.Pack now = PackName.find(FMLPaths.GAMEDIR.get(), System.getenv());
            return isWorldRunning(world.folder()) ? now : new PackName.Pack(now.name(), "");
        }
        Map<String, String> notes = world.file().notes();
        return new PackName.Pack(notes.getOrDefault(SyncRecord.PACK, ""), notes.getOrDefault(SyncRecord.PACK_VERSION, ""));
    }

    /**
     * The name of the folder a world in the list is saved in, which tells apart worlds with the same name. For one that is
     * only in Drive, the folder on the computer that uploaded it, and empty when that wasn't noted.
     */
    public static String saveFolder(World world) {
        return world.folder() != null ? world.folder().getFileName().toString()
                : world.file().notes().getOrDefault(SyncRecord.FOLDER, "");
    }

    /** A world uploaded before there were folders, or whose move didn't work. */
    private static void sortExisting(Path world, String fileId) {
        try {
            DriveClient drive = GoogleAccount.drive();
            sort(drive, world, drive.get(new DriveFileId(fileId)), false);
        } catch (IOException | IllegalArgumentException e) {
            LOG.info("Couldn't look at {} in Drive: {}", world.getFileName(), e.getMessage());
        }
    }

    /** Puts the world's file in the folder for its modpack or version. Never fails the sync. */
    private static void sort(DriveClient drive, Path world, DriveFile file, boolean resort) {
        try {
            String version = "";
            try {
                version = readPreview(world).version();
            } catch (IOException | RuntimeException e) {
                LOG.debug("No version in {}", world.getFileName());
            }
            if (version.isBlank()) version = SharedConstants.getCurrentVersion().getName();
            String loader = ModList.get().isLoaded("neoforge") ? "NeoForge" : "Forge";
            FOLDERS.sort(drive, file, PackName.folder(FMLPaths.GAMEDIR.get(), System.getenv(), loader, version),
                    loader + " " + version, resort);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Couldn't move {} into its folder in Drive: {}", world.getFileName(), e.toString());
        }
    }

    static Path temp() throws IOException {
        Path dir = work().resolve("sync-tmp");
        Files.createDirectories(dir);
        return dir.resolve(UUID.randomUUID() + ".zip");
    }

    /** What the check before opening found. */
    public record Check(Plan plan, DriveFile file) {}

    /** Looks at Drive. Completes on the client thread; {@code problem} is given instead when that doesn't work. */
    public static void check(Path world, BiConsumer<Check, Problem> then) {
        later(() -> {
            SyncRecord r = record(world).orElseThrow(() -> new IOException("Not synced"));
            if (r.fileId().isEmpty()) return new Check(new Plan(Step.PLAY, SyncRecord.Elsewhere.NO, ""), null);
            DriveFile f = GoogleAccount.drive().get(new DriveFileId(r.fileId()));
            // Asked again after reading, since an upload may have finished in between.
            return new Check(record(world).orElse(r).plan(f.notes(), computer(), System.currentTimeMillis()), f);
        }, then);
    }

    static <T> void later(Callable<T> work, BiConsumer<T, Problem> then) {
        CompletableFuture.supplyAsync(() -> {
            try {
                GoogleAccount.load();
                T result = work.call();
                return (Runnable) () -> then.accept(result, null);
            } catch (Exception e) {
                if (e instanceof DriveException) LOG.warn("Google Drive: {}", e.getMessage());
                else LOG.error("Sync failed", e);
                return (Runnable) () -> then.accept(null, Problem.of(e));
            }
        }, WORKER).thenAcceptAsync(Runnable::run, Minecraft.getInstance());
    }

    /**
     * Brings the version in Drive to this computer. What was here becomes a backup first, which
     * {@code Settings > Shared worlds} can restore.
     */
    public static Job download(Path world, DriveFile file) {
        return run(world, false, job -> {
            boolean had = Files.exists(job.world);
            SyncRecord mine = had ? record(job.world).orElse(null) : null;
            Path fresh = WorldSwap.fresh(job.world.getParent());
            try {
                WorldVersion version = fetch(job, file, fresh);
                NewerWorld.refuse(fresh);
                if (had) {
                    for (String name : OURS) { // keep this computer's when the other one had none
                        Path theirs = fresh.resolve("chainlink").resolve(name), ours = job.world.resolve("chainlink").resolve(name);
                        if (!Files.exists(theirs) && Files.isRegularFile(ours)) Files.copy(ours, theirs);
                    }
                    backUp(job.world, mine == null ? version : mine.version());
                }
                write(fresh, SyncRecord.same(file.id(), version));
                if (job.cancelled) return;
                WorldSwap.replace(job.world, fresh);
                LOG.info("Downloaded {}", job.world.getFileName());
            } finally {
                WorldSwap.delete(fresh);
            }
        });
    }

    /** Downloads and unpacks into a new folder, with Chain Link's own files in place. */
    private static WorldVersion fetch(Job job, DriveFile file, Path fresh) throws IOException {
        Path zip = temp();
        try {
            long size = Math.max(1, file.size());
            if (Files.getFileStore(zip.getParent()).getUsableSpace() < file.size() + (256L << 20)) {
                throw new IOException("Not enough free disk space");
            }
            GoogleAccount.drive().download(file, zip, n -> job.percent = (int) (n * 95 / size), () -> job.cancelled);
            Map<String, String> notes = WorldZip.unpack(zip, fresh, () -> job.cancelled);
            Files.createDirectories(fresh.resolve("chainlink"));
            for (String name : List.of(OURS.get(0), OURS.get(1), "mods.txt", PACK_FILE)) {
                if (notes.containsKey(name)) note(fresh, name, notes.get(name));
            }
            WorldVersion version;
            try {
                version = WorldVersion.decode(notes.getOrDefault("version.txt", ""));
            } catch (IllegalArgumentException e) {
                throw new DriveException(Kind.OTHER, "the zip has no version");
            }
            if (!version.id().equals(file.notes().get(SyncRecord.VERSION))) {
                throw new DriveException(Kind.OFFLINE, "the world was updated while downloading");
            }
            return version;
        } finally {
            Files.deleteIfExists(zip);
        }
    }

    private static void backUp(Path world, WorldVersion version) throws IOException {
        WorldStore store = WorldCopies.store(version.world());
        store.capture(world, version, () -> false);
        store.prune(ChainLinkSettings.get().worldBackups(), Set.of());
        WorldCopies.setName(version.world(), nameOf(world));
    }

    /** Played on two computers and the player keeps this one. Drive's version becomes a backup, then this one is sent later. */
    public static Job keepMine(Path world, DriveFile file) {
        return run(world, false, job -> {
            Path fresh = WorldSwap.fresh(job.world.getParent());
            try {
                WorldVersion theirs = fetch(job, file, fresh);
                SyncRecord mine = record(job.world).orElseThrow(() -> new IOException("Not synced"));
                // In this order, so that Drive's is the one set aside.
                backUp(fresh, theirs);
                backUp(job.world, mine.version());
                if (job.cancelled) return;
                write(job.world, new SyncRecord(file.id(), theirs.id(), mine.version()));
            } finally {
                WorldSwap.delete(fresh);
            }
        });
    }

    /** Mods the world was last played with that add content and aren't here. Opening it could remove their things. */
    public static List<String> missingMods(Path world) {
        try {
            Path f = world.resolve("chainlink").resolve("mods.txt");
            if (!Files.isRegularFile(f)) return List.of();
            Optional<ModSet> mods = ModSet.decode(Files.readString(f, StandardCharsets.UTF_8));
            return mods.map(m -> ModCheck.compare(m, LocalMods.get()).missing().stream().map(ModSet.Mod::name).toList())
                    .orElse(List.of());
        } catch (IOException | RuntimeException e) {
            LOG.debug("Couldn't compare mods: {}", e.toString());
            return List.of();
        }
    }

    // ---- the list ----

    private static List<Path> worldFolders(Path saves) throws IOException {
        if (!Files.isDirectory(saves)) return List.of();
        try (Stream<Path> found = Files.list(saves)) {
            return found.filter(p -> !p.getFileName().toString().startsWith(".chainlink-")
                    && Files.isRegularFile(p.resolve("level.dat"))).map(WorldSync::key).toList();
        }
    }

    /** Worlds on this computer, and synced ones that are only in Drive. */
    public static void list(java.util.function.Consumer<Found> then) {
        Path saves = saves();
        later(() -> {
            List<World> out = new ArrayList<>();
            Map<String, DriveFile> drive = new LinkedHashMap<>();
            Problem problem = null;
            List<DriveFile> folders = List.of();
            GoogleAccount.readAddress();
            if (GoogleAccount.signedIn()) {
                try {
                    for (DriveFile f : GoogleAccount.drive().list(SyncRecord.KIND, SyncRecord.KIND_VALUE)) {
                        drive.put(f.id(), f);
                    }
                    folders = FOLDERS.all(GoogleAccount.drive());
                } catch (DriveException e) {
                    LOG.warn("Couldn't list the worlds in Drive: {}", e.getMessage());
                    problem = Problem.of(e);
                }
            }
            Set<String> here = new HashSet<>(), stopped = new HashSet<>();
            for (Path world : worldFolders(saves)) {
                SyncRecord r = record(world).orElse(null);
                if (r != null) here.add(r.fileId());
                else read(world, stoppedFile(world)).ifPresent(old -> stopped.add(old.fileId()));
                out.add(new World(world, nameOf(world), r, r == null ? null : drive.get(r.fileId()), false));
            }
            for (DriveFile f : drive.values()) {
                if (!here.contains(f.id())) out.add(new World(null, f.name().replaceFirst("\\.zip$", ""), null, f, stopped.contains(f.id())));
            }
            out.sort(Comparator.comparing((World w) -> w.record() == null && w.file() == null)
                    .thenComparing(w -> w.name().toLowerCase(Locale.ROOT)));
            return new Found(out, folders, problem);
        }, (found, problem) -> then.accept(found == null ? new Found(List.of(), List.of(), problem) : found));
    }

    /** What the list shows about a world. {@code picture} is a PNG, or null. */
    public record Preview(WorldPreview about, byte[] picture) {}

    private static final Preview UNKNOWN = new Preview(WorldPreview.NONE, null);
    /** Starts of zips, which only change with a new version. Worker. */
    private static final Map<String, Preview> IN_DRIVE = new HashMap<>();

    /** Reads the previews one by one, giving each on the client thread as it's ready. Stops when {@code wanted} is false. */
    public static void previews(List<World> worlds, BooleanSupplier wanted, BiConsumer<World, Preview> each) {
        for (World world : worlds) {
            WORKER.execute(() -> {
                if (!wanted.getAsBoolean()) return;
                Preview p;
                try {
                    p = world.folder() != null ? new Preview(readPreview(world.folder()), picture(world.folder())) : inDrive(world.file());
                } catch (IOException | RuntimeException e) {
                    LOG.debug("No preview of {}: {}", world.name(), e.toString());
                    p = UNKNOWN;
                }
                Preview ready = p;
                Minecraft.getInstance().execute(() -> each.accept(world, ready));
            });
        }
    }

    private static Preview inDrive(DriveFile file) throws IOException {
        String key = file.id() + " " + file.md5();
        Preview known = IN_DRIVE.get(key);
        if (known != null) return known;
        WorldZip.Head head = WorldZip.head(GoogleAccount.drive().start(file, WorldZip.HEAD));
        Preview p = new Preview(WorldPreview.decode(head.preview()), head.picture());
        IN_DRIVE.put(key, p);
        return p;
    }

    private static byte[] picture(Path world) throws IOException {
        Path f = world.resolve(WorldZip.PICTURE);
        return Files.isRegularFile(f) && Files.size(f) <= WorldZip.HEAD ? Files.readAllBytes(f) : null;
    }

    private static WorldPreview readPreview(Path world) throws IOException {
        CompoundTag data;
        try {
            data = NbtIo.readCompressed(world.resolve("level.dat"), NbtAccounter.unlimitedHeap()).getCompound("Data");
        } catch (IOException | RuntimeException e) {
            data = new CompoundTag();
        }
        String mode = data.getBoolean("hardcore") ? "hardcore"
                : data.contains("GameType") ? GameType.byId(data.getInt("GameType")).getName() : "";
        long day = data.contains("DayTime") ? data.getLong("DayTime") / 24000 + 1 : 0;
        return new WorldPreview(played(world), day, mode, data.getCompound("Version").getString("Name"),
                data.getLong("LastPlayed"), WorldZip.size(world));
    }

    /** The player's own play time from the game's statistics, in seconds. 0 when they haven't played here. */
    private static long played(Path world) {
        Path f = world.resolve("stats").resolve(Minecraft.getInstance().getUser().getProfileId() + ".json");
        if (!Files.isRegularFile(f)) return 0;
        try {
            return JsonParser.parseString(Files.readString(f)).getAsJsonObject().getAsJsonObject("stats")
                    .getAsJsonObject("minecraft:custom").get("minecraft:play_time").getAsLong() / 20;
        } catch (IOException | RuntimeException none) {
            return 0;
        }
    }

    /** When a world was uploaded, in milliseconds, or 0. */
    public static long uploadedAt(DriveFile file) {
        try {
            String at = file.notes().get(SyncRecord.UPLOADED_AT);
            return at != null ? Long.parseLong(at) : Instant.parse(file.modified()).toEpochMilli();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Starts syncing a world, and uploads it unless it's open. */
    public static void turnOn(Path world) {
        try {
            // Synced before: it may have been played since, so it counts as changed. When Drive's version changed too,
            // the player chooses.
            SyncRecord r = read(world, stoppedFile(world)).map(SyncRecord::opened).orElseGet(SyncRecord::first);
            write(world, r);
            Files.deleteIfExists(stoppedFile(world));
            if (!isWorldRunning(world)) {
                if (r.fileId().isEmpty()) upload(world);
                else run(world, true, WorldSync::continueSync);
            } else {
                openFile = r.fileId();
                open = key(world);
            }
        } catch (IOException e) {
            LOG.error("Couldn't start syncing", e);
        }
    }

    private static void continueSync(Job job) throws IOException {
        try {
            upload(job);
        } catch (DriveException e) {
            if (e.kind() != Kind.MISSING) throw e;
            write(job.world, SyncRecord.first()); // deleted from Drive meanwhile, or another account
            upload(job);
        }
    }

    /** Whether this is the world being played, synced or not. Client thread. */
    public static boolean isWorldRunning(Path world) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        return server != null && key(server.getWorldPath(LevelResource.ROOT)).equals(key(world));
    }

    /** Stops syncing on this computer. The world stays here, and so does the one in Drive. */
    public static void turnOff(Path world) {
        Job job = job(world);
        if (job != null) job.cancel();
        try {
            // Before the first upload there is nothing in Drive to continue with.
            if (record(world).filter(r -> !r.fileId().isEmpty()).isPresent()) {
                Files.move(recordFile(world), stoppedFile(world), StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.deleteIfExists(recordFile(world));
            }
            if (isOpen(world)) open = null;
        } catch (IOException e) {
            LOG.error("Couldn't stop syncing", e);
        }
    }

    /** Puts a world that is only in Drive on this computer. */
    public static Job add(World world) {
        String folder;
        try {
            Files.createDirectories(saves());
            folder = FileUtil.findAvailableName(saves(), world.name(), "");
        } catch (IOException e) {
            folder = "World " + UUID.randomUUID().toString().substring(0, 8);
        }
        return download(saves().resolve(folder), world.file());
    }

    /**
     * Moves a world's zip to Drive's trash. A world on this computer stays here, and stops syncing.
     *
     * @param folder that world, or null when it's only in Drive
     */
    public static void trash(Path folder, DriveFile file, Runnable then) {
        cancel(folder);
        change(() -> {
            GoogleAccount.drive().trash(new DriveFileId(file.id()));
            if (folder != null) forget(folder, file.id());
        }, then);
    }

    /** Moves a folder to Drive's trash, with the worlds in it. */
    public static void trashFolder(DriveFile folder, List<World> inside, Runnable then) {
        for (World w : inside) cancel(w.folder());
        change(() -> {
            DriveClient drive = GoogleAccount.drive();
            for (World w : inside) {
                drive.trash(new DriveFileId(w.file().id()));
                if (w.folder() != null) forget(w.folder(), w.file().id());
            }
            drive.trash(new DriveFileId(folder.id()));
        }, then);
    }

    public static void move(DriveFile file, String folder, Runnable then) {
        change(() -> FOLDERS.move(GoogleAccount.drive(), file, folder), then);
    }

    public static void renameFolder(DriveFile folder, String name, Runnable then) {
        change(() -> GoogleAccount.drive().rename(new DriveFileId(folder.id()), name), then);
    }

    private static void cancel(Path world) {
        Job job = world == null ? null : job(world);
        if (job != null) job.cancel();
    }

    /** The world's file in Drive is gone, so there is nothing to continue with. */
    private static void forget(Path world, String fileId) throws IOException {
        for (Path f : List.of(recordFile(world), stoppedFile(world))) {
            if (read(world, f).filter(r -> r.fileId().equals(fileId)).isPresent()) Files.delete(f);
        }
        if (isOpen(world) && record(world).isEmpty()) open = null;
    }

    private interface Change {
        void run() throws IOException;
    }

    /** Changes something in Drive, and says when that didn't work. */
    private static void change(Change change, Runnable then) {
        later(() -> {
            change.run();
            return true;
        }, (ok, problem) -> {
            if (problem != null) OreToast.info(Component.translatable("chainlink.sync.title"), problem.text());
            then.run();
        });
    }

    public static void signOut(Runnable then) {
        later(() -> {
            GoogleAccount.signOut();
            return true;
        }, (ok, problem) -> then.run());
    }
}
