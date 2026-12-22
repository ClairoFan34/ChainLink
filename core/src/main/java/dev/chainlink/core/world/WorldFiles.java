package dev.chainlink.core.world;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Every file of one saved world with its size and checksum. A copy needs only the files whose checksums it doesn't
 * have yet. Building a list checks every name, so a list from another computer can't point outside the world.
 */
public final class WorldFiles {
    static final int MAX_FILES = 200_000;
    private static final String HEADER = "chainlink-files 1";

    /** One file: its path in the world folder (always with {@code /}), size in bytes and SHA-256 in hex. */
    public record Entry(String path, long size, String sha256) {}

    private final List<Entry> entries;
    private final long bytes;

    private WorldFiles(List<Entry> entries, long bytes) {
        this.entries = entries;
        this.bytes = bytes;
    }

    /** @throws IllegalArgumentException when a name, size or checksum isn't acceptable */
    public static WorldFiles of(List<Entry> files) {
        if (files.size() > MAX_FILES) throw new IllegalArgumentException("Too many files: " + files.size());
        Set<String> keys = new HashSet<>();
        long total = 0;
        for (Entry e : files) {
            if (!WorldPaths.isSafe(e.path())) {
                throw new IllegalArgumentException("This file name doesn't work on both Windows and macOS: " + e.path());
            }
            if (!WorldPaths.isShared(e.path())) throw new IllegalArgumentException("Not a shared file: " + e.path());
            if (!keys.add(WorldPaths.key(e.path()))) {
                throw new IllegalArgumentException("Two files would have the same name: " + e.path());
            }
            if (e.size() < 0 || e.sha256() == null || !e.sha256().matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Bad size or checksum: " + e.path());
            }
            try {
                total = Math.addExact(total, e.size());
            } catch (ArithmeticException tooBig) {
                throw new IllegalArgumentException("The world is too big");
            }
        }
        // A file can't also be a folder.
        for (String key : keys) {
            for (int i = key.indexOf('/'); i >= 0; i = key.indexOf('/', i + 1)) {
                if (keys.contains(key.substring(0, i))) throw new IllegalArgumentException("Both a file and a folder: " + key);
            }
        }
        List<Entry> sorted = new ArrayList<>(files);
        sorted.sort(Comparator.comparing(Entry::path));
        return new WorldFiles(List.copyOf(sorted), total);
    }

    /** Paths of all files under a world folder. Links are refused, since they can lead anywhere on the computer. */
    static List<String> list(Path world) throws IOException {
        if (!Files.isDirectory(world)) throw new IOException("Not a world folder: " + world);
        List<String> out = new ArrayList<>();
        Files.walkFileTree(world, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String path = world.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
                if (WorldPaths.isJunk(path)) return FileVisitResult.CONTINUE;
                if (!attrs.isRegularFile()) throw new IOException("The world contains a link: " + path);
                out.add(path);
                return FileVisitResult.CONTINUE;
            }
        });
        return out;
    }

    public List<Entry> entries() {
        return entries;
    }

    public long bytes() {
        return bytes;
    }

    /** One line per file: checksum, size, path. */
    public String encode() {
        StringBuilder s = new StringBuilder(HEADER).append('\n');
        for (Entry e : entries) s.append(e.sha256()).append(' ').append(e.size()).append(' ').append(e.path()).append('\n');
        return s.toString();
    }

    /** @throws IllegalArgumentException when the text isn't a valid list */
    public static WorldFiles decode(String text) {
        String[] lines = text.split("\n", MAX_FILES + 3);
        if (!lines[0].equals(HEADER) || !text.endsWith("\n")) throw new IllegalArgumentException("Not a Chain Link file list");
        List<Entry> out = new ArrayList<>();
        for (int i = 1; i < lines.length - 1; i++) {
            String[] parts = lines[i].split(" ", 3);
            if (parts.length != 3) throw new IllegalArgumentException("Bad line " + (i + 1));
            out.add(new Entry(parts[2], Long.parseLong(parts[1]), parts[0]));
        }
        return of(out);
    }
}
