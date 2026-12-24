package dev.chainlink.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.ResourceLocation;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Minecraft skins for avatars. Looks a player up by Minecraft name (or id) once, in the background, and keeps the
 * skin in memory for the session. Until a skin is ready, or when there is none (no such account, offline, the
 * lookup fails), {@link #skin} answers empty and the caller draws a question mark instead. Nothing is written to disk
 * beyond the game's own skin cache, and only Java's own HTTP client is used, so it works the same on every OS.
 */
public final class PlayerHeads {
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final long RETRY_MS = 5 * 60_000; // try a failed lookup again after this long
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    private static final class Entry {
        volatile ResourceLocation skin;
        volatile boolean failed;
        volatile long failedAt;
    }

    private static final Map<String, Entry> BY_KEY = new ConcurrentHashMap<>();

    private PlayerHeads() {}

    /** The skin for this Minecraft name, once loaded. Starts the lookup on first ask. Client thread. */
    public static Optional<ResourceLocation> skin(String minecraftName) {
        if (minecraftName == null || !VALID_NAME.matcher(minecraftName).matches()) return Optional.empty();
        return get("n:" + minecraftName.toLowerCase(Locale.ROOT), () -> lookupId(minecraftName));
    }

    /** The skin for this Minecraft account id, once loaded. Starts the lookup on first ask. Client thread. */
    public static Optional<ResourceLocation> skin(UUID id) {
        if (id == null) return Optional.empty();
        return get("u:" + id, () -> Optional.of(id));
    }

    private static Optional<ResourceLocation> get(String key, java.util.function.Supplier<Optional<UUID>> id) {
        Entry e = BY_KEY.get(key);
        if (e != null) {
            if (e.skin != null) return Optional.of(e.skin);
            if (!e.failed || System.currentTimeMillis() - e.failedAt < RETRY_MS) return Optional.empty();
        }
        Entry fresh = new Entry();
        BY_KEY.put(key, fresh);
        load(fresh, id);
        return Optional.empty();
    }

    private static void load(Entry e, java.util.function.Supplier<Optional<UUID>> id) {
        Minecraft mc = Minecraft.getInstance();
        CompletableFuture.supplyAsync(() -> {
                    Optional<UUID> uuid = id.get();
                    if (uuid.isEmpty()) return Optional.<GameProfile>empty();
                    GameProfile found = mc.getMinecraftSessionService().fillProfileProperties(new GameProfile(uuid.get(), null), true);
                    return found.getProperties().isEmpty() ? Optional.<GameProfile>empty() : Optional.of(found);
                }, Util.backgroundExecutor())
                .thenCompose(profile -> profile.isEmpty()
                        ? CompletableFuture.<ResourceLocation>completedFuture(null) : texture(mc, profile.get()))
                .whenComplete((skin, err) -> {
                    if (skin != null && err == null) {
                        e.skin = skin;
                    } else {
                        e.failedAt = System.currentTimeMillis();
                        e.failed = true;
                    }
                });
    }

    /** The skin's texture once it has downloaded, or the default one for a player who never chose a skin. */
    private static CompletableFuture<ResourceLocation> texture(Minecraft mc, GameProfile profile) {
        if (!mc.getMinecraftSessionService().getTextures(profile, false).containsKey(MinecraftProfileTexture.Type.SKIN)) {
            return CompletableFuture.completedFuture(DefaultPlayerSkin.getDefaultSkin(profile.getId()));
        }
        CompletableFuture<ResourceLocation> done = new CompletableFuture<>();
        mc.getSkinManager().registerSkins(profile, (type, texture, info) -> {
            if (type == MinecraftProfileTexture.Type.SKIN) done.complete(texture);
        }, false);
        return done.orTimeout(1, TimeUnit.MINUTES); // Minecraft doesn't say when a download fails
    }

    /** Mojang's name-to-id lookup. Empty when there is no such account or the lookup fails. Background thread. */
    private static Optional<UUID> lookupId(String name) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.mojang.com/users/profiles/minecraft/"
                            + URLEncoder.encode(name, StandardCharsets.UTF_8)))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) return Optional.empty();
            JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
            String raw = o.get("id").getAsString();
            if (raw.length() != 32) return Optional.empty();
            return Optional.of(UUID.fromString(raw.substring(0, 8) + "-" + raw.substring(8, 12) + "-"
                    + raw.substring(12, 16) + "-" + raw.substring(16, 20) + "-" + raw.substring(20)));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }
}
