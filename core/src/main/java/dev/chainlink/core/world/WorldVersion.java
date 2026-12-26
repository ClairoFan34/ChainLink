package dev.chainlink.core.world;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Which version of a shared world a copy is. Each hosting session makes a new version that remembers the ones before
 * it. That tells an older copy, which can simply be updated, from two copies that were played separately.
 *
 * @param world   the shared world, the same on every computer
 * @param number  1 for the first version, one more for each session. For display only: two copies can share a number
 * @param id      random id of this version
 * @param history ids of the versions before it, newest first
 */
public record WorldVersion(UUID world, int number, String id, List<String> history) {
    static final int MAX_HISTORY = 1000;
    private static final SecureRandom RANDOM = new SecureRandom();

    public enum Relation {
        SAME,
        /** This copy continues the other one, so the other can be updated to it. */
        NEWER,
        /** The other copy continues this one. */
        OLDER,
        /** Both were played separately. Someone has to choose; nothing may be overwritten. */
        SPLIT,
        /** Not the same shared world at all. */
        OTHER_WORLD
    }

    public WorldVersion {
        Objects.requireNonNull(world, "world");
        if (number < 1) throw new IllegalArgumentException("Bad version number");
        checkId(id);
        history = List.copyOf(history);
        if (history.size() > MAX_HISTORY) throw new IllegalArgumentException("History too long");
        history.forEach(WorldVersion::checkId);
        if (history.contains(id)) throw new IllegalArgumentException("A version can't come before itself");
    }

    private static void checkId(String id) {
        if (id == null || !id.matches("[0-9a-f]{16}")) throw new IllegalArgumentException("Bad version id");
    }

    /** A world that has just become shared. */
    public static WorldVersion first() {
        return new WorldVersion(UUID.randomUUID(), 1, newId(), List.of());
    }

    /** The version a new hosting session makes from this copy. */
    public WorldVersion next() {
        List<String> before = new ArrayList<>();
        before.add(id);
        before.addAll(history);
        if (before.size() > MAX_HISTORY) before = before.subList(0, MAX_HISTORY);
        return new WorldVersion(world, number + 1, newId(), before);
    }

    /**
     * The version that carries on after a choice between two copies that were played separately. It counts as newer
     * than both, so every computer that has either one is updated to it.
     */
    public WorldVersion after(WorldVersion other) {
        if (!world.equals(other.world)) throw new IllegalArgumentException("Not the same shared world");
        LinkedHashSet<String> before = new LinkedHashSet<>(List.of(id, other.id));
        before.addAll(history);
        before.addAll(other.history);
        return new WorldVersion(world, Math.max(number, other.number) + 1, newId(),
                before.stream().limit(MAX_HISTORY).toList());
    }

    /**
     * How this copy relates to another. A copy more than {@value #MAX_HISTORY} sessions old reads as SPLIT, which is
     * the safe answer: it asks instead of overwriting.
     */
    public Relation relationTo(WorldVersion other) {
        if (!world.equals(other.world)) return Relation.OTHER_WORLD;
        if (id.equals(other.id)) return Relation.SAME;
        if (history.contains(other.id)) return Relation.NEWER;
        if (other.history.contains(id)) return Relation.OLDER;
        return Relation.SPLIT;
    }

    /** Whether everything in the version with this id is in this one too: it's the same one, or continues it. */
    public boolean includes(String other) {
        return id.equals(other) || history.contains(other);
    }

    /** One line of text, for a file or a message. */
    public String encode() {
        return world + " " + number + " " + id + " " + String.join(",", history);
    }

    /** @throws IllegalArgumentException when the text isn't a version */
    public static WorldVersion decode(String text) {
        String[] f = text.split(" ", -1);
        if (f.length != 4) throw new IllegalArgumentException("Not a version");
        return new WorldVersion(UUID.fromString(f[0]), Integer.parseInt(f[1]), f[2],
                f[3].isEmpty() ? List.of() : List.of(f[3].split(",", -1)));
    }

    private static String newId() {
        byte[] b = new byte[8];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
