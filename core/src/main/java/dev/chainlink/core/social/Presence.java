package dev.chainlink.core.social;

import dev.chainlink.core.safety.SafetyCheck;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What Chain Link shows in Discord rich presence, and how a friend's Chain Link reads it back.
 *
 * <p>Discord doesn't reveal Minecraft names, so each player's own Chain Link publishes theirs in the presence
 * "details" line ("Playing as Notch"). Discord only exposes this presence to the player's friends, and only to
 * Chain Link (the SDK shows activities of the current application only). Minecraft names are public anyway.
 *
 * <p>The join address is NOT in the visible presence. It goes in the join secret, which Discord only gives to
 * people the host invites.
 */
public final class Presence {
    public enum Where {
        MENUS("In the menus"),
        IN_WORLD("In a world"),
        HOSTING("Hosting a world");

        public final String text;

        Where(String text) {
            this.text = text;
        }
    }

    private static final String DETAILS_PREFIX = "Playing as ";
    private static final Pattern DETAILS = Pattern.compile("^Playing as ([A-Za-z0-9_]{3,16})$");
    private static final Pattern PARTY_ID = Pattern.compile("^cl1-[0-9a-f]{24}$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private Presence() {}

    /** The details line for this player, or "Playing" when their name isn't a valid Minecraft name. */
    public static String details(String minecraftName) {
        String name = SafetyCheck.normaliseMinecraftName(minecraftName);
        return name == null ? "Playing" : DETAILS_PREFIX + name;
    }

    /** Reads a friend's Minecraft name from their details line. Empty when absent or malformed. */
    public static Optional<String> minecraftName(String details) {
        if (details == null) return Optional.empty();
        Matcher m = DETAILS.matcher(details);
        return m.matches() ? Optional.of(m.group(1)) : Optional.empty();
    }

    public static Where where(String state) {
        if (state == null) return Where.MENUS;
        for (Where w : Where.values()) if (w.text.equals(state)) return w;
        return Where.MENUS;
    }

    /** A fresh party id for one hosting session. Random, so it can't be guessed or linked across sessions. */
    public static String newPartyId() {
        byte[] b = new byte[12];
        RANDOM.nextBytes(b);
        return "cl1-" + HexFormat.of().formatHex(b);
    }

    public static boolean isChainLinkPartyId(String id) {
        return id != null && PARTY_ID.matcher(id).matches();
    }
}
