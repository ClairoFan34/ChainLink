package dev.chainlink.core.link;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class HostLinkTest {
    private static JoinAddress addr(String s) {
        return JoinAddress.parse(s).orElseThrow();
    }

    @Test
    void startsClosed() {
        HostLink link = new HostLink(t -> fail(t));
        assertFalse(link.current().isOpen());
        assertTrue(link.address().isEmpty());
    }

    @Test
    void openThenCloseNotifiesOnceEach() {
        List<HostLink.Snapshot> seen = new ArrayList<>();
        HostLink link = new HostLink(t -> fail(t));
        link.addListener(seen::add);

        link.open(addr("a.e4mc.link"));
        link.open(addr("a.e4mc.link")); // duplicate: no event
        assertEquals("a.e4mc.link", link.address().orElseThrow().serverAddress());
        link.close();
        link.close(); // duplicate: no event

        assertEquals(2, seen.size());
        assertTrue(seen.get(0).isOpen());
        assertFalse(seen.get(1).isOpen());
        assertTrue(link.address().isEmpty());
    }

    @Test
    void reassignedAddressReplacesOldOne() {
        HostLink link = new HostLink(t -> fail(t));
        link.open(addr("a.e4mc.link"));
        link.open(addr("b.e4mc.link"));
        assertEquals("b.e4mc.link", link.address().orElseThrow().host());
    }

    @Test
    void throwingListenerDoesNotBreakOthers() {
        List<Throwable> errors = new ArrayList<>();
        List<HostLink.Snapshot> seen = new ArrayList<>();
        HostLink link = new HostLink(errors::add);
        link.addListener(s -> { throw new IllegalStateException("boom"); });
        link.addListener(seen::add);

        assertDoesNotThrow(() -> link.open(addr("a.e4mc.link")));
        assertEquals(1, seen.size());
        assertEquals(1, errors.size());
    }

    @Test
    void openNullIsIgnored() {
        HostLink link = new HostLink(t -> fail(t));
        link.open(null);
        assertFalse(link.current().isOpen());
    }

    @Test
    void concurrentUpdatesEndConsistent() throws Exception {
        HostLink link = new HostLink(t -> fail(t));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 0; i < 200; i++) {
            int n = i;
            pool.submit(() -> {
                go.await();
                if (n % 2 == 0) link.open(addr("h" + n + ".e4mc.link")); else link.close();
                return null;
            });
        }
        go.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        link.close();
        assertFalse(link.current().isOpen());
    }
}
