package dev.chainlink.core.social;

import dev.chainlink.core.link.JoinAddress;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What Chain Link writes in the party id of a player's Discord status, which Discord doesn't display. Friends' games
 * talk through it, so no Discord message is sent to anyone. There are three forms:
 * <ul>
 *   <li>{@code cl3~<host key>~<tags>}: "my world is open". Each tag is a short fingerprint of an allowed player's
 *       Minecraft account id, so a friend's game knows whether to offer Join. This record.</li>
 *   <li>{@code cl3?<friend key>~<host mark>}: "I pressed Join" ({@link Ask}).</li>
 *   <li>{@code cl3!<host key>~<sealed>.<sealed>}: the join address, sealed so that only the friend who asked can
 *       read it ({@link Answer}).</li>
 * </ul>
 * Others may be able to read a status with their own tools, so the address is never in it in readable form.
 * A tag can match the wrong player about once in 260,000; the host still checks who is asking.
 *
 * @param session the host's public key, new each time the world opens
 */
public record HostBeacon(String session, Set<String> tags) {
    /** Discord's limit for a party id. */
    static final int MAX_LENGTH = 128;
    private static final int TAG_LENGTH = 3;
    private static final String OPEN = "cl3~", ASK = "cl3?", ANSWER = "cl3!";
    /** Room after the prefix, a key and the separator. */
    static final int ROOM = MAX_LENGTH - OPEN.length() - JoinKeys.KEY_CHARS - 1;
    /** Most allowed players that fit. */
    public static final int CAPACITY = ROOM / TAG_LENGTH;
    private static final Pattern TAGS = Pattern.compile("(?:[A-Za-z0-9_-]{" + TAG_LENGTH + "})*");
    private static final Pattern SEALED = Pattern.compile("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*");
    private static final String E4MC = "e4mc.link";

    public HostBeacon {
        tags = Set.copyOf(tags);
    }

    /** The party id of an open world. Players past {@link #CAPACITY} are left out, so put the most useful first. */
    public static String encode(String session, List<UUID> allowed) {
        StringBuilder out = new StringBuilder(OPEN).append(session).append('~');
        allowed.stream().distinct().limit(CAPACITY).forEach(id -> out.append(tag(session, id)));
        return out.toString();
    }

    public static Optional<HostBeacon> parse(String partyId) {
        String[] parts = split(partyId, OPEN);
        if (parts == null || !TAGS.matcher(parts[1]).matches()) return Optional.empty();
        Set<String> tags = new HashSet<>();
        for (int i = 0; i < parts[1].length(); i += TAG_LENGTH) tags.add(parts[1].substring(i, i + TAG_LENGTH));
        return Optional.of(new HostBeacon(parts[0], tags));
    }

    /** Whether the host allows this Minecraft account. */
    public boolean allows(UUID player) {
        return player != null && tags.contains(tag(session, player));
    }

    /**
     * Whether the open world is this shared world. Its id is among the tags like a player's, so hosts don't need another
     * place for it, and only someone who knows the id can tell.
     */
    public boolean isWorld(UUID world) {
        return allows(world);
    }

    /** A friend pressed Join. */
    public record Ask(String guestKey, String hostMark) {
        public static String encode(String guestKey, String session) {
            return ASK + guestKey + '~' + hash(session, 8);
        }

        public static Optional<Ask> parse(String partyId) {
            String[] parts = split(partyId, ASK);
            return parts == null || parts[1].length() != 8 ? Optional.empty() : Optional.of(new Ask(parts[0], parts[1]));
        }

        /** Whether they're asking for the world opened with this session. */
        public boolean isFor(String session) {
            return hash(session, 8).equals(hostMark);
        }
    }

    /** The host's answer to the friends who asked. */
    public record Answer(String session, List<String> sealed) {
        static String encode(String session, List<String> sealed) {
            return ANSWER + session + '~' + String.join(".", sealed);
        }

        public static Optional<Answer> parse(String partyId) {
            String[] parts = split(partyId, ANSWER);
            if (parts == null || !SEALED.matcher(parts[1]).matches()) return Optional.empty();
            return Optional.of(new Answer(parts[0], List.of(parts[1].split("\\."))));
        }

        /** The address, if one of the answers is for us. */
        public Optional<JoinAddress> read(JoinKeys mine) {
            for (String s : sealed) {
                Optional<JoinAddress> address = mine.open(session, s).flatMap(HostBeacon::unpack);
                if (address.isPresent()) return address;
            }
            return Optional.empty();
        }
    }

    /** Drops e4mc's own ending, so more answers fit at once. */
    static String pack(JoinAddress address) {
        String text = address.serverAddress();
        return text.endsWith("." + E4MC) ? text.substring(0, text.length() - E4MC.length()) : text;
    }

    static Optional<JoinAddress> unpack(String text) {
        return JoinAddress.parse(text.endsWith(".") ? text + E4MC : text);
    }

    private static String[] split(String partyId, String prefix) {
        if (partyId == null || partyId.length() > MAX_LENGTH || !partyId.startsWith(prefix)) return null;
        String[] parts = partyId.substring(prefix.length()).split("~", -1);
        return parts.length == 2 && JoinKeys.isKey(parts[0]) ? parts : null;
    }

    private static String tag(String session, UUID player) {
        return hash(session + ":" + player, TAG_LENGTH);
    }

    private static String hash(String text, int length) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash).substring(0, length);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has SHA-256
        }
    }
}
