package dev.chainlink.core.world;

import dev.chainlink.core.world.WorldFiles.Entry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorldFilesTest {
    private static final String A = "a".repeat(64);
    private static final String B = "b".repeat(64);

    @TempDir
    Path world;

    private void write(String path, String text) throws Exception {
        Path f = world.resolve(path);
        Files.createDirectories(f.getParent());
        Files.writeString(f, text);
    }

    @Test
    void scansSharedFilesWithForwardSlashes() throws Exception {
        write("level.dat", "abc");
        write("region/r.0.0.mca", "");
        write("session.lock", "x");
        write("chainlink/allowed.json", "{}");
        WorldFiles files = WorldFiles.scan(world);
        assertEquals(List.of("level.dat", "region/r.0.0.mca"), files.entries().stream().map(Entry::path).toList());
        assertEquals(3, files.bytes());
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", files.entries().get(0).sha256());
        assertTrue(WorldFiles.matches(world.resolve("level.dat"), files.entries().get(0)));
        write("level.dat", "abd");
        assertFalse(WorldFiles.matches(world.resolve("level.dat"), files.entries().get(0)));
    }

    @Test
    void onlyChangedFilesAreNeeded() {
        WorldFiles mine = WorldFiles.of(List.of(new Entry("same", 1, A), new Entry("changed", 2, A), new Entry("gone", 3, A)));
        WorldFiles host = WorldFiles.of(List.of(new Entry("same", 1, A), new Entry("changed", 5, B), new Entry("new", 7, B)));
        WorldFiles.Changes c = mine.changesTo(host);
        assertEquals(List.of("changed", "new"), c.get().stream().map(Entry::path).toList());
        assertEquals(List.of("gone"), c.delete());
        assertEquals(12, c.bytes());
        assertTrue(host.changesTo(host).isEmpty());
    }

    @Test
    void aFileWithOnlyItsCapitalsOrAccentsChangedIsNeverDeleted() {
        WorldFiles mine = WorldFiles.of(List.of(new Entry("data/cafe\u0301.dat", 1, A), new Entry("Map.dat", 1, A)));
        WorldFiles host = WorldFiles.of(List.of(new Entry("data/caf\u00e9.dat", 1, A), new Entry("map.dat", 1, B)));
        WorldFiles.Changes c = mine.changesTo(host);
        assertEquals(List.of(), c.delete());
        assertEquals(List.of("map.dat"), c.get().stream().map(Entry::path).toList());
    }

    @Test
    void survivesSending() {
        WorldFiles files = WorldFiles.of(List.of(new Entry("data/my caf\u00e9 map.dat", 4, A), new Entry("level.dat", 0, B)));
        assertEquals(files.entries(), WorldFiles.decode(files.encode()).entries());
        assertEquals(List.of(), WorldFiles.decode(WorldFiles.of(List.of()).encode()).entries());
    }

    @Test
    void refusesBadLists() {
        String head = "chainlink-files 1\n";
        for (String bad : List.of("", "hello\n", head + "x\n", head + A + " 1 ../level.dat\n", head + A + " -1 level.dat\n",
                head + A + " many level.dat\n", head + "zz 1 level.dat\n", head + A + " 1 chainlink/allowed.json\n",
                head + A + " 1 level.dat\n" + A + " 1 LEVEL.dat\n", head + A + " 1 data\n" + A + " 1 data/x\n",
                head + A + " 1 level.dat", head + A + " " + Long.MAX_VALUE + " a\n" + A + " 1 b\n")) {
            assertThrows(IllegalArgumentException.class, () -> WorldFiles.decode(bad), bad);
        }
    }
}
