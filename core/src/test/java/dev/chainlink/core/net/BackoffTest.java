package dev.chainlink.core.net;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BackoffTest {
    @Test
    void waitsLongerEachTimeUpToFiveMinutes() {
        Backoff b = new Backoff();
        long[] expected = {5_000, 10_000, 20_000, 40_000, 80_000, 160_000, 300_000, 300_000};
        for (long ms : expected) assertEquals(ms, b.nextDelayMs());
    }

    @Test
    void onlyASteadyConnectionStartsTheWaitsOver() {
        Backoff b = new Backoff();
        b.nextDelayMs();
        b.connectionLasted(2_000);
        assertEquals(10_000, b.nextDelayMs());
        b.connectionLasted(60_000);
        assertEquals(5_000, b.nextDelayMs());
    }

    @Test
    void resetStartsOver() {
        Backoff b = new Backoff();
        b.nextDelayMs();
        b.nextDelayMs();
        b.reset();
        assertEquals(5_000, b.nextDelayMs());
    }
}
