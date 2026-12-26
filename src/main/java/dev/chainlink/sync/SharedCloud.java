package dev.chainlink.sync;

import dev.chainlink.core.drive.DriveClient;
import dev.chainlink.core.drive.DriveClient.DriveFile;
import dev.chainlink.core.drive.DriveClient.DriveFileId;
import dev.chainlink.core.drive.DriveException;
import dev.chainlink.core.drive.DriveException.Kind;
import dev.chainlink.core.drive.SyncRecord;
import dev.chainlink.core.world.SharedInfo;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.core.world.WorldSwap;
import dev.chainlink.core.world.WorldVersion;
import dev.chainlink.core.world.WorldZip;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.WorldCopies;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Keeps the newest version of a shared world in one friend's Google Drive, so the others can play it while that friend
 * is offline. Whoever hosted uploads the world when they close it, and before anyone opens it Chain Link gets a newer
 * version if there is one.
 *
 * <p>A version from Drive becomes a copy on this computer like one from a friend's game, so everything after that,
 * such as choosing between two versions, works the same. All work runs on {@link WorldSync}'s worker thread.
 */
public final class SharedCloud {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/sync");
    private static final String KIND_VALUE = "shared-world";
    /** Start of the notes that say who can use the file. Followed by their Minecraft id. */
    private static final String FRIEND = "f_";
    /** Google allows 30 notes on a file, and the others need some. */
    private static final int MAX_FRIENDS = 22;
    /** The last piece of an upload is at most this big. Until it's sent, nothing in Drive changes. */
    private static final long LAST_PIECE = 8 << 20;

    private SharedCloud() {}

    /**
     * How this computer knows a world's file. Kept with the world's copies.
     *
     * @param keeper  Minecraft name of the player whose Drive it's in
     * @param mine    it's in this player's Drive
     * @param waiting id of a version played here that still has to be uploaded, or empty
     */
    public record Link(String file, String keeper, boolean mine, String waiting) {}

    // ---- on this computer ----

    private static Path linkFile(UUID world) {
        return WorldCopies.folder(world).resolve("drive.properties");
    }

