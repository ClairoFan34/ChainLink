package dev.chainlink.core.world;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * This computer's copies of one shared world: the newest one, and the past versions kept as backups. It lives outside
 * Minecraft's {@code saves} folder, so nothing here shows up as a world or is ever played directly.
 *
 * <p>Each file is stored once under its checksum, however many copies contain it. A backup therefore only takes the
 * space of what changed since, and sending a newer copy only needs the files this store doesn't have. A copy counts
 * only once its small description file is written, which happens last: a crash, a lost connection or a full disk
 * can't leave a half copy that looks complete, and can't damage an older one.
 *
 * <p>Methods that change the store are meant for one worker thread; they are synchronized as a safeguard.
 */
public final class WorldStore {
    /** The most bytes sent in one piece. */
    public static final int PIECE = 32 * 1024;
    /** Left free on the disk, so a copy never fills it to the brim. */
    static final long KEEP_FREE = 256L << 20;
    private static final long MAX_LIST = 64L << 20;
    private static final Pattern NAME = Pattern.compile("(\\d{1,9})\\.(copy|separate)");
    private static final String HEADER = "chainlink-copy 1";
    private static final HexFormat HEX = HexFormat.of();

    /**
     * One complete copy.
     *
     * @param id       checksum of its file list, so two copies with the same id are identical
     * @param listSize size of the file list in bytes
     * @param bytes    size of the world
     * @param separate set aside because it was played separately; never removed automatically
     */
    public record Copy(int order, String id, long listSize, WorldVersion version, Instant madeAt, long bytes,
                       boolean separate) {}

    private record Seen(long size, long modified, String sha256) {}

    private final Path home;
    private final Path objects;
    private final Path incoming;
    private final Clock clock;
    /** What each file of the open world looked like when it was last read, to skip files that haven't changed. */
    private final Map<String, Seen> seen = new HashMap<>();

    public WorldStore(Path home, Clock clock) {
        this.home = home;
        this.objects = home.resolve("files");
        this.incoming = home.resolve("incoming");
        this.clock = clock;
    }

    // ---- copies ----

    /** Every complete copy, newest first. */
    public synchronized List<Copy> copies() throws IOException {
        if (!Files.isDirectory(home)) return List.of();
        List<Copy> out = new ArrayList<>();
        try (Stream<Path> found = Files.list(home)) {
            for (Path p : found.toList()) {
                Matcher m = NAME.matcher(p.getFileName().toString());
                if (!m.matches()) continue;
                try {
                    out.add(readCopy(p, Integer.parseInt(m.group(1)), m.group(2).equals("separate")));
                } catch (IllegalArgumentException | java.time.DateTimeException damaged) {
                    // not a copy we can use; left alone, and its files too (see removeUnused)
                }
            }
        }
        out.sort(Comparator.comparingInt(Copy::order).reversed());
        return List.copyOf(out);
    }

    /** The newest copy that isn't set aside. */
    public synchronized Optional<Copy> latest() throws IOException {
        return copies().stream().filter(c -> !c.separate()).findFirst();
    }

    private static Copy readCopy(Path file, int order, boolean separate) throws IOException {
        String[] l = Files.readString(file, StandardCharsets.UTF_8).split("\n");
        if (l.length != 6 || !l[0].equals(HEADER) || !isChecksum(l[1])) throw new IllegalArgumentException("Not a copy");
        return new Copy(order, l[1], Long.parseLong(l[2]), WorldVersion.decode(l[3]),
                Instant.ofEpochMilli(Long.parseLong(l[4])), Long.parseLong(l[5]), separate);
    }

    /** The files of a copy. */
    public WorldFiles files(Copy copy) throws IOException {
        return files(copy.id());
    }

