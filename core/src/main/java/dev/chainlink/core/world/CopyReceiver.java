package dev.chainlink.core.world;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Fetches one copy of a shared world from the host, piece by piece. It asks for a few pieces at a time and asks for
 * more as they arrive, so it never floods the connection. Files that already arrived are kept when the host offers a
 * newer copy or the connection drops, so nothing is fetched twice.
 *
 * <p>Not thread-safe: use it from one worker thread.
 */
public final class CopyReceiver {
    static final int WINDOW = 8;
    static final long RETRY_MS = 30_000;
    private static final int MAX_BAD = 3;

    /** Asks the host for the piece of a file that starts at {@code offset}. */
    public interface Asker {
        void ask(String sha256, long offset);
    }

    /**
     * What the host has.
     *
     * @param listId checksum of the file list, which is fetched like any other file
     */
    public record Offer(WorldVersion version, String listId, long listSize, long bytes) {
        public Offer {
            if (!WorldStore.isChecksum(listId) || !WorldStore.listSizeOk(listSize) || bytes < 0) {
                throw new IllegalArgumentException("Bad offer");
            }
        }
    }

    private static final class Fetch {
        final long size;
        long have;
        long asked;

        Fetch(long size, long have) {
            this.size = size;
            this.have = have;
            this.asked = have;
        }
    }

    private final WorldStore store;
    private final Asker asker;
    private final Offer offer;
    private final Map<String, Fetch> active = new LinkedHashMap<>();
    private final Deque<WorldFiles.Entry> waiting = new ArrayDeque<>();
    private WorldFiles files;
    private long remaining;
    private long lastProgress;
    private int bad;

    public CopyReceiver(WorldStore store, Offer offer, Asker asker) {
        this.store = store;
        this.offer = offer;
        this.asker = asker;
    }

    public Offer offer() {
        return offer;
    }

    /** Bytes still to come. The whole world until the file list has arrived. */
    public long remaining() {
        return files == null ? offer.bytes() : remaining;
    }

    /** Starts fetching. Returns the finished copy when nothing was missing. */
    public Optional<WorldStore.Copy> start(long now) throws IOException {
        lastProgress = now;
        if (store.has(offer.listId())) return listArrived();
        fetch(offer.listId(), offer.listSize());
        return pump();
    }

    /** A piece arrived. Returns the finished copy once it's complete. Pieces nobody asked for are ignored. */
    public Optional<WorldStore.Copy> piece(String sha256, long offset, byte[] bytes, long now) throws IOException {
        Fetch f = active.get(sha256);
        if (f == null || offset != f.have || bytes.length == 0 || bytes.length > f.size - f.have) return Optional.empty();
        store.append(sha256, bytes);
        f.have += bytes.length;
        if (files != null) remaining -= bytes.length;
        lastProgress = now;
        if (f.have == f.size && arrived(sha256, f)) return listArrived();
        return pump();
    }

    /** Asks again when nothing has arrived for a while. */
    public void tick(long now) {
        if (now - lastProgress < RETRY_MS) return;
        lastProgress = now;
        for (Fetch f : active.values()) f.asked = f.have;
        ask();
    }

    /** Returns true when it was the file list. */
    private boolean arrived(String sha256, Fetch f) throws IOException {
        active.remove(sha256);
        if (!store.accept(sha256)) {
            if (++bad >= MAX_BAD) throw new IOException("Files keep arriving damaged");
            if (files != null) remaining += f.size;
            fetch(sha256, f.size);
            return false;
        }
        return files == null;
    }

    private Optional<WorldStore.Copy> listArrived() throws IOException {
        files = store.receivedList(offer.listId());
        if (files.bytes() != offer.bytes()) throw new IOException("The file list doesn't match the offer");
        Set<String> queued = new HashSet<>();
        for (WorldFiles.Entry e : files.entries()) {
            if (store.has(e.sha256()) || !queued.add(e.sha256())) continue;
            waiting.add(e);
            remaining += Math.max(0, e.size() - store.received(e.sha256()));
        }
        return pump();
    }

    private void fetch(String sha256, long size) throws IOException {
        long have = store.received(sha256);
        if (have > size) {
            store.forgetPart(sha256);
            have = 0;
        }
        active.put(sha256, new Fetch(size, have));
    }

    private Optional<WorldStore.Copy> pump() throws IOException {
        while (ask() && !waiting.isEmpty()) {
            WorldFiles.Entry next = waiting.poll();
            fetch(next.sha256(), next.size());
            Fetch f = active.get(next.sha256());
            if (f.have < f.size) continue;
            // An empty file, or one whose last piece arrived just before the connection dropped.
            if (f.size == 0) store.append(next.sha256(), new byte[0]);
            arrived(next.sha256(), f);
        }
        if (files == null || !active.isEmpty() || !waiting.isEmpty()) return Optional.empty();
        WorldStore.Copy done = store.finish(offer.version(), offer.listId(), offer.listSize(), offer.bytes());
        store.clearIncoming();
        return Optional.of(done);
    }

    /** Sends as many requests as allowed. Returns whether there is room for another file. */
    private boolean ask() {
        int out = 0;
        for (Fetch f : active.values()) out += pieces(f.asked - f.have);
        for (Map.Entry<String, Fetch> e : active.entrySet()) {
            Fetch f = e.getValue();
            while (out < WINDOW && f.asked < f.size) {
                asker.ask(e.getKey(), f.asked);
                f.asked = Math.min(f.size, f.asked + WorldStore.PIECE);
                out++;
            }
        }
        return out < WINDOW;
    }

    private static int pieces(long bytes) {
        return (int) ((bytes + WorldStore.PIECE - 1) / WorldStore.PIECE);
    }
}
