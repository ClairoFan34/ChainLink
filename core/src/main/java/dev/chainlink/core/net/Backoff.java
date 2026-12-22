package dev.chainlink.core.net;

/**
 * How long to wait before each new try at a connection: 5 seconds, then twice as long each time, up to 5 minutes.
 * A connection that lasted a while starts the waits over; one that drops right away doesn't, so a connection that
 * keeps failing is never retried in a tight loop. Not thread safe: use from one thread.
 */
public final class Backoff {
    static final long FIRST_MS = 5_000, LONGEST_MS = 300_000, STEADY_MS = 60_000;

    private long next = FIRST_MS;

    /** The wait before the next try. Each call doubles the one after it. */
    public long nextDelayMs() {
        long delay = next;
        next = Math.min(LONGEST_MS, next * 2);
        return delay;
    }

    /** A connection ended after being up this long. */
    public void connectionLasted(long ms) {
        if (ms >= STEADY_MS) reset();
    }

    /** Start over, e.g. because the player asked to try again. */
    public void reset() {
        next = FIRST_MS;
    }
}
