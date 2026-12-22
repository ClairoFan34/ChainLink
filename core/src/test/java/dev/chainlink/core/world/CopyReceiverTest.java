package dev.chainlink.core.world;

import dev.chainlink.core.world.CopyReceiver.Offer;
import dev.chainlink.core.world.WorldStore.Copy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CopyReceiverTest {
    private record Ask(String sha256, long offset) {}

    @TempDir
    Path dir;
    private Path world;
    private WorldStore host;
    private WorldStore mine;
    private final WorldVersion version = WorldVersion.first();
    private final Deque<Ask> asks = new ArrayDeque<>();
    private long sent;

    @BeforeEach
    void setUp() throws Exception {
        world = dir.resolve("world");
        host = new WorldStore(dir.resolve("host"), Clock.systemUTC());
        mine = new WorldStore(dir.resolve("mine"), Clock.systemUTC());
        Files.createDirectories(world.resolve("region"));
        byte[] region = new byte[WorldStore.PIECE * 20 + 7];
        new Random(1).nextBytes(region);
        Files.write(world.resolve("region/r.0.0.mca"), region);
        Files.write(world.resolve("region/r.0.1.mca"), region); // the same content twice
        Files.write(world.resolve("empty.dat"), new byte[0]);
        Files.writeString(world.resolve("level.dat"), "one");
    }

    private Offer offer(WorldVersion v) throws IOException {
        Copy c = host.capture(world, v, () -> false);
        return new Offer(c.version(), c.id(), c.listSize(), c.bytes());
    }

    private CopyReceiver receiver(Offer o) {
        asks.clear();
        return new CopyReceiver(mine, o, (sha, offset) -> asks.add(new Ask(sha, offset)));
    }

    /** Answers up to {@code pieces} requests. */
    private Optional<Copy> serve(CopyReceiver r, int pieces) throws IOException {
        Optional<Copy> done = Optional.empty();
        for (; pieces > 0 && !asks.isEmpty() && done.isEmpty(); pieces--) {
            assertTrue(asks.size() <= CopyReceiver.WINDOW);
            Ask a = asks.poll();
            byte[] bytes = host.piece(a.sha256(), a.offset());
            sent += bytes.length;
            done = r.piece(a.sha256(), a.offset(), bytes, 0);
        }
        return done;
    }

    private Optional<Copy> run(Offer o) throws IOException {
        CopyReceiver r = receiver(o);
        Optional<Copy> done = r.start(0);
        return done.isPresent() ? done : serve(r, 10_000);
    }

    @Test
    void copiesAWorldThenOnlyWhatChanged() throws Exception {
        Offer o = offer(version);
        Copy c = run(o).orElseThrow();
        assertEquals(o.listId(), c.id());
        long region = Files.size(world.resolve("region/r.0.0.mca"));
        assertTrue(sent < region + 2000, "sent the same content twice: " + sent);
        Path out = dir.resolve("out");
        mine.restore(c, out);
        assertArrayEquals(Files.readAllBytes(world.resolve("region/r.0.1.mca")), Files.readAllBytes(out.resolve("region/r.0.1.mca")));
        assertEquals(0, Files.size(out.resolve("empty.dat")));

        sent = 0;
        Files.writeString(world.resolve("level.dat"), "two!");
        Files.delete(world.resolve("empty.dat"));
        Copy second = run(offer(version.next())).orElseThrow();
        assertTrue(sent < 1000, "sent " + sent);
        assertEquals(3, mine.files(second).entries().size());
        assertEquals(2, mine.copies().size());

        sent = 0;
        Offer same = new Offer(second.version(), second.id(), second.listSize(), second.bytes());
        assertEquals(second, run(same).orElseThrow());
        assertEquals(0, sent);
    }

    @Test
    void continuesAfterALostConnection() throws Exception {
        Offer o = offer(version);
        CopyReceiver r = receiver(o);
        r.start(0);
        assertTrue(serve(r, 12).isEmpty());
        assertEquals(java.util.List.of(), mine.copies());
        long before = sent;
        assertTrue(before > WorldStore.PIECE * 8L);
        assertTrue(run(o).isPresent());
        assertTrue(sent < o.bytes() / 2 + 2000, "fetched something twice: " + sent);
    }

    @Test
    void reportsWhatIsLeft() throws Exception {
        Offer o = offer(version);
        CopyReceiver r = receiver(o);
        r.start(0);
        assertEquals(o.bytes(), r.remaining());
        serve(r, 1); // the list
        long all = r.remaining();
        assertEquals(Files.size(world.resolve("region/r.0.0.mca")) + 3, all);
        serve(r, 2);
        assertTrue(r.remaining() < all && r.remaining() > 0);
        serve(r, 10_000);
        assertEquals(0, r.remaining());
    }

    @Test
    void asksAgainWhenPiecesGetLost() throws Exception {
        CopyReceiver r = receiver(offer(version));
        r.start(0);
        serve(r, 5);
        asks.clear(); // the host forgot
        r.tick(CopyReceiver.RETRY_MS - 1);
        assertTrue(asks.isEmpty());
        r.tick(CopyReceiver.RETRY_MS);
        assertTrue(serve(r, 10_000).isPresent());
    }

    @Test
    void damagedFilesAreFetchedAgainAndGivenUpOnWhenItKeepsHappening() throws Exception {
        Offer o = offer(version);
        CopyReceiver r = receiver(o);
        r.start(0);
        Ask list = asks.poll();
        byte[] good = host.piece(list.sha256(), 0), wrong = good.clone();
        wrong[wrong.length - 2] ^= 1;
        r.piece(list.sha256(), 0, wrong, 0);
        assertEquals(new Ask(list.sha256(), 0), asks.poll()); // asked again
        r.piece(list.sha256(), 0, wrong, 0);
        asks.clear();
        assertThrows(IOException.class, () -> r.piece(list.sha256(), 0, wrong, 0));
        assertEquals(java.util.List.of(), mine.copies());
    }

    @Test
    void ignoresPiecesNobodyAskedFor() throws Exception {
        Offer o = offer(version);
        CopyReceiver r = receiver(o);
        r.start(0);
        assertTrue(r.piece("a".repeat(64), 0, new byte[10], 0).isEmpty());
        assertTrue(r.piece(o.listId(), 5, new byte[10], 0).isEmpty());
        assertTrue(r.piece(o.listId(), 0, new byte[(int) o.listSize() + 1], 0).isEmpty());
        assertTrue(serve(r, 10_000).isPresent());
    }

    @Test
    void refusesAListThatIsBiggerThanWasOffered() throws Exception {
        Offer o = offer(version);
        assertThrows(IOException.class, () -> run(new Offer(o.version(), o.listId(), o.listSize(), 5)));
        assertThrows(IllegalArgumentException.class, () -> new Offer(version, "../../x", 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new Offer(version, "a".repeat(64), Long.MAX_VALUE, 1));
    }
}
