package dev.chainlink.core.world;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * What a list shows about a world without opening it. Travels in the zip, since Drive can't look into a world.
 *
 * @param played     how long the player has played it, in seconds, or 0 when not known
 * @param day        the day in the world, or 0 when not known
 * @param mode       one of {@link #MODES}, or empty
 * @param version    the Minecraft version it was last played with, or empty
 * @param lastPlayed in milliseconds, or 0 when not known
 * @param size       the size of its files, or 0 when not known
 */
public record WorldPreview(long played, long day, String mode, String version, long lastPlayed, long size) {
    public static final Set<String> MODES = Set.of("survival", "creative", "adventure", "spectator", "hardcore");
    public static final WorldPreview NONE = new WorldPreview(0, 0, "", "", 0, 0);

    public WorldPreview {
        played = Math.max(0, played);
        day = Math.max(0, day);
        lastPlayed = Math.max(0, lastPlayed);
        size = Math.max(0, size);
        if (!MODES.contains(mode)) mode = "";
        version = version.replaceAll("[^A-Za-z0-9 ._+-]", "");
        if (version.length() > 40) version = version.substring(0, 40);
    }

    public String encode() {
        return "played=" + played + "\nday=" + day + "\nmode=" + mode + "\nversion=" + version + "\nlast=" + lastPlayed
                + "\nsize=" + size + "\n";
    }

    /** Never fails: what is missing or damaged counts as not known. */
    public static WorldPreview decode(String text) {
        Map<String, String> v = new HashMap<>();
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) v.put(line.substring(0, eq), line.substring(eq + 1).strip());
        }
        return new WorldPreview(number(v, "played"), number(v, "day"), v.getOrDefault("mode", ""),
                v.getOrDefault("version", ""), number(v, "last"), number(v, "size"));
    }

    private static long number(Map<String, String> v, String key) {
        try {
            return Long.parseLong(v.getOrDefault(key, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
