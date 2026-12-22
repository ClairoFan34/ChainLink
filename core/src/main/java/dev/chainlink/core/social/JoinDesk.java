package dev.chainlink.core.social;

import dev.chainlink.core.link.JoinAddress;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The host's side of joining, for one opening of the world: answers friends who pressed Join with the address, sealed
 * for each of them, and otherwise says the world is open. The caller decides who may be answered.
 */
public final class JoinDesk {
    /** After this long, an answer makes way for friends who are still waiting. */
    static final long TURN_MS = 12_000;
    /** Asking for longer than this gets no more answers, so nobody can keep the status busy. */
    static final long MAX_MS = 45_000;

    private static final class Guest {
        private final String sealed;
        private final long firstAt;
        private long shownAt = -1;

        private Guest(String sealed, long firstAt) {
            this.sealed = sealed;
            this.firstAt = firstAt;
        }
    }

    private final JoinKeys keys = new JoinKeys();
    private final Map<String, Guest> guests = new HashMap<>();
    /** Friends' keys, in the order they'll be answered. */
    private final List<String> queue = new ArrayList<>();

    public String session() {
        return keys.publicKey();
    }

    /**
     * The party id to publish now.
     *
     * @param asking  keys of the allowed friends asking to join at this moment
     * @param allowed everyone allowed, most useful first
     */
    public String partyId(List<String> asking, JoinAddress address, List<UUID> allowed, long now) {
        Set<String> current = new HashSet<>(asking);
        guests.keySet().retainAll(current);
        queue.retainAll(current);
        for (String key : current) {
            if (guests.containsKey(key)) continue;
            // Sealed once per key; a friend who presses Join again uses a new key.
            Optional<String> sealed = keys.seal(key, HostBeacon.pack(address)).filter(s -> s.length() <= HostBeacon.ROOM);
            if (sealed.isEmpty()) continue;
            guests.put(key, new Guest(sealed.get(), now));
            queue.add(key);
        }
        queue.removeIf(key -> now - guests.get(key).firstAt >= MAX_MS);
        for (String key : List.copyOf(queue)) {
            Guest g = guests.get(key);
            if (g.shownAt < 0 || now - g.shownAt < TURN_MS) continue;
            queue.remove(key);
            queue.add(key);
            g.shownAt = -1;
        }
        List<String> answers = new ArrayList<>();
        int room = HostBeacon.ROOM;
        for (String key : queue) {
            Guest g = guests.get(key);
            if (g.sealed.length() > room) {
                g.shownAt = -1;
                continue;
            }
            room -= g.sealed.length() + 1;
            answers.add(g.sealed);
            if (g.shownAt < 0) g.shownAt = now;
        }
        return answers.isEmpty() ? HostBeacon.encode(session(), allowed) : HostBeacon.Answer.encode(session(), answers);
    }
}
