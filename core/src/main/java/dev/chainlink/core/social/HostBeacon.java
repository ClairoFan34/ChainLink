package dev.chainlink.core.social;

import dev.chainlink.core.link.JoinAddress;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * How a host's Chain Link tells friends' games "my world is open, and you can join". It is written as the Discord
 * party id of the host's status, which Discord doesn't display, so no message has to be sent to anyone.
 *
 * <p>Format: {@code cl2~<session>~<address>~<tags>}. The session is random for each time the world opens. Each tag is
 * a short fingerprint of an allowed player's Minecraft account id, so a friend's game knows whether to offer Join.
 *
 * <p>This is not a secret: anyone who can read the host's Discord status with their own tools can read the address.
 * What keeps strangers out is the whitelist, and Chain Link never publishes this while the whitelist or account
 * checks are off. A tag can match the wrong player about once in 260,000; the whitelist still refuses them.
 */
public record HostBeacon(String session, JoinAddress address, Set<String> tags) {
    /** Discord's limit for a party id. */
    static final int MAX_LENGTH = 128;
    private static final int TAG_LENGTH = 3;
    private static final String PREFIX = "cl2~";
    private static final Pattern SESSION = Pattern.compile("[A-Za-z0-9_-]{8}");
    private static final Pattern TAGS = Pattern.compile("(?:[A-Za-z0-9_-]{" + TAG_LENGTH + "})*");
    private static final SecureRandom RANDOM = new SecureRandom();

    public HostBeacon {
        tags = Set.copyOf(tags);
    }

    /** A fresh id for one hosting session. Random, so it can't be guessed or linked across sessions. */
    public static String newSession() {
        byte[] b = new byte[6];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** How many allowed players fit beside this address (over 20 for e4mc's addresses). */
    public static int capacity(JoinAddress address) {
        return Math.max(0, (MAX_LENGTH - PREFIX.length() - 8 - 2 - address.serverAddress().length()) / TAG_LENGTH);
    }

    /** The party id to publish. Players past {@link #capacity} are left out, so put the most useful first. */
    public static String encode(String session, JoinAddress address, List<UUID> allowed) {
        String text = address.serverAddress();
        if (PREFIX.length() + 8 + 2 + text.length() > MAX_LENGTH) return PREFIX + session; // too long to announce
        StringBuilder out = new StringBuilder(PREFIX).append(session).append('~').append(text).append('~');
        allowed.stream().distinct().limit(capacity(address)).forEach(id -> out.append(tag(session, id)));
        return out.toString();
    }

    /** Reads a friend's party id. Empty for anything that isn't a well-formed Chain Link one. */
    public static Optional<HostBeacon> parse(String partyId) {
        if (partyId == null || partyId.length() > MAX_LENGTH || !partyId.startsWith(PREFIX)) return Optional.empty();
        String[] parts = partyId.split("~", -1);
        if (parts.length != 4 || !SESSION.matcher(parts[1]).matches() || !TAGS.matcher(parts[3]).matches()) {
            return Optional.empty();
        }
        Set<String> tags = new HashSet<>();
        for (int i = 0; i < parts[3].length(); i += TAG_LENGTH) tags.add(parts[3].substring(i, i + TAG_LENGTH));
        return JoinAddress.parse(parts[2]).map(a -> new HostBeacon(parts[1], a, tags));
    }

    /** Whether the host allows this Minecraft account. */
    public boolean allows(UUID player) {
        return player != null && tags.contains(tag(session, player));
    }

    private static String tag(String session, UUID player) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((session + ":" + player).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash).substring(0, TAG_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has SHA-256
        }
    }
}
