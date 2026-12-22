package dev.chainlink.core.world;

import dev.chainlink.core.world.WorldFiles.Entry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorldFilesTest {
    private static final String A = "a".repeat(64);
    private static final String B = "b".repeat(64);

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
