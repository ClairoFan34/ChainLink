package dev.chainlink.core.drive;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * The modpack this game runs, which names the world's folder in Drive. Minecraft doesn't know it, so it
 * comes from what the launcher leaves behind: Prism Launcher and MultiMC, CurseForge, ATLauncher and the Modrinth app.
 * With the official launcher there is none.
 */
public final class PackName {
    private static final int MAX_BYTES = 100;

    private PackName() {}

    /** A modpack. Either part is empty when the launcher doesn't say. */
    public record Pack(String name, String version) {
        public static final Pack UNKNOWN = new Pack("", "");

        public String encode() {
            return name + "\n" + version + "\n";
        }

        public static Pack decode(String text) {
            String[] l = text.split("\n", -1);
            return new Pack(clean(l[0]), l.length > 1 ? clean(l[1]) : "");
        }
    }

    /** The folder for worlds from this game, such as {@code All the Mods 10 (1.21.1)} or {@code NeoForge 1.21.1}. */
    public static String folder(Path gameDir, Map<String, String> env, String loader, String version) {
        String pack = find(gameDir, env).name();
        if (pack.isEmpty()) return loader + " " + version;
        return pack.contains(version) ? pack : pack + " (" + version + ")";
    }

    public static Pack find(Path gameDir, Map<String, String> env) {
        Path dir = gameDir.toAbsolutePath().normalize();
        Path up = dir.getParent();
        Path curse = dir.resolve("minecraftinstance.json"), at = dir.resolve("instance.json");
        Path prism = up == null ? null : up.resolve("instance.cfg");
        String name = clean(env.get("INST_NAME")); // Prism Launcher and MultiMC
        if (name.isEmpty()) name = json(curse, "name");
        if (name.isEmpty()) name = json(at, "launcher", "name");
        if (name.isEmpty() && prism != null) name = setting(prism, "name");
        if (name.isEmpty() && modrinth(up)) name = clean(String.valueOf(dir.getFileName()));

        // Only what the launcher records as the pack's version. The Modrinth app keeps it where it can't be read.
        String version = json(curse, "manifest", "version");
        if (version.isEmpty()) version = json(curse, "installedModpack", "installedFile", "displayName");
        if (version.isEmpty()) version = json(at, "launcher", "version");
        if (version.isEmpty() && prism != null) version = setting(prism, "ManagedPackVersionName");
        // Some packs give their version as "Name 1.2.3". The name is shown already.
        if (!name.isEmpty() && version.regionMatches(true, 0, name, 0, name.length())) {
            version = version.substring(name.length()).replaceFirst("^[\\s\\-_:]+", "");
        }
        return new Pack(name, version);
    }

    /** The Modrinth app keeps each pack in {@code ModrinthApp/profiles/<name>}. */
    private static boolean modrinth(Path profiles) {
        if (profiles == null || profiles.getParent() == null || profiles.getParent().getFileName() == null) return false;
        String app = profiles.getParent().getFileName().toString().toLowerCase(Locale.ROOT);
        return String.valueOf(profiles.getFileName()).equals("profiles") && (app.contains("modrinth") || app.contains("theseus"));
    }

    private static String json(Path file, String... path) {
        try {
            if (!Files.isRegularFile(file)) return "";
            JsonElement e = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            for (String key : path) e = e.getAsJsonObject().get(key);
            return clean(e.getAsString());
        } catch (IOException | RuntimeException none) {
            return "";
        }
    }

    private static String setting(Path file, String key) {
        try {
            if (!Files.isRegularFile(file)) return "";
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.startsWith(key + "=")) return clean(line.substring(key.length() + 1));
            }
        } catch (IOException | RuntimeException none) {
            // no name then
        }
        return "";
    }

    private static String clean(String s) {
        if (s == null) return "";
        String t = s.replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip();
        // A note in Drive holds 124 bytes, its name included.
        while (t.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) t = t.substring(0, t.offsetByCodePoints(t.length(), -1)).strip();
        return t;
    }
}
