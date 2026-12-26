package dev.chainlink.core.world;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldCopyTest {
    @TempDir
    Path dir;
    private Path world, to;

    @BeforeEach
    void makeWorld() throws IOException {
        world = Files.createDirectories(dir.resolve("World"));
        to = dir.resolve("Copy");
        Files.createDirectories(world.resolve("region"));
        Files.createDirectories(world.resolve("chainlink"));
        Files.writeString(world.resolve("level.dat"), "level");
        Files.writeString(world.resolve("region/r.0.0.mca"), "blocks");
        Files.writeString(world.resolve("chainlink/sync.txt"), "sync");
        Files.writeString(world.resolve("session.lock"), "x");
    }

    @Test
    void copiesWhatIsWantedAndLeavesTheOriginal() throws IOException {
        List<Long> progress = new ArrayList<>();
        WorldCopy.copy(world, to, p -> !p.equals("chainlink/sync.txt"), progress::add, () -> false);
        assertEquals("level", Files.readString(to.resolve("level.dat")));
        assertEquals("blocks", Files.readString(to.resolve("region/r.0.0.mca")));
        assertFalse(Files.exists(to.resolve("chainlink")));
        assertFalse(Files.exists(to.resolve("session.lock")));
        assertEquals(11, progress.get(progress.size() - 1));
        assertEquals(11, WorldCopy.size(world, p -> !p.startsWith("chainlink/")));
        assertTrue(Files.exists(world.resolve("chainlink/sync.txt")));
    }

    @Test
    void cancellingLeavesNoHalfCopy() {
        assertThrows(IOException.class, () -> WorldCopy.copy(world, to, p -> true, n -> {}, () -> true));
        assertFalse(Files.exists(to));
    }

    @Test
    void neverWritesIntoAFolderThatExists() throws IOException {
        Files.createDirectory(to);
        Files.writeString(to.resolve("mine.txt"), "mine");
        assertThrows(IOException.class, () -> WorldCopy.copy(world, to, p -> true, n -> {}, () -> false));
        assertEquals("mine", Files.readString(to.resolve("mine.txt")));
    }
}
