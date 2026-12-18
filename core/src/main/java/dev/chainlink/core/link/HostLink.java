package dev.chainlink.core.link;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The single source of truth for "is my world open, and at what address".
 *
 * <p>Everything else in Chain Link (copy link, invites, friends list, multiplayer menu) reads this
 * and listens for changes, so closing the world removes the link everywhere at once.
 * Thread-safe: e4mc reports from its own network thread, the game reads from the render thread.
 * A listener that throws is isolated so it cannot break the others or the caller.
 */
public final class HostLink {
    public enum Status { CLOSED, OPEN }

    public record Snapshot(Status status, JoinAddress address) {
        public static final Snapshot CLOSED = new Snapshot(Status.CLOSED, null);

        public boolean isOpen() {
            return status == Status.OPEN && address != null;
        }
    }

    private final List<Consumer<Snapshot>> listeners = new CopyOnWriteArrayList<>();
    private final Consumer<Throwable> errorSink;
    private volatile Snapshot current = Snapshot.CLOSED;

    public HostLink(Consumer<Throwable> errorSink) {
        this.errorSink = errorSink;
    }

    public Snapshot current() {
        return current;
    }

    public Optional<JoinAddress> address() {
        Snapshot s = current;
        return s.isOpen() ? Optional.of(s.address()) : Optional.empty();
    }

    /** e4mc assigned (or re-assigned after a reconnect) an address. */
    public void open(JoinAddress address) {
        if (address == null) return;
        publish(new Snapshot(Status.OPEN, address));
    }

    /** The tunnel stopped, the world closed, or e4mc went away. */
    public void close() {
        publish(Snapshot.CLOSED);
    }

    public void addListener(Consumer<Snapshot> listener) {
        listeners.add(listener);
    }

    private void publish(Snapshot next) {
        Snapshot previous;
        synchronized (this) {
            previous = current;
            if (previous.equals(next)) return;
            current = next;
        }
        for (Consumer<Snapshot> listener : listeners) {
            try {
                listener.accept(next);
            } catch (Throwable t) {
                errorSink.accept(t);
            }
        }
    }
}
