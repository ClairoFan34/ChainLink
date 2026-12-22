package dev.chainlink.core.social;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Friends' worlds this player can join right now, and the news worth a pop-up: a friend started hosting, or closed
 * their world. Fed with what friends' Discord statuses say, about once a second.
 */
public final class OpenWorlds {
    /**
     * What a friend's status says. BUSY: still hosting, but their status is being used to let someone join, so it
     * doesn't say who is allowed right now. UNKNOWN: they look offline, which may be a short connection drop.
     */
    public enum State { OPEN, NOT_OPEN, BUSY, UNKNOWN }

    /** @param beacon set only when {@code state} is OPEN: hosting, and this player is allowed in */
    public record Seen(State state, HostBeacon beacon) {
        public static final Seen NOT_OPEN = new Seen(State.NOT_OPEN, null);
        public static final Seen BUSY = new Seen(State.BUSY, null);
        public static final Seen UNKNOWN = new Seen(State.UNKNOWN, null);

        public static Seen open(HostBeacon beacon) {
            return new Seen(State.OPEN, beacon);
        }
    }

    /** Hosts whose world just opened to this player, and hosts whose world just stopped being open to them. */
    public record News(List<Long> opened, List<Long> closed) {}

    private record Entry(HostBeacon beacon, long lastSeenAt) {}

    /** How long a world stays listed after its host drops off Discord. */
    static final long OFFLINE_GRACE_MS = 15_000;

    private final Map<Long, Entry> open = new LinkedHashMap<>();
    /** Sessions already announced whose host dropped offline, so reconnecting doesn't pop up again. */
    private final Map<Long, String> announced = new HashMap<>();

    /** Friends missing from {@code seen} count as UNKNOWN. */
    public News update(Map<Long, Seen> seen, long now) {
        List<Long> opened = new ArrayList<>(), closed = new ArrayList<>();
        for (Iterator<Map.Entry<Long, Entry>> it = open.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Entry> e = it.next();
            State state = seen.getOrDefault(e.getKey(), Seen.UNKNOWN).state();
            if (state == State.BUSY) e.setValue(new Entry(e.getValue().beacon(), now));
            if (state == State.NOT_OPEN) {
                closed.add(e.getKey());
                it.remove();
            } else if (state == State.UNKNOWN && now - e.getValue().lastSeenAt() >= OFFLINE_GRACE_MS) {
                announced.put(e.getKey(), e.getValue().beacon().session());
                it.remove();
            }
        }
        seen.forEach((id, s) -> {
            if (s.state() == State.NOT_OPEN) announced.remove(id);
            if (s.state() != State.OPEN) return;
            Entry before = open.get(id);
            String known = before != null ? before.beacon().session() : announced.remove(id);
            boolean isNew = !s.beacon().session().equals(known);
            if (isNew) open.remove(id); // re-added last, so the list stays newest first
            open.put(id, new Entry(s.beacon(), now));
            if (isNew) opened.add(id);
        });
        return new News(opened, closed);
    }

    public Optional<HostBeacon> from(long hostId) {
        return Optional.ofNullable(open.get(hostId)).map(Entry::beacon);
    }

    /** Hosts with a world open to this player, newest first. */
    public List<Long> hosts() {
        List<Long> out = new ArrayList<>(open.keySet());
        Collections.reverse(out);
        return out;
    }

    public void clear() {
        open.clear();
        announced.clear();
    }
}
