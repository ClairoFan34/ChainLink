package dev.chainlink.core.world;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

/**
 * Which files of a world may travel between friends' computers, and under what names.
 *
 * <p>Names come from another computer, so they are untrusted: only plain paths inside the world folder that both
 * Windows and macOS can store are accepted. Paths always use {@code /}, whatever the system.
 */
public final class WorldPaths {
    private static final int MAX_PATH = 200;
    private static final Set<String> SYSTEM_FILES = Set.of(".ds_store", "thumbs.db", "desktop.ini");

    private WorldPaths() {}

    /** True for a relative path that stays inside the world folder and is valid on Windows and macOS. */
    public static boolean isSafe(String path) {
        if (path == null || path.isEmpty() || path.length() > MAX_PATH) return false;
        for (String name : path.split("/", -1)) {
            if (name.isEmpty() || name.endsWith(".") || name.endsWith(" ")) return false; // also covers . and ..
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                if (c < 0x20 || c == 0x7f || "<>:\"|?*\\".indexOf(c) >= 0) return false;
            }
            if (isWindowsDevice(name)) return false;
        }
        return true;
    }

    /** Windows treats these names as devices, with any extension. */
    private static boolean isWindowsDevice(String name) {
        int dot = name.indexOf('.');
        String base = (dot < 0 ? name : name.substring(0, dot)).strip().toUpperCase(Locale.ROOT);
        return switch (base) {
            case "CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$" -> true;
            default -> base.matches("(COM|LPT)[0-9\u00b9\u00b2\u00b3]");
        };
    }

    /**
     * The same key for names that Windows or macOS would treat as one file: capital letters and the two ways of
     * writing an accent don't count.
     */
    public static String key(String path) {
        return Normalizer.normalize(path, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    /** Files that are never part of a backup: Minecraft's lock on the open world, and system clutter. */
    public static boolean isJunk(String path) {
        String key = key(path);
        String name = key.substring(key.lastIndexOf('/') + 1);
        return key.equals("session.lock") || SYSTEM_FILES.contains(name) || name.startsWith("._");
    }

    /**
     * Whether a file is part of the copy friends get. Chain Link's own folder in the world stays on this computer:
     * it holds friends' Discord ids.
     */
    public static boolean isShared(String path) {
        String key = key(path);
        return !isJunk(path) && !key.equals("chainlink") && !key.startsWith("chainlink/");
    }
}
