package dev.chainlink.core.world;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * A whole world in one zip file, for Google Drive. The zip opens as an ordinary world folder. Chain Link's own notes go
 * under {@code chainlink/} and are handed back separately, never written into the world by themselves.
 */
public final class WorldZip {
    private static final String OURS = "chainlink/";
    /** The note that {@link #head} finds. */
    public static final String PREVIEW = "preview.txt";
    /** Minecraft's own picture of a world. */
    public static final String PICTURE = "icon.png";
    /** How much of a zip {@link #head} needs. The picture is 64 by 64 pixels, so this is plenty. */
    public static final int HEAD = 64 * 1024;
    private static final int MAX_NOTE = 4 << 20;

    private WorldZip() {}

    /**
     * Packs a closed world.
     *
     * @param notes small texts by name, stored under {@code chainlink/}
     * @param read  called with how many bytes of the world have been packed
     */
    public static void pack(Path world, Path zip, Map<String, String> notes, LongConsumer read, BooleanSupplier cancelled)
            throws IOException {
        List<String> paths = WorldFiles.list(world);
        Set<String> keys = new HashSet<>();
        long done = 0;
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip), StandardCharsets.UTF_8)) {
            out.setLevel(Deflater.BEST_SPEED); // region files are compressed already
            // The preview and the picture go first, so they can be read without the rest of the zip.
            Map<String, String> others = new TreeMap<>(notes);
            String preview = others.remove(PREVIEW);
            if (preview != null) note(out, PREVIEW, preview);
            paths = new ArrayList<>(paths);
            boolean picture = paths.remove(PICTURE);
            if (picture) paths.add(0, PICTURE);
            byte[] buf = new byte[64 * 1024];
            for (String path : paths) {
                if (!WorldPaths.isShared(path)) continue;
                if (!WorldPaths.isSafe(path) || !keys.add(WorldPaths.key(path))) {
                    throw new IOException("This file name doesn't work on both Windows and macOS: " + path);
                }
                out.putNextEntry(new ZipEntry(path));
                try (InputStream in = Files.newInputStream(world.resolve(path))) {
                    for (int n; (n = in.read(buf)) > 0; ) {
                        if (cancelled.getAsBoolean()) throw new IOException("Cancelled");
                        out.write(buf, 0, n);
                        done += n;
                        read.accept(done);
                    }
                }
                out.closeEntry();
            }
            for (var note : others.entrySet()) note(out, note.getKey(), note.getValue());
        }
    }

    private static void note(ZipOutputStream out, String name, String text) throws IOException {
        out.putNextEntry(new ZipEntry(OURS + name));
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    /** What the start of a zip shows about the world. {@code preview} is empty and {@code picture} null when missing. */
    public record Head(String preview, byte[] picture) {}

    /** Reads the preview and the picture from the first {@link #HEAD} bytes of a zip. Never fails on a cut-off one. */
    public static Head head(byte[] start) {
        String preview = "";
        byte[] picture = null;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(start), StandardCharsets.UTF_8)) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                boolean text = e.getName().equals(OURS + PREVIEW);
                if (!text && !e.getName().equals(PICTURE)) break;
                byte[] bytes = in.readNBytes(HEAD + 1);
                if (bytes.length > HEAD) break;
                if (text) preview = new String(bytes, StandardCharsets.UTF_8);
                else picture = bytes;
            }
        } catch (IOException | IllegalArgumentException cutOff) {
            // what was read before is still good
        }
        return new Head(preview, picture);
    }

    /** How big the world's files are, for a progress bar. */
    public static long size(Path world) throws IOException {
        long total = 0;
        for (String path : WorldFiles.list(world)) if (WorldPaths.isShared(path)) total += Files.size(world.resolve(path));
        return total;
    }

    /**
     * Unpacks into a new folder, which must not exist yet. Names are checked, so nothing lands outside it. When
     * something is wrong the folder is removed again.
     *
     * @return the notes given to {@link #pack}
     */
    public static Map<String, String> unpack(Path zip, Path folder, BooleanSupplier cancelled) throws IOException {
        Files.createDirectory(folder);
        try {
            Map<String, String> notes = new LinkedHashMap<>();
            Set<String> keys = new HashSet<>();
            try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip), StandardCharsets.UTF_8)) {
                byte[] buf = new byte[64 * 1024];
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                    if (e.isDirectory()) continue;
                    String path = e.getName();
                    if (!WorldPaths.isSafe(path) || !keys.add(WorldPaths.key(path)) || keys.size() > WorldFiles.MAX_FILES) {
                        throw new IOException("Bad file name in the zip");
                    }
                    if (!WorldPaths.isShared(path)) {
                        if (!path.startsWith(OURS)) continue;
                        byte[] note = in.readNBytes(MAX_NOTE + 1);
                        if (note.length > MAX_NOTE) throw new IOException("A note in the zip is too big");
                        notes.put(path.substring(OURS.length()), new String(note, StandardCharsets.UTF_8));
                        continue;
                    }
                    Path target = folder.resolve(path);
                    Files.createDirectories(target.getParent());
                    long room = Files.getFileStore(folder).getUsableSpace() - WorldStore.KEEP_FREE;
                    try (OutputStream out = Files.newOutputStream(target)) {
                        for (int n; (n = in.read(buf)) > 0; ) {
                            if (cancelled.getAsBoolean()) throw new IOException("Cancelled");
                            if ((room -= n) < 0) throw new IOException("Not enough free disk space");
                            out.write(buf, 0, n);
                        }
                    }
                }
            }
            if (!Files.isRegularFile(folder.resolve("level.dat"))) throw new IOException("There is no world in the zip");
            return notes;
        } catch (IOException | RuntimeException e) {
            WorldStore.deleteTree(folder);
            if (e instanceof IllegalArgumentException) throw new IOException("Damaged zip", e);
            if (e instanceof UncheckedIOException u) throw u.getCause();
            throw e;
        }
    }
}
