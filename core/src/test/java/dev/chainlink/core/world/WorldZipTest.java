package dev.chainlink.core.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class WorldZipTest {
    @TempDir
    Path dir;

    private Path world() throws IOException {
        Path w = Files.createDirectories(dir.resolve("Café World"));
        Files.createDirectories(w.resolve("region"));
        Files.createDirectories(w.resolve("chainlink"));
        Files.writeString(w.resolve("level.dat"), "level");
        Files.write(w.resolve("region/r.0.0.mca"), new byte[200_000]);
        Files.writeString(w.resolve("datapack é.txt"), "x");
        Files.writeString(w.resolve("session.lock"), "lock");
        Files.writeString(w.resolve("chainlink/allowed.json"), "ids");
        return w;
    }

    @Test
    void comesBackTheSame() throws IOException {
        Path w = world(), zip = dir.resolve("w.zip"), out = dir.resolve("out");
        long[] read = {0};
        WorldZip.pack(w, zip, Map.of("sync.txt", "hello"), n -> read[0] = n, () -> false);
        assertEquals(WorldZip.size(w), read[0]);
        assertEquals(Map.of("sync.txt", "hello"), WorldZip.unpack(zip, out, () -> false));
        for (String f : new String[]{"level.dat", "region/r.0.0.mca", "datapack é.txt"}) {
            assertEquals(-1, Files.mismatch(w.resolve(f), out.resolve(f)), f);
        }
        assertFalse(Files.exists(out.resolve("session.lock")));
        assertFalse(Files.exists(out.resolve("chainlink")));
    }

    @Test
    void refusesBadZips() throws IOException {
        for (String name : new String[]{"../evil", "a/../../evil", "/evil", "C:\\evil", "level.DAT"}) {
            Path zip = dir.resolve("bad.zip");
            try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(zip))) {
                z.putNextEntry(new ZipEntry("level.dat"));
                z.putNextEntry(new ZipEntry(name));
            }
            assertThrows(IOException.class, () -> WorldZip.unpack(zip, dir.resolve("out"), () -> false), name);
            assertFalse(Files.exists(dir.resolve("out")));
            assertFalse(Files.exists(dir.resolve("evil")));
        }
        Files.writeString(dir.resolve("not.zip"), "nope");
        assertThrows(IOException.class, () -> WorldZip.unpack(dir.resolve("not.zip"), dir.resolve("out"), () -> false));
    }

    @Test
    void stops() throws IOException {
        Path w = world(), zip = dir.resolve("w.zip");
        assertThrows(IOException.class, () -> WorldZip.pack(w, zip, Map.of(), n -> {}, () -> true));
        WorldZip.pack(w, zip, Map.of(), n -> {}, () -> false);
        assertThrows(IOException.class, () -> WorldZip.unpack(zip, dir.resolve("out"), () -> true));
        assertFalse(Files.exists(dir.resolve("out")));
    }

    @Test
    void previewAndPictureAreAtTheStart() throws IOException {
        Path w = world(), zip = dir.resolve("w.zip");
        byte[] picture = new byte[9000];
        new java.util.Random(1).nextBytes(picture);
        Files.write(w.resolve("icon.png"), picture);
        byte[] big = new byte[300_000];
        new java.util.Random(2).nextBytes(big);
        Files.write(w.resolve("a.dat"), big);
        WorldPreview p = new WorldPreview(7200, 12, "hardcore", "1.21.1", 5, 6);
        WorldZip.pack(w, zip, Map.of(WorldZip.PREVIEW, p.encode(), "allowed.json", "x".repeat(100)), n -> {}, () -> false);
        byte[] all = Files.readAllBytes(zip);
        WorldZip.Head head = WorldZip.head(java.util.Arrays.copyOf(all, WorldZip.HEAD));
        assertEquals(p, WorldPreview.decode(head.preview()));
        assertArrayEquals(picture, head.picture());
        assertNull(WorldZip.head(java.util.Arrays.copyOf(all, 2000)).picture());
        assertEquals("", WorldZip.head(new byte[50]).preview());
        assertEquals(2, WorldZip.unpack(zip, dir.resolve("out"), () -> false).size());
    }

    @Test
    void damagedPreviewCountsAsUnknown() {
        assertEquals(WorldPreview.NONE, WorldPreview.decode("played=x\nday=-4\nmode=evil\n\u0000"));
    }
}
