package dev.chainlink.core.world;

import dev.chainlink.core.world.WorldBackups.Backup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class WorldBackupsTest {
    private static final UUID ID = UUID.randomUUID();

    @TempDir
    Path dir;
    private Path world;
    private Path store;

    @BeforeEach
    void makeWorld() throws Exception {
        world = dir.resolve("saves").resolve("Caf\u00e9 World");
        store = dir.resolve("chainlink-backups");
        Files.createDirectories(world.resolve("region"));
        Files.createDirectories(world.resolve("chainlink"));
        Files.writeString(world.resolve("region").resolve("r.0.0.mca"), "chunks");
        Files.writeString(world.resolve("chainlink").resolve("allowed.json"), "{}");
        Files.writeString(world.resolve("session.lock"), "x");
        play(0);
    }

    private void play(int session) throws Exception {
        Files.writeString(world.resolve("level.dat"), "session " + session);
    }

    private WorldBackups backups(String time) {
        return new WorldBackups(store, ID, Clock.fixed(Instant.parse(time), ZoneOffset.UTC));
    }

    private static String level(Backup b) throws IOException {
        return Files.readString(b.folder().resolve("level.dat"));
    }

    @Test
    void keepsOnlyAsManyAsAsked() throws Exception {
        WorldBackups b = backups("2026-12-21T10:00:00Z");
        for (int i = 1; i <= 4; i++) {
            play(i);
            b.create(world, 3);
        }
        assertEquals(List.of(4, 3, 2), b.list().stream().map(Backup::order).toList());
        play(5);
        b.create(world, 1); // the setting was lowered
        assertEquals(1, b.list().size());
        assertEquals("session 5", level(b.list().get(0)));
        assertThrows(IllegalArgumentException.class, () -> b.create(world, 0));
    }

    @Test
    void aClockThatJumpsBackDoesNotLoseTheNewestBackup() throws Exception {
        backups("2026-12-21T10:00:00Z").create(world, 1);
        play(2);
        backups("2020-01-01T00:00:00Z").create(world, 1);
        List<Backup> left = backups("2026-12-21T10:00:00Z").list();
        assertEquals(1, left.size());
        assertEquals("session 2", level(left.get(0)));
        assertEquals(Instant.parse("2020-01-01T00:00:00Z"), left.get(0).madeAt());
    }

    @Test
    void separateVersionsAreNeverRemoved() throws Exception {
        WorldBackups b = backups("2026-12-21T10:00:00Z");
        b.keepSeparate(world);
        for (int i = 0; i < 3; i++) b.create(world, 1);
        assertEquals(1, b.list().size());
        assertEquals(1, b.listSeparate().size());
    }

    @Test
    void aFailedBackupLeavesTheOldOneAlone() throws Exception {
        WorldBackups b = backups("2026-12-21T10:00:00Z");
        b.create(world, 1);
        assertThrows(IOException.class, () -> b.create(dir.resolve("missing"), 1));
        assertEquals("session 0", level(b.list().get(0)));
        try (Stream<Path> in = Files.list(b.list().get(0).folder().getParent())) {
            assertEquals(1, in.count()); // nothing half finished left behind
        }
    }

    @Test
    void leftoversFromACrashAreIgnoredThenCleaned() throws Exception {
        WorldBackups b = backups("2026-12-21T10:00:00Z");
        Path folder = b.create(world, 1).folder().getParent();
        Path leftover = Files.createDirectories(folder.resolve(".partial-123").resolve("region")).getParent();
        Path notOurs = Files.createDirectories(folder.resolve("my own copy"));
        assertEquals(1, b.list().size());
        b.create(world, 1);
        assertFalse(Files.exists(leftover));
        assertTrue(Files.exists(notOurs));
    }

    @Test
    void restoresIntoANewWorldOnly() throws Exception {
        WorldBackups b = backups("2026-12-21T10:00:00Z");
        Backup made = b.create(world, 1);
        play(9);
        assertThrows(IOException.class, () -> b.restore(made, world));
        assertEquals("session 9", Files.readString(world.resolve("level.dat")));
        Path copy = world.resolveSibling("Restored");
        b.restore(made, copy);
        assertEquals("session 0", Files.readString(copy.resolve("level.dat")));
        assertEquals("{}", Files.readString(copy.resolve("chainlink").resolve("allowed.json")));
        assertFalse(Files.exists(copy.resolve("session.lock")));
        assertEquals(1, b.list().size());
    }
}
