package dev.chainlink.core.safety;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Pure rules for "is it safe to share my world right now". No Minecraft classes, so it is unit-tested. */
public final class SafetyCheck {
    private static final Pattern MC_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private SafetyCheck() {}

    public enum Warning {
        /** Anyone with the link could join. Blocks sharing. */
        WHITELIST_OFF(true),
        /** "Allow Cheats" on Open to LAN gives every guest operator commands. */
        COMMANDS_FOR_EVERYONE(false),
        /** Online mode off: names aren't verified, so anyone can pretend to be an allowed player. Blocks sharing. */
        ACCOUNT_CHECKS_OFF(true);

        private final boolean blocksSharing;

        Warning(boolean blocksSharing) {
            this.blocksSharing = blocksSharing;
        }

        /** True when Chain Link must not hand out the link while this is the case. */
        public boolean blocksSharing() {
            return blocksSharing;
        }
    }

    /** A snapshot of the host's server settings. */
    public record State(boolean whitelistOn, boolean commandsForEveryone, boolean accountChecksOn) {}

    public static List<Warning> evaluate(State s) {
        List<Warning> out = new ArrayList<>();
        if (!s.whitelistOn()) out.add(Warning.WHITELIST_OFF);
        if (s.commandsForEveryone()) out.add(Warning.COMMANDS_FOR_EVERYONE);
        if (!s.accountChecksOn()) out.add(Warning.ACCOUNT_CHECKS_OFF);
        return List.copyOf(out);
    }

    public static boolean sharingAllowed(List<Warning> warnings) {
        return warnings.stream().noneMatch(Warning::blocksSharing);
    }

    /** Normalises a typed Minecraft Java name, or returns null when it can't be a valid name. */
    public static String normaliseMinecraftName(String raw) {
        if (raw == null) return null;
        String s = raw.strip();
        return MC_NAME.matcher(s).matches() ? s : null;
    }

    /** Case-insensitive key for comparing names. */
    public static String nameKey(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
