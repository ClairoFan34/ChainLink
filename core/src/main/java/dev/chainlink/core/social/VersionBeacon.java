package dev.chainlink.core.social;

import dev.chainlink.core.world.WorldVersion;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Which versions of shared worlds a player has, in the party id of their Discord status while they aren't hosting. See
 * {@link HostBeacon} for the other things a party id can hold. There are two forms:
 * <ul>
 *   <li>{@code cl3=<salt>~<worlds>}: for each world a fingerprint of its id, one of the version, and when that was
 *       played. This record.</li>
 *   <li>{@code cl3><salt>~<mark>}: "please open this world, I'd like your version" ({@link #request}).</li>
 * </ul>
 * Only someone who has the world knows its id, so nobody else can tell which world is meant. An older Chain Link ignores
 * both forms, and never says what it has: a friend who isn't mentioned may still have a newer version.
 *
 * @param salt random, new each time the game starts
 */
public record VersionBeacon(String salt, String worlds) {
    private static final String VERSIONS = "cl3=", REQUEST = "cl3>";
    private static final int SALT = 8, PART = 4, ENTRY = 3 * PART, MARK = 8;
    /** Most worlds that fit. */
    public static final int CAPACITY = (HostBeacon.MAX_LENGTH - VERSIONS.length() - SALT - 1) / ENTRY;
    private static final Pattern FORM = Pattern.compile(
            VERSIONS + "([A-Za-z0-9_-]{" + SALT + "})~((?:[A-Za-z0-9_-]{" + ENTRY + "})+)");
    /** Times are whole minutes since then, which fit for 31 years. */
    private static final Instant START = Instant.parse("2025-01-01T00:00:00Z");
    private static final int MAX_MINUTES = (1 << 24) - 1;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** A version of a world and when it was last played. */
    public record Played(WorldVersion version, Instant at) {}

    public static String newSalt() {
        byte[] b = new byte[SALT * 6 / 8];
        RANDOM.nextBytes(b);
        return text(b);
    }

    /** The party id for these worlds. Those past {@link #CAPACITY} are left out, so put the most useful first. */
    public static Optional<String> encode(String salt, List<Played> worlds) {
        if (worlds.isEmpty()) return Optional.empty();
        StringBuilder out = new StringBuilder(VERSIONS).append(salt).append('~');
        for (Played p : worlds.subList(0, Math.min(CAPACITY, worlds.size()))) {
            UUID world = p.version().world();
            out.append(worldTag(salt, world)).append(versionTag(salt, world, p.version().id())).append(minutes(p.at()));
        }
        return Optional.of(out.toString());
    }

    public static Optional<VersionBeacon> parse(String partyId) {
        if (partyId == null || partyId.length() > HostBeacon.MAX_LENGTH) return Optional.empty();
        var m = FORM.matcher(partyId);
        return m.matches() ? Optional.of(new VersionBeacon(m.group(1), m.group(2))) : Optional.empty();
    }

    /**
     * When their version of this world was played, if it's one that none of ours is or continues. It can be newer, or
     * played separately. Empty when we have everything they have, and when they don't mention the world.
     */
    public Optional<Instant> unknown(UUID world, Collection<WorldVersion> ours) {
        String tag = worldTag(salt, world);
        for (int i = 0; i < worlds.length(); i += ENTRY) {
            if (!worlds.startsWith(tag, i)) continue;
            String theirs = worlds.substring(i + PART, i + 2 * PART);
            for (WorldVersion v : ours) {
                if (theirs.equals(versionTag(salt, world, v.id()))) return Optional.empty();
                for (String before : v.history()) {
                    if (theirs.equals(versionTag(salt, world, before))) return Optional.empty();
                }
            }
            byte[] b = Base64.getUrlDecoder().decode(worlds.substring(i + 2 * PART, i + ENTRY));
            int minutes = (b[0] & 0xff) << 16 | (b[1] & 0xff) << 8 | b[2] & 0xff;
            return Optional.of(START.plus(Duration.ofMinutes(minutes)));
        }
        return Optional.empty();
    }

    /** The party id that asks the player with this salt to open the world. */
    public static String request(String salt, UUID world) {
        return REQUEST + salt + '~' + hash(salt + ":open:" + world, MARK);
    }

    private static String worldTag(String salt, UUID world) {
        return hash(salt + ":" + world, PART);
    }

    private static String versionTag(String salt, UUID world, String version) {
        return hash(salt + ":" + world + ":" + version, PART);
    }

    private static String minutes(Instant at) {
        int m = (int) Math.max(0, Math.min(MAX_MINUTES, Duration.between(START, at).toMinutes()));
        return text(new byte[]{(byte) (m >> 16), (byte) (m >> 8), (byte) m});
    }

    private static String hash(String text, int length) {
        try {
            return text(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, length);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has SHA-256
        }
    }

    private static String text(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
