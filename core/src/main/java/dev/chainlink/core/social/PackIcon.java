package dev.chainlink.core.social;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.chainlink.core.drive.PackName;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A web address for the modpack's icon. Discord can't take a picture from the player's computer, only a public address,
 * so this finds the one CurseForge or Modrinth already serves. Only the pack's public id or name is sent to Modrinth.
 */
public final class PackIcon {
    private static final String MODRINTH = "https://api.modrinth.com/v2/";
    /** Discord's limit for a picture's address. */
    private static final int MAX_URL = 300;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{2,64}");

    /** Reads a web address. */
    public interface Web {
        String get(URI uri) throws IOException;
    }

    private PackIcon() {}

    public static Optional<String> find(Path gameDir, PackName.Pack pack, Web web) {
        Path dir = gameDir.toAbsolutePath().normalize();

        // CurseForge writes the icon's address next to the game.
        JsonObject curse = object(dir.resolve("minecraftinstance.json"));
        Optional<String> url = url(string(curse, "installedModpack", "thumbnailUrl"));
        if (url.isPresent()) return url;

        // Prism Launcher and MultiMC say which pack an instance was installed from.
        Path up = dir.getParent();
        Path cfg = up == null ? null : up.resolve("instance.cfg");
        boolean prism = cfg != null && Files.isRegularFile(cfg);
        if (prism && setting(cfg, "ManagedPackType").equals("modrinth")) {
            String id = setting(cfg, "ManagedPackID");
            if (ID.matcher(id).matches()) {
                url = url(string(parse(web, MODRINTH + "project/" + id), "icon_url"));
                if (url.isPresent()) return url;
            }
        }

        // Otherwise look for a pack of exactly this name. An instance the player made and named isn't sent anywhere.
        if (prism && !setting(cfg, "ManagedPack").equals("true")) return Optional.empty();
        String wanted = letters(prism && !setting(cfg, "ManagedPackName").isEmpty()
                ? setting(cfg, "ManagedPackName") : pack.name());
        if (wanted.isEmpty()) return Optional.empty();
        String query = prism && !setting(cfg, "ManagedPackName").isEmpty() ? setting(cfg, "ManagedPackName") : pack.name();
        JsonObject found = parse(web, MODRINTH + "search?limit=10&facets="
                + encode("[[\"project_type:modpack\"]]") + "&query=" + encode(query));
        if (found != null && found.get("hits") != null && found.get("hits").isJsonArray()) {
            for (JsonElement hit : found.getAsJsonArray("hits")) {
                if (hit.isJsonObject() && letters(string(hit.getAsJsonObject(), "title")).equals(wanted)) {
                    return url(string(hit.getAsJsonObject(), "icon_url"));
                }
            }
        }
        return Optional.empty();
    }

    /** The real thing, with a user agent that names the mod, as Modrinth asks. */
    public static Web web() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        return uri -> {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                    .header("User-Agent", "ClairoFan34/ChainLink").build();
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
                return response.body();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        };
    }

    private static Optional<String> url(String s) {
        return s.startsWith("https://") && s.length() <= MAX_URL && s.chars().noneMatch(c -> c <= ' ')
                ? Optional.of(s) : Optional.empty();
    }

    private static JsonObject parse(Web web, String address) {
        try {
            return JsonParser.parseString(web.get(URI.create(address))).getAsJsonObject();
        } catch (IOException | RuntimeException none) {
            return null;
        }
    }

    private static JsonObject object(Path file) {
        try {
            if (!Files.isRegularFile(file)) return null;
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | RuntimeException none) {
            return null;
        }
    }

    private static String string(JsonObject object, String... path) {
        try {
            JsonElement e = object;
            for (String key : path) e = e.getAsJsonObject().get(key);
            return e.getAsString().strip();
        } catch (RuntimeException none) {
            return "";
        }
    }

    private static String setting(Path file, String key) {
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.startsWith(key + "=")) return line.substring(key.length() + 1).strip();
            }
        } catch (IOException | RuntimeException none) {
            // not there then
        }
        return "";
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String letters(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
