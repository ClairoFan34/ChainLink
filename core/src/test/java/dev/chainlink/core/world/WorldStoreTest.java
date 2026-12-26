package dev.chainlink.core.world;

import dev.chainlink.core.world.WorldStore.Copy;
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
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class WorldStoreTest {
    @TempDir
    Path dir;
    private Path world;
    private WorldStore store;
    private final WorldVersion first = WorldVersion.first();

    @BeforeEach
    void makeWorld() throws Exception {
        world = dir.resolve("saves").resolve("Caf\u00e9 World");
        store = store("2026-12-21T10:00:00Z");
        write("region/r.0.0.mca", "chunks");
        write("chainlink/allowed.json", "{\"discord\":1}");
        write("session.lock", "x");
        play(0);
    }

    private WorldStore store(String time) {
        return new WorldStore(dir.resolve("copies"), Clock.fixed(Instant.parse(time), ZoneOffset.UTC));
    }

    private void write(String path, String text) throws IOException {
        Path f = world.resolve(path);
        Files.createDirectories(f.getParent());
        Files.writeString(f, text);
    }

    private void play(int session) throws IOException {
        write("level.dat", "session " + session);
    }

    private Copy capture(WorldVersion v) throws IOException {
        return store.capture(world, v, () -> false);
    }

    private String level(Copy c) throws IOException {
        Path out = dir.resolve("out-" + c.order());
        store.restore(c, out);
        return Files.readString(out.resolve("level.dat"));
    }

    private long storedFiles() throws IOException {
        try (Stream<Path> s = Files.walk(dir.resolve("copies").resolve("files"))) {
            return s.filter(Files::isRegularFile).count();
        }
    }

    @Test
    void capturesSharedFilesOnlyAndRestoresThem() throws Exception {
        Copy c = capture(first);
        assertEquals(List.of("level.dat", "region/r.0.0.mca"),
                store.files(c).entries().stream().map(WorldFiles.Entry::path).toList());
        play(9);
        assertThrows(IOException.class, () -> store.restore(c, world));
        assertEquals("session 9", Files.readString(world.resolve("level.dat")));
        assertEquals("session 0", level(c));
    }

    @Test
    void anUnchangedWorldMakesNoNewCopy() throws Exception {
        assertEquals(capture(first), capture(first));
        assertEquals(1, store.copies().size());
    }

    @Test
    void seesChangesMadeRightAfterACapture() throws Exception {
        capture(first);
        play(1); // same length, maybe the same millisecond
        assertEquals("session 1", level(capture(first)));
    }

    @Test
    void keepsOneCopyPerVersionAndAsManyBackupsAsAsked() throws Exception {
        WorldVersion v = first;
        for (int session = 1; session <= 4; session++, v = v.next()) {
            for (int save = 0; save < 3; save++) {
                play(session * 10 + save);
                capture(v);
            }
        }
        store.prune(2, Set.of());
        List<Copy> left = store.copies();
        assertEquals(List.of(4, 3, 2), left.stream().map(c -> c.version().number()).toList());
        assertEquals("session 42", level(left.get(0)));
        assertEquals("session 32", level(left.get(1)));
        assertEquals("session 22", level(left.get(2)));
        assertEquals(1 + 3 + 3, storedFiles()); // the region once, three level.dat, three lists
        store.prune(1, Set.of());
        assertEquals(2, store.copies().size());
        assertThrows(IllegalArgumentException.class, () -> store.prune(0, Set.of()));
    }

    @Test
    void copiesDuringPlayCountAsOneBackup() throws Exception {
        WorldVersion v = first;
        for (int session = 1; session <= 3; session++) {
            var host = new SharedInfo.Player(UUID.randomUUID(), "Sam");
            Files.writeString(world.resolve(SharedInfo.FILE),
                    new SharedInfo(host, List.of(host), List.of(), UUID.randomUUID(), "").encode());
            for (int save = 0; save < 4; save++, v = v.next()) {
                play(session * 10 + save);
                capture(v);
                store.prune(1, Set.of());
            }
        }
        assertEquals(List.of("session 33", "session 23"), List.of(level(store.copies().get(0)), level(store.copies().get(1))));
        assertEquals(2, store.copies().size());
    }

    @Test
    void filesBeingSentAreNotRemoved() throws Exception {
        Copy old = capture(first);
        String sent = store.files(old).entries().get(0).sha256();
        play(1);
        capture(first);
        store.prune(1, Set.of(sent));
        assertTrue(store.has(sent));
        store.prune(1, Set.of());
        assertFalse(store.has(sent));
    }

    @Test
    void separatelyPlayedCopiesAreSetAsideForGood() throws Exception {
        capture(first);
        WorldVersion mine = first.next(), theirs = first.next();
        play(1);
        capture(mine);
        play(2);
        capture(theirs);
        WorldVersion v = theirs;
        for (int i = 3; i < 6; i++) {
            v = v.next();
            play(i);
            capture(v);
            store.prune(1, Set.of());
        }
        Copy aside = store.copies().stream().filter(Copy::separate).findFirst().orElseThrow();
        assertEquals("session 1", level(aside));
        assertEquals(3, store.copies().size());
        assertEquals(v, store.latest().orElseThrow().version());
    }

    @Test
    void neverGoesBackToAnOlderVersion() throws Exception {
        capture(first.next());
        play(1);
        assertThrows(IOException.class, () -> capture(first));
    }

    @Test
    void aClockThatJumpsBackDoesNotLoseTheNewestCopy() throws Exception {
        capture(first);
        play(1);
        store = store("2020-01-01T00:00:00Z");
        capture(first.next());
        store.prune(1, Set.of());
        assertEquals("session 1", level(store.latest().orElseThrow()));
    }

    @Test
    void aCancelledCaptureLeavesNothing() throws Exception {
        Copy c = capture(first);
        play(1);
        assertThrows(IOException.class, () -> store.capture(world, first.next(), () -> true));
        assertEquals(List.of(c), store.copies());
        store.prune(1, Set.of());
        assertEquals(3, storedFiles());
    }

    @Test
    void damageIsNoticedAndNeverRestored() throws Exception {
        Copy c = capture(first);
        String region = store.files(c).entries().get(1).sha256();
        Files.writeString(dir.resolve("copies/files").resolve(region.substring(0, 2)).resolve(region), "broken");
        Path out = dir.resolve("saves/New");
        assertThrows(IOException.class, () -> store.restore(c, out));
        try (Stream<Path> saves = Files.list(dir.resolve("saves"))) {
            assertEquals(1, saves.count());
        }
    }

    @Test
    void anUnreadableCopyStopsCleanupInsteadOfLosingItsFiles() throws Exception {
        capture(first);
        play(1);
        capture(first.next());
        Files.writeString(dir.resolve("copies/1.copy"), "scrambled");
        long before = storedFiles();
        store.prune(1, Set.of());
        assertEquals(before, storedFiles());
    }

    @Test
    void deletesEverything() throws Exception {
        capture(first);
        store.deleteAll();
        assertFalse(Files.exists(dir.resolve("copies")));
        assertEquals(List.of(), store.copies());
    }

    @Test
    void aWorldCanBeKeptAsideWithoutReplacingTheNewestCopy() throws Exception {
        Copy newest = capture(first.next());
        play(5);
        Copy aside = store.captureAside(world, first);
        assertTrue(aside.separate());
        assertEquals(newest, store.latest().orElseThrow());
        store.prune(1, Set.of());
        assertEquals("session 5", level(aside));
    }

    @Test
    void settingTheNewestAsideKeepsIt() throws Exception {
        Copy before = capture(first);
        play(1);
        Copy newest = capture(first.next());
        store.setAside(newest);
        assertEquals(before, store.latest().orElseThrow());
        assertEquals("session 1", level(store.copies().get(0)));
    }

    @Test
    void readsOneFileOfACopy() throws Exception {
        Copy c = capture(first);
        play(1);
        assertEquals("session 0", new String(store.read(c, "level.dat", 100).orElseThrow()));
        assertTrue(store.read(c, "level.dat", 3).isEmpty());
        assertTrue(store.read(c, "missing", 100).isEmpty());
    }
}
