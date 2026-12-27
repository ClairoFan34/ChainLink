package dev.chainlink.core.drive;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

        /** Also for what was noted before, so the name is never shown twice. */
        public Pack {
            version = number(name, version);
            name = once(name, version);
        }

        public String encode() {
            return name + "\n" + version + "\n";
        }

        public static Pack decode(String text) {
            String[] l = text.split("\n", -1);
            return new Pack(clean(l[0]), l.length > 1 ? clean(l[1]) : "");
        }
    }

    private static final Pattern NUMBER = Pattern.compile("\\d+(\\.\\d+)+(-[A-Za-z0-9.]+)?");
    /** Longer than this is more than a version number. */
    private static final int LONG = 20;

    /** Some launchers give the version as a title, such as "Name 1.2.3". Only the number is wanted then. */
    private static String number(String name, String version) {
        boolean named = !letters(name).isEmpty() && letters(version).contains(letters(name));
        if (!named && version.length() <= LONG) return version;
        String rest = name.isEmpty() ? version
                : Pattern.compile(Pattern.quote(name), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(version).replaceAll(" ");
        Matcher m = NUMBER.matcher(rest);
        if (m.find()) return m.group();
        if (!named) return version;
        rest = rest.replaceAll("^[\\s\\-_:]+|[\\s\\-_:]+$", "");
        return letters(rest).contains(letters(name)) ? "" : rest;
    }

    private static final Pattern TWICE = Pattern.compile("(.+?)[\\s\\-_:]+\\1", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * A launcher can leave a pack called "Name Name 1.2.3". The version has its own place, and the name is wanted once,
     * so that the same pack is called the same on every computer.
     */
    private static String once(String name, String version) {
        String out = name;
        if (!version.isEmpty() && out.endsWith(version)) {
            String cut = out.substring(0, out.length() - version.length());
            String bare = cut.replaceFirst("[\\s\\-_:]+[vV]?$", "");
            if (!bare.equals(cut) && !bare.isEmpty()) out = bare;
        }
        Matcher m = TWICE.matcher(out);
        // One word said twice can be what a pack is really called.
        return m.matches() && m.group(1).contains(" ") ? m.group(1) : out;
    }

    private static String letters(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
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

    /** Without control characters, and short enough to be noted on a file in Drive. */
    public static String clean(String s) {
        if (s == null) return "";
        String t = s.replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip();
        // A note in Drive holds 124 bytes, its name included.
        while (t.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) t = t.substring(0, t.offsetByCodePoints(t.length(), -1)).strip();
        return t;
    }
}
