package dev.chainlink.core.mods;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Carries a {@link ModSet} in the answer a Minecraft world gives to the server list, as one extra JSON field. Games
 * without Chain Link ignore the field.
 */
public final class StatusMods {
    /** The longest server list answer Minecraft can read. */
    public static final int MAX_STATUS = 32767;
    private static final String FIELD = "chainlinkMods";
    // Text inside another field, like the world's name, has its quotes escaped, so it can't match.
    private static final Pattern VALUE = Pattern.compile("\"" + FIELD + "\"\\s*:\\s*\"([0-9]+:[A-Za-z0-9+/=]*)\"");

    private StatusMods() {}

    /** Adds the field, or returns the status as it was when it doesn't fit. */
    public static String add(String statusJson, String encodedMods) {
        if (statusJson == null || encodedMods == null) return statusJson;
        if (statusJson.length() < 3 || !statusJson.endsWith("}")) return statusJson;
        String out = statusJson.substring(0, statusJson.length() - 1) + ",\"" + FIELD + "\":\"" + encodedMods + "\"}";
        return out.length() > MAX_STATUS ? statusJson : out;
    }

    public static Optional<ModSet> read(String statusJson) {
        if (statusJson == null) return Optional.empty();
        Matcher m = VALUE.matcher(statusJson);
        return m.find() ? ModSet.decode(m.group(1)) : Optional.empty();
    }
}
