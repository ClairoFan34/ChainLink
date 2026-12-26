package dev.chainlink.core.social;

import dev.chainlink.core.drive.PackName;

import java.util.Locale;

/** The words Discord shows for this game: the modpack in place of Chain Link's name, and the dimension. */
public final class GameTitle {
    /** Discord's limits for a status's name and picture text. */
    private static final int MIN = 2, MAX = 128;

    private GameTitle() {}

    /** The modpack's name, or Minecraft and its version when the launcher doesn't say. */
    public static String name(PackName.Pack pack, String minecraftVersion) {
        return pack.name().length() < MIN ? "Minecraft " + minecraftVersion : cut(pack.name());
    }

    /** What pointing at the picture says: the name, with the pack's version when known. */
    public static String about(PackName.Pack pack, String minecraftVersion) {
        String name = name(pack, minecraftVersion);
        return pack.name().length() < MIN || pack.version().isEmpty() ? name : cut(name + " " + pack.version());
    }

    /**
     * A dimension's name. {@code translated} is what the game's language files call it, or null: Minecraft has no names
     * for dimensions, and only some mods add them, so otherwise it is made from the id.
     */
    public static String dimension(String namespace, String path, String translated) {
        if (translated != null && !translated.isBlank()) return cut(translated.strip());
        if (namespace.equals("minecraft")) {
            switch (path) {
                case "overworld": return "Overworld";
                case "the_nether": return "The Nether";
                case "the_end": return "The End";
                default:
            }
        }
        StringBuilder out = new StringBuilder();
        for (String word : path.substring(path.lastIndexOf('/') + 1).split("[_\\-.]+")) {
            if (word.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            boolean small = out.length() > 0 && (word.equals("of") || word.equals("the"));
            out.append(small ? word : word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1));
        }
        return out.length() == 0 ? "" : cut(out.toString());
    }

    private static String cut(String s) {
        return s.length() <= MAX ? s : s.substring(0, s.offsetByCodePoints(0, s.codePointCount(0, MAX - 1))) + "…";
    }
}
