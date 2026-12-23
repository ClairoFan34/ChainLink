package dev.chainlink.core.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class WorldSwapTest {
    @TempDir
    Path saves;

    private Path folder(String name, String text) throws IOException {
        Path f = Files.createDirectory(saves.resolve(name));
        Files.writeString(f.resolve("level.dat"), text);
        return f;
    }

    @Test
    void replacesAndTidiesUp() throws IOException {
        Path world = folder("World", "old");
        WorldSwap.replace(world, folder(".chainlink-new-1", "new"));
        assertEquals("new", Files.readString(world.resolve("level.dat")));
        WorldSwap.replace(saves.resolve("Other"), folder(".chainlink-new-2", "x"));
        try (var all = Files.list(saves)) {
            assertEquals(2, all.count());
        }
    }

    @Test
    void putsAWorldBackAfterACrash() throws IOException {
        folder(".chainlink-old-World", "old");
        folder(".chainlink-new-1", "half");
        folder("Kept", "now");
        folder(".chainlink-old-Kept", "before");
        WorldSwap.recover(saves);
        assertEquals("old", Files.readString(saves.resolve("World/level.dat")));
        assertEquals("now", Files.readString(saves.resolve("Kept/level.dat")));
        try (var all = Files.list(saves)) {
            assertEquals(2, all.count());
        }
    }
}