    private WorldFiles files(String listId) throws IOException {
        try {
            return WorldFiles.decode(new String(readChecked(listId), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new IOException("Damaged file list", e);
        }
    }

    /** Small files only. */
    private byte[] readChecked(String sha256) throws IOException {
        byte[] bytes = Files.readAllBytes(object(sha256));
        if (!HEX.formatHex(sha256().digest(bytes)).equals(sha256)) throw new IOException("Damaged file in a copy");
        return bytes;
    }

    /**
     * One small file of a copy, without writing the copy out.
     *
     * @return empty when the copy doesn't have the file, or it's bigger than {@code max}
     */
    public synchronized Optional<byte[]> read(Copy copy, String path, long max) throws IOException {
        for (WorldFiles.Entry e : files(copy).entries()) {
            if (e.path().equals(path)) return e.size() > max ? Optional.empty() : Optional.of(readChecked(e.sha256()));
        }
        return Optional.empty();
    }

    /**
     * Copies a world into the store. The world must not be written to meanwhile. Files that look unchanged since the
     * last call on this object aren't read again.
     *
     * @param cancelled checked often; when it turns true the capture stops with an exception and nothing is kept
     */
    public synchronized Copy capture(Path world, WorldVersion version, BooleanSupplier cancelled) throws IOException {
        Taken t = take(world, cancelled);
        return finish(version, t.id(), t.listSize(), t.bytes());
    }

    /** Copies a world into the store as a set-aside backup, leaving the newest copy as it is. */
    public synchronized Copy captureAside(Path world, WorldVersion version) throws IOException {
        Taken t = take(world, () -> false);
        return describe(version, t.id(), t.listSize(), t.bytes(), true);
    }

    /** Sets a copy aside, so it's kept until the player deletes it and the one before it counts as the newest. */
    public synchronized void setAside(Copy copy) throws IOException {
        if (!copy.separate()) move(home.resolve(copy.order() + ".copy"), home.resolve(copy.order() + ".separate"));
    }

    /** The stored files of a world, not yet described as a copy. */
    private record Taken(String id, long listSize, long bytes) {}

    private Taken take(Path world, BooleanSupplier cancelled) throws IOException {
        Files.createDirectories(objects);
        List<WorldFiles.Entry> entries = new ArrayList<>();
        Set<String> paths = new HashSet<>();
        for (String path : WorldFiles.list(world)) {
            if (!WorldPaths.isShared(path)) continue;
            paths.add(path);
            Path file = world.resolve(path);
            BasicFileAttributes now;
            try {
                now = Files.readAttributes(file, BasicFileAttributes.class);
            } catch (NoSuchFileException gone) {
                continue; // a mod removed it just now
            }
            Seen before = seen.get(path);
            if (before != null && before.size == now.size() && before.modified == now.lastModifiedTime().toMillis()
                    && has(before.sha256)) {
                entries.add(new WorldFiles.Entry(path, before.size, before.sha256));
                continue;
            }
            seen.remove(path);
            long started = System.currentTimeMillis();
            WorldFiles.Entry read = add(file, path, now.size(), cancelled);
            entries.add(read);
            // A file changed within the clock's precision could change again without looking different.
            if (read.size() == now.size() && now.lastModifiedTime().toMillis() < started - 2000) {
                seen.put(path, new Seen(now.size(), now.lastModifiedTime().toMillis(), read.sha256()));
            }
        }
        seen.keySet().retainAll(paths);
        WorldFiles files;
        try {
            files = WorldFiles.of(entries);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
        byte[] list = files.encode().getBytes(StandardCharsets.UTF_8);
        String id = HEX.formatHex(sha256().digest(list));
        if (!has(id)) {
            Path tmp = Files.createTempFile(objects, "new", ".tmp");
            Files.write(tmp, list);
            moveInto(tmp, id);
        }
        return new Taken(id, list.length, files.bytes());
    }

    private WorldFiles.Entry add(Path file, String path, long expectedSize, BooleanSupplier cancelled) throws IOException {
        checkSpace(expectedSize);
        Path tmp = Files.createTempFile(objects, "new", ".tmp");
        try {
            MessageDigest sha = sha256();
            long size = 0;
            byte[] buffer = new byte[1 << 16];
            try (InputStream in = Files.newInputStream(file); OutputStream out = Files.newOutputStream(tmp)) {
                for (int n; (n = in.read(buffer)) >= 0; size += n) {
                    if (cancelled.getAsBoolean()) throw new IOException("Cancelled");
                    sha.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
            }
            String id = HEX.formatHex(sha.digest());
            if (!has(id)) moveInto(tmp, id);
            return new WorldFiles.Entry(path, size, id);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * Makes a copy official once all its files are here. A newest copy that was played separately from this one is
     * set aside first, so neither replaces the other.
     */
    synchronized Copy finish(WorldVersion version, String id, long listSize, long bytes) throws IOException {
        List<Copy> all = copies();
        Optional<Copy> newest = all.stream().filter(c -> !c.separate()).findFirst();
        if (newest.isPresent()) {
            Copy n = newest.get();
            switch (version.relationTo(n.version())) {
                case SAME -> {
                    if (n.id().equals(id)) return n; // nothing changed
                }
                case NEWER -> { }
                case SPLIT -> setAside(n);
                case OLDER -> throw new IOException("This computer already has a newer version");
                case OTHER_WORLD -> throw new IOException("Not the same shared world");
            }
        }
        return describe(version, id, listSize, bytes, false);
    }

    private Copy describe(WorldVersion version, String id, long listSize, long bytes, boolean separate) throws IOException {
        // Counted, not timed: a computer clock that jumps back must not make the newest copy look oldest.
        int order = 1 + highestOrder();
        Copy made = new Copy(order, id, listSize, version, Instant.ofEpochMilli(clock.millis()), bytes, separate);
        String text = String.join("\n", HEADER, id, Long.toString(listSize), version.encode(),
                Long.toString(made.madeAt().toEpochMilli()), Long.toString(bytes)) + "\n";
        Path tmp = home.resolve(order + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        move(tmp, home.resolve(order + (separate ? ".separate" : ".copy")));
        return made;
    }

    private int highestOrder() throws IOException {
        int highest = 0;
        try (Stream<Path> found = Files.list(home)) {
            for (Path p : found.toList()) {
                Matcher m = NAME.matcher(p.getFileName().toString());
                if (m.matches()) highest = Math.max(highest, Integer.parseInt(m.group(1)));
            }
        }
        return highest;
    }

    /**
     * Keeps the newest copy, the last copy of each of the {@code backups} sessions before it, and everything set
     * aside. Removes the rest, then the files nothing needs any more. Copies made during play belong to the session
     * they were made in, so they don't push out the backup from before it.
     *
     * @param inUse checksums still being sent to someone
     */
    public synchronized void prune(int backups, Collection<String> inUse) throws IOException {
        if (backups < 1) throw new IllegalArgumentException("Keep at least one backup");
        Set<String> sessions = new HashSet<>();
        for (Copy c : copies()) {
            if (c.separate()) continue;
            boolean first = sessions.add(session(c));
            if (!first || sessions.size() > backups + 1) Files.deleteIfExists(home.resolve(c.order() + ".copy"));
        }
        removeUnused(new HashSet<>(inUse));
    }

    /** What the host wrote down, or the version when there's nothing to read: a synced world, or an older Chain Link. */
    private String session(Copy c) {
        try {
            Optional<byte[]> info = read(c, SharedInfo.FILE, SharedInfo.MAX_BYTES);
            if (info.isPresent()) return SharedInfo.decode(new String(info.get(), StandardCharsets.UTF_8)).session().toString();
        } catch (IOException | IllegalArgumentException damaged) {
            // counted by itself, so nothing is removed because of it
        }
        return c.version().id();
    }

    private void removeUnused(Set<String> keep) throws IOException {
        if (!Files.isDirectory(objects)) return;
        List<Copy> copies = copies();
        try (Stream<Path> found = Files.list(home)) {
            long described = found.filter(p -> NAME.matcher(p.getFileName().toString()).matches()).count();
            if (described != copies.size()) return; // one can't be read: don't guess which files it needs
        }
        for (Copy c : copies) {
            keep.add(c.id());
            for (WorldFiles.Entry e : files(c).entries()) keep.add(e.sha256());
        }
        try (Stream<Path> found = Files.walk(objects, 2)) {
            for (Path p : found.filter(Files::isRegularFile).toList()) {
                if (!keep.contains(p.getFileName().toString())) deleteQuietly(p);
            }
        }
    }

    /**
     * Writes a copy out as a new world folder, which must not exist yet, checking every file. The copy stays.
     */
    public synchronized void restore(Copy copy, Path newWorld) throws IOException {
        if (Files.exists(newWorld)) throw new IOException("There is already something at " + newWorld);
        checkSpace(copy.bytes());
        Path parent = newWorld.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path partial = Files.createTempDirectory(parent, ".chainlink-");
        try {
            for (WorldFiles.Entry e : files(copy).entries()) {
                Path target = partial.resolve(e.path());
                Files.createDirectories(target.getParent());
                Files.copy(object(e.sha256()), target);
                if (!hash(target).equals(e.sha256())) throw new IOException("Damaged file in this copy: " + e.path());
            }
            Files.move(partial, newWorld);
        } catch (IOException | RuntimeException e) {
            deleteTree(partial);
            throw e;
        }
    }

    /** Removes every copy of this world from this computer. */
    public synchronized void deleteAll() throws IOException {
        // Descriptions first, so an interrupted delete never leaves a copy with missing files.
        for (Copy c : copies()) Files.deleteIfExists(home.resolve(c.order() + (c.separate() ? ".separate" : ".copy")));
        deleteTree(home);
        if (Files.exists(home)) throw new IOException("Some files are in use");
    }

    // ---- files ----

    static boolean isChecksum(String s) {
        return s != null && s.length() == 64 && s.chars().allMatch(c -> c >= '0' && c <= '9' || c >= 'a' && c <= 'f');
    }

    private Path object(String sha256) {
        if (!isChecksum(sha256)) throw new IllegalArgumentException("Not a checksum");
        return objects.resolve(sha256.substring(0, 2)).resolve(sha256);
    }

    public boolean has(String sha256) {
        return Files.isRegularFile(object(sha256));
    }

    /** Up to {@link #PIECE} bytes of a stored file. Empty past its end. */
    public byte[] piece(String sha256, long offset) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(object(sha256).toFile(), "r")) {
            long left = f.length() - offset;
            if (offset < 0 || left <= 0) return new byte[0];
            byte[] out = new byte[(int) Math.min(PIECE, left)];
            f.seek(offset);
            f.readFully(out);
            return out;
        }
    }

    // ---- receiving ----

    /** How much of a file has already arrived. Survives a lost connection and a restart. */
    synchronized long received(String sha256) throws IOException {
        Path part = part(sha256);
        return Files.isRegularFile(part) ? Files.size(part) : 0;
    }

    synchronized void append(String sha256, byte[] bytes) throws IOException {
        checkSpace(bytes.length);
        Files.createDirectories(incoming);
        try (OutputStream out = Files.newOutputStream(part(sha256), StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            out.write(bytes);
        }
    }

    /** Checks a received file and stores it. Returns false, and forgets it, when it isn't what was asked for. */
    synchronized boolean accept(String sha256) throws IOException {
        Path part = part(sha256);
        if (!hash(part).equals(sha256)) {
            Files.delete(part);
            return false;
        }
        Files.createDirectories(objects);
        moveInto(part, sha256);
        return true;
    }

    synchronized void forgetPart(String sha256) throws IOException {
        Files.deleteIfExists(part(sha256));
    }

    /** Drops half-received files that the newest copy doesn't need. */
    synchronized void clearIncoming() {
        deleteTree(incoming);
    }

    /** Reads a received file list. */
    WorldFiles receivedList(String id) throws IOException {
        return files(id);
    }

    static boolean listSizeOk(long size) {
        return size > 0 && size <= MAX_LIST;
    }

    private Path part(String sha256) {
        if (!isChecksum(sha256)) throw new IllegalArgumentException("Not a checksum");
        return incoming.resolve(sha256);
    }

    // ---- helpers ----

    private void checkSpace(long bytes) throws IOException {
        Files.createDirectories(home);
        if (Files.getFileStore(home).getUsableSpace() - bytes < KEEP_FREE) throw new IOException("Not enough free disk space");
    }

    private void moveInto(Path file, String sha256) throws IOException {
        Path to = object(sha256);
        Files.createDirectories(to.getParent());
        move(file, to);
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String hash(Path file) throws IOException {
        MessageDigest sha = sha256();
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            for (int n; (n = in.read(buffer)) >= 0; ) sha.update(buffer, 0, n);
        }
        return HEX.formatHex(sha.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible); // every Java has SHA-256
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException inUse) {
            // Windows keeps open files; the next cleanup tries again
        }
    }

    static void deleteTree(Path folder) {
        if (!Files.isDirectory(folder)) return;
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    deleteQuietly(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException e) {
                    deleteQuietly(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException leftForLater) {
            // nothing here counts as a copy without its description
        }
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "WorldStore[%s]", home.getFileName());
    }
}