    public static synchronized Optional<Link> link(UUID world) {
        Path f = linkFile(world);
        if (!GoogleAccount.available() || !Files.isRegularFile(f)) return Optional.empty();
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            p.load(in);
            return Optional.of(new Link(new DriveFileId(p.getProperty("file")).id(), p.getProperty("keeper", "?"),
                    Boolean.parseBoolean(p.getProperty("mine")), p.getProperty("waiting", "")));
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("Couldn't read where a shared world is in Google Drive: {}", e.toString());
            return Optional.empty();
        }
    }

    private static synchronized void save(UUID world, Link link) throws IOException {
        Properties p = new Properties();
        p.setProperty("file", link.file());
        p.setProperty("keeper", link.keeper());
        p.setProperty("mine", Boolean.toString(link.mine()));
        p.setProperty("waiting", link.waiting());
        Files.createDirectories(linkFile(world).getParent());
        // Never half written, also when the game stops right now.
        Path tmp = linkFile(world).resolveSibling("drive.tmp");
        try (Writer out = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            p.store(out, null);
        }
        Files.move(tmp, linkFile(world), StandardCopyOption.REPLACE_EXISTING);
    }

    private static synchronized void waiting(UUID world, String file, String version) throws IOException {
        Link l = link(world).orElse(null);
        if (l != null && l.file().equals(file)) save(world, new Link(l.file(), l.keeper(), l.mine(), version));
    }

    /** Stops using Drive for this world on this computer. */
    public static synchronized void forget(UUID world) {
        try {
            Files.deleteIfExists(linkFile(world));
        } catch (IOException e) {
            LOG.warn("Couldn't stop using Google Drive for a shared world: {}", e.toString());
        }
    }

    // ---- the friend whose Drive it is ----

    /** Makes the world's file in this player's Drive. It stays empty until the world is next closed. */
    public static void turnOn(UUID world, String name, BiConsumer<Link, WorldSync.Problem> then) {
        String me = Minecraft.getInstance().getUser().getName();
        WorldSync.later(() -> {
            DriveClient drive = GoogleAccount.drive();
            // Turned on before, perhaps on another computer: friends already know that file.
            Optional<DriveFile> before = drive.list(SyncRecord.WORLD, world.toString()).stream()
                    .filter(f -> KIND_VALUE.equals(f.notes().get(SyncRecord.KIND)) && me.equals(f.notes().get("keeper"))).findFirst();
            DriveFile file = before.isPresent() ? before.get() : drive.createEmpty(name + " (Chain Link).zip",
                    Map.of(SyncRecord.KIND, KIND_VALUE, SyncRecord.WORLD, world.toString(), "keeper", me));
            Link link = new Link(file.id(), me, true, "");
            save(world, link);
            return link;
        }, then);
    }

    /** Moves the file to Drive's trash. Everyone keeps the copies on their computers. */
    public static void turnOff(UUID world, BiConsumer<Boolean, WorldSync.Problem> then) {
        WorldSync.later(() -> {
            Link link = link(world).orElse(null);
            if (link != null && link.mine()) {
                try {
                    GoogleAccount.drive().trash(new DriveFileId(link.file()));
                } catch (DriveException e) {
                    if (e.kind() != Kind.MISSING) throw e;
                }
            }
            forget(world);
            return true;
        }, then);
    }

    /** Lets a friend's Google account use the file. Any friend who hosts can do this for the next one. */
    public static void share(UUID world, UUID friend, String address, BiConsumer<Boolean, WorldSync.Problem> then) {
        WorldSync.later(() -> {
            DriveClient drive = GoogleAccount.drive();
            DriveFileId file = new DriveFileId(link(world).orElseThrow(() -> new IOException("Not in Google Drive")).file());
            Map<String, String> notes = drive.get(file).notes();
            String before = notes.get(note(friend));
            if (before == null && notes.keySet().stream().filter(k -> k.startsWith(FRIEND)).count() >= MAX_FRIENDS) {
                throw new IOException("Too many friends use this file");
            }
            String now = drive.share(file, address);
            if (now.equals(before)) return true;
            drive.note(file, Map.of(note(friend), now));
            if (before != null) drive.unshare(file, before); // they use another Google account now
            return true;
        }, then);
    }

    private static String note(UUID friend) {
        return FRIEND + friend.toString().replace("-", "");
    }

    /** A friend may not keep copies any more. When this doesn't work now, the next upload does it. */
    public static void remove(UUID world, UUID friend) {
        Link link = link(world).orElse(null);
        if (link == null) return;
        WorldSync.later(() -> {
            DriveClient drive = GoogleAccount.drive();
            DriveFileId file = new DriveFileId(link.file());
            takeBack(drive, file, note(friend), drive.get(file).notes());
            return true;
        }, (ok, problem) -> { });
    }

    private static void takeBack(DriveClient drive, DriveFileId file, String note, Map<String, String> notes) throws IOException {
        String permission = notes.get(note);
        if (permission == null) return;
        drive.unshare(file, permission);
        Map<String, String> gone = new java.util.HashMap<>();
        gone.put(note, null);
        drive.note(file, gone);
    }

    // ---- a friend who starts using it ----

    /** The Google address of this player, to share the file with. */
    public static void address(BiConsumer<String, WorldSync.Problem> then) {
        WorldSync.later(() -> {
            GoogleAccount.readAddress();
            String address = GoogleAccount.address();
            if (address.isEmpty()) throw new DriveException(Kind.OFFLINE, "couldn't read the address");
            return address;
        }, then);
    }

    /** Starts using the file, if Google lets Chain Link see it. Gives MISSING when the player has to pick it first. */
    public static void use(UUID world, String file, String keeper, BiConsumer<Boolean, WorldSync.Problem> then) {
        WorldSync.later(() -> {
            DriveFile f = GoogleAccount.drive().get(new DriveFileId(file));
            if (!world.toString().equals(f.notes().get(SyncRecord.WORLD))) throw new DriveException(Kind.MISSING, "another world's file");
            save(world, new Link(f.id(), keeper, false, ""));
            return true;
        }, then);
    }

    /** Lets the player pick the file in their browser. {@code then} runs in every case. */
    public static void pick(String file, Runnable then) {
        GoogleAccount.pick(new DriveFileId(file), then);
    }

    // ---- uploading ----

    /** This computer hosted the world and it's closed now. */
    public static void closed(UUID world, WorldVersion played) {
        Link link = link(world).orElse(null);
        if (link == null) return;
        try {
            waiting(world, link.file(), played.id());
        } catch (IOException e) {
            LOG.warn("Couldn't note that a shared world has to be uploaded: {}", e.toString());
        }
        WorldSync.showWhenClosed(upload(world));
    }

    /** Uploads that didn't happen last time, because the game was closed or Drive couldn't be reached. Worker. */
    static void uploadWaiting() {
        try (Stream<Path> worlds = Files.list(WorldCopies.root())) {
            for (Path p : worlds.toList()) {
                if (!Files.isRegularFile(p.resolve("drive.properties"))) continue;
                UUID world = UUID.fromString(p.getFileName().toString());
                if (link(world).filter(l -> !l.waiting().isEmpty()).isPresent()) upload(world);
            }
        } catch (IOException | IllegalArgumentException e) {
            LOG.debug("No shared worlds to upload: {}", e.toString());
        }
    }

    /** The upload that's going on for this world, or null. */
    public static WorldSync.Job job(UUID world) {
        return WorldSync.job(WorldCopies.folder(world));
    }

    private static WorldSync.Job upload(UUID world) {
        return WorldSync.run(WorldCopies.folder(world), true, job -> upload(world, job));
    }

    private static void upload(UUID world, WorldSync.Job job) throws IOException {
        Link link = link(world).orElse(null);
        if (link == null || link.waiting().isEmpty()) return;
        WorldStore store = WorldCopies.store(world);
        WorldStore.Copy copy = store.latest().filter(c -> c.version().includes(link.waiting())).orElse(null);
        if (copy == null) { // replaced meanwhile by a version the player chose, which came from elsewhere
            waiting(world, link.file(), "");
            return;
        }
        WorldVersion version = copy.version();
        DriveClient drive = GoogleAccount.drive();
        DriveFileId id = new DriveFileId(link.file());
        DriveFile there = drive.get(id);
        if (version.id().equals(there.notes().get(SyncRecord.VERSION))) {
            waiting(world, link.file(), "");
            return;
        }
        if (friendWasFirst(there, version)) {
            friendFirst(world, link, job);
            return;
        }
        Path zip = WorldSync.temp(), files = zip.resolveSibling(UUID.randomUUID().toString());
        boolean[] first = {false};
        try {
            // From the copy and not from the world itself, so the player can go on playing meanwhile.
            store.restore(copy, files);
            long size = Math.max(1, copy.bytes());
            WorldZip.pack(files, zip, Map.of("version.txt", version.encode()), n -> job.percent = (int) (n * 10 / size), job::cancelled);
            WorldSwap.delete(files);
            long zipped = Files.size(zip);
            long[] sent = {0};
            DriveFile done = drive.upload(id, there.name(), Map.of(SyncRecord.VERSION, version.id(),
                    SyncRecord.UPLOADED_AT, Long.toString(System.currentTimeMillis())), zip, n -> {
                sent[0] = n;
                job.percent = 10 + (int) (n * 90 / Math.max(1, zipped));
            }, () -> {
                // A big upload takes a while. Look again right before the end, when it would replace what's there.
                if (sent[0] > 0 && zipped - sent[0] <= LAST_PIECE && !first[0]) first[0] = friendWasFirst(drive, id, version);
                return first[0] || job.cancelled();
            });
            if (done.size() != zipped) throw new DriveException(Kind.OTHER, "Drive has a different size");
            waiting(world, link.file(), "");
            LOG.info("Uploaded the shared world, version {} ({} MB)", version.number(), zipped >> 20);
            removeOthers(drive, id, done.notes(), store, copy);
        } catch (IOException e) {
            if (e instanceof DriveException d && d.kind() == Kind.FULL && !link.mine()) job.problem = WorldSync.Problem.FRIEND_FULL;
            if (!first[0]) throw e;
            friendFirst(world, link, job);
        } finally {
            Files.deleteIfExists(zip);
            WorldSwap.delete(files);
        }
    }

    /** Nothing is replaced. The next time the player opens the world, they get the friend's version or choose. */
    private static void friendFirst(UUID world, Link link, WorldSync.Job job) throws IOException {
        waiting(world, link.file(), "");
        job.problem = WorldSync.Problem.FRIEND_FIRST;
    }

    /** Whether Drive has something that isn't in this version. */
    private static boolean friendWasFirst(DriveFile there, WorldVersion mine) {
        String version = there.notes().getOrDefault(SyncRecord.VERSION, "");
        return !version.isEmpty() && !mine.includes(version);
    }

    private static boolean friendWasFirst(DriveClient drive, DriveFileId id, WorldVersion mine) {
        try {
            return friendWasFirst(drive.get(id), mine);
        } catch (IOException e) {
            return false; // the upload itself says what's wrong
        }
    }

    /** Takes the file away from everyone who isn't one of the world's friends any more. Never fails the upload. */
    private static void removeOthers(DriveClient drive, DriveFileId id, Map<String, String> notes, WorldStore store, WorldStore.Copy copy) {
        try {
            byte[] info = store.read(copy, SharedInfo.FILE, SharedInfo.MAX_BYTES).orElse(null);
            if (info == null) return;
            Set<String> friends = SharedInfo.decode(new String(info, StandardCharsets.UTF_8)).members().stream()
                    .map(p -> note(p.id())).collect(Collectors.toCollection(HashSet::new));
            for (String note : List.copyOf(notes.keySet())) {
                if (note.startsWith(FRIEND) && !friends.contains(note)) takeBack(drive, id, note, notes);
            }
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("Couldn't check who can use the shared world in Google Drive: {}", e.toString());
        }
    }

    // ---- getting it ----

    /**
     * Looks in Drive for a version that isn't on this computer. Completes on the client thread.
     *
     * @param mine the versions on this computer
     */
    public static void newer(UUID world, List<WorldVersion> mine, BiConsumer<Optional<DriveFile>, WorldSync.Problem> then) {
        WorldSync.later(() -> {
            DriveFile f = GoogleAccount.drive().get(new DriveFileId(link(world).orElseThrow(() -> new IOException("Not in Google Drive")).file()));
            String version = f.notes().getOrDefault(SyncRecord.VERSION, "");
            return version.isEmpty() || mine.stream().anyMatch(v -> v.includes(version)) ? Optional.empty() : Optional.of(f);
        }, then);
    }

    /** Brings Drive's version to this computer as the newest copy. */
    public static WorldSync.Job download(UUID world, DriveFile file) {
        return WorldSync.run(WorldCopies.folder(world), false, job -> {
            Path zip = WorldSync.temp(), files = zip.resolveSibling(UUID.randomUUID().toString());
            try {
                long size = Math.max(1, file.size());
                if (Files.getFileStore(zip.getParent()).getUsableSpace() < file.size() + (256L << 20)) {
                    throw new IOException("Not enough free disk space");
                }
                GoogleAccount.drive().download(file, zip, n -> job.percent = (int) (n * 90 / size), job::cancelled);
                Map<String, String> notes = WorldZip.unpack(zip, files, job::cancelled);
                WorldVersion version;
                try {
                    version = WorldVersion.decode(notes.getOrDefault("version.txt", ""));
                } catch (IllegalArgumentException e) {
                    throw new DriveException(Kind.OTHER, "the zip has no version");
                }
                if (!version.world().equals(world)) throw new DriveException(Kind.OTHER, "the zip has another world");
                WorldStore store = WorldCopies.store(world);
                store.capture(files, version, job::cancelled);
                store.prune(ChainLinkSettings.get().worldBackups(), Set.of());
                LOG.info("Got the shared world from Google Drive, version {}", version.number());
            } finally {
                Files.deleteIfExists(zip);
                WorldSwap.delete(files);
            }
        });
    }
}
