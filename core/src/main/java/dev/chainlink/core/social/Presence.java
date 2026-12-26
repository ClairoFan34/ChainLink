package dev.chainlink.core.social;

import dev.chainlink.core.safety.SafetyCheck;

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
 * <p>None of these lines hold the join address. While hosting, the status's party id, which
 * Discord doesn't display, lets friends' games ask for it; see {@link HostBeacon}.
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
    private static final Pattern DETAILS = Pattern.compile("^Playing as ([A-Za-z0-9_]{3,16})(?: · .*)?$");

    private Presence() {}

    /** The details line for this player, or "Playing" when their name isn't a valid Minecraft name. */
    public static String details(String minecraftName) {
        String name = SafetyCheck.normaliseMinecraftName(minecraftName);
        return name == null ? "Playing" : DETAILS_PREFIX + name;
    }

    /** The details line with the dimension the player is in, when they're in a world. */
    public static String details(String minecraftName, String dimension) {
        String line = details(minecraftName);
        return dimension == null || dimension.isEmpty() ? line : line + " · " + dimension;
    }

    /**
     * Who else is in the world, for the end of the details line, or "" when the player is alone. Only people the host
     * let in are called friends: on a public server they're just other players.
     */
    public static String company(int others, boolean friends) {
        if (others < 1) return "";
        String who = friends ? "friend" : "other player";
        return "with " + others + " " + who + (others == 1 ? "" : "s");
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
}
