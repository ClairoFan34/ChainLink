package dev.chainlink.host;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import dev.chainlink.core.safety.WorldAllowList;
import dev.chainlink.core.safety.WorldAllowList.Player;
import dev.chainlink.mixin.StoredUserEntryAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.UserWhiteList;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Remembers who was allowed to join each world. Minecraft's {@code whitelist.json} is shared by every world on the
 * computer, so when a world loads Chain Link puts that world's own list back into it, and saves the list again
 * whenever it changes and when the world closes.
 *
 * <p>The list is kept in the world's own folder ({@code <world>/chainlink/allowed.json}), so it moves with the world
 * and works the same on macOS and Windows. Nothing here may throw into the game.
 */
public final class WorldAllowLists {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/worlds");
    private static final int VERSION = 1;

    /** The world whose list is in the whitelist now. Changes are saved only for it. */
    private static MinecraftServer active;

    private WorldAllowLists() {}

    /** When a world has finished loading (server thread): put its saved list into the shared whitelist. */
    public static synchronized void onWorldLoaded(MinecraftServer server) {
        if (!(server instanceof IntegratedServer) || active == server) return;
        try {
            UserWhiteList wl = server.getPlayerList().getWhiteList();
            UUID host = hostId();
            Optional<List<Player>> saved = read(server);
            if (saved.isEmpty()) {
                if (firstWorldEver()) {
                    // Updating from a version without per-world lists: this world keeps everyone allowed before.
                    LOG.info("No saved list for this world yet: keeping the current whitelist for it");
                    saved = Optional.of(WorldAllowList.snapshot(players(wl), List.of(), host));
                } else {
                    saved = Optional.of(List.of()); // a new world starts with nobody but the host
                }
            }
            WorldAllowList.Plan plan = WorldAllowList.restore(players(wl), saved.get(), host);
            for (UserWhiteListEntry e : new ArrayList<>(wl.getEntries())) {
                if (((StoredUserEntryAccessor) e).chainlink$getUser() instanceof GameProfile p
                        && p.getId() != null && plan.remove().contains(p.getId())) {
                    wl.remove(e);
                }
            }
            for (Player p : plan.add()) wl.add(new UserWhiteListEntry(new GameProfile(p.id(), p.name())));
            active = server;
            write(server, saved.get());
            LOG.info("Restored this world's whitelist ({} allowed)", saved.get().size());
        } catch (Throwable t) {
            LOG.error("Could not restore this world's whitelist", t);
        }
    }

    /** After the whitelist changed (any thread that may read it): save it as the current world's list. */
    public static synchronized void save(MinecraftServer server) {
        if (server == null || server != active) return;
        try {
            List<Player> previous = read(server).orElse(List.of());
            write(server, WorldAllowList.snapshot(players(server.getPlayerList().getWhiteList()), previous, hostId()));
        } catch (Throwable t) {
            LOG.warn("Could not save this world's whitelist: {}", t.toString());
        }
    }

    /** When the world closes: one last save (catches /whitelist changes), then forget it. */
    public static synchronized void onWorldStopping(MinecraftServer server) {
        save(server);
        if (active == server) active = null;
    }

    /** A friend was invited with this Minecraft name: remember which Discord friend it was. */
    public static synchronized void rememberFriend(MinecraftServer server, String minecraftName, long discordId) {
        if (server == null || server != active) return;
        try {
            // From the whitelist as it is now, in case they were added with /whitelist since the last save.
            List<Player> now = WorldAllowList.snapshot(players(server.getPlayerList().getWhiteList()),
                    read(server).orElse(List.of()), hostId());
            write(server, WorldAllowList.remember(now, minecraftName, discordId));
        } catch (Throwable t) {
            LOG.warn("Could not remember a friend for this world: {}", t.toString());
        }
    }

    /** This world's saved list, for picking friends again. Empty when there is none or it can't be read. */
    public static synchronized List<Player> saved(MinecraftServer server) {
        if (server == null) return List.of();
        try {
            return read(server).orElse(List.of());
        } catch (Throwable t) {
            LOG.warn("Could not read this world's whitelist: {}", t.toString());
            return List.of();
        }
    }

    /**
     * Before a shared world is opened that someone else hosted last: lets in everyone who could join there. Friends'
     * Discord ids don't travel, so the ones this computer already has for the world are kept.
     */
    public static synchronized void prepare(Path world, List<Player> players) throws IOException {
        Path f = file(world);
        java.util.Map<UUID, Long> discord = new java.util.HashMap<>();
        read(f).orElse(List.of()).forEach(p -> discord.put(p.id(), p.discordId()));
        write(f, players.stream().map(p -> new Player(p.id(), p.name(), discord.getOrDefault(p.id(), 0L))).toList());
    }

    // ---- file ----

    private static Path file(MinecraftServer server) {
        return file(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize());
    }

    private static Path file(Path world) {
        return world.resolve("chainlink").resolve("allowed.json");
    }

    private static Optional<List<Player>> read(MinecraftServer server) throws IOException {
        return read(file(server));
    }

    private static Optional<List<Player>> read(Path f) throws IOException {
        if (!Files.isRegularFile(f)) return Optional.empty();
        JsonElement root;
        try {
            root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8));
        } catch (RuntimeException bad) {
            LOG.warn("Ignoring a damaged {}: {}", f, bad.toString());
            return Optional.empty();
        }
        List<Player> out = new ArrayList<>();
        if (root.isJsonObject() && root.getAsJsonObject().get("players") instanceof JsonArray arr) {
            for (JsonElement el : arr) {
                try {
                    JsonObject o = el.getAsJsonObject();
                    UUID id = UUID.fromString(o.get("id").getAsString());
                    String name = o.has("name") ? o.get("name").getAsString() : "";
                    long discord = o.has("discord") ? Long.parseUnsignedLong(o.get("discord").getAsString()) : 0L;
                    out.add(new Player(id, name, discord));
                } catch (RuntimeException skip) {
                    LOG.debug("Skipping a bad entry in {}", f);
                }
            }
        }
        return Optional.of(List.copyOf(out));
    }

    private static void write(MinecraftServer server, List<Player> players) throws IOException {
        write(file(server), players);
    }

    private static void write(Path f, List<Player> players) throws IOException {
        JsonArray arr = new JsonArray();
        for (Player p : players) {
            JsonObject o = new JsonObject();
            o.addProperty("id", p.id().toString());
            o.addProperty("name", p.name());
            if (p.discordId() != 0) o.addProperty("discord", Long.toUnsignedString(p.discordId()));
            arr.add(o);
        }
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.add("players", arr);

        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling("allowed.json.tmp");
        Files.writeString(tmp, root.toString(), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** True the first time Chain Link sees any world on this computer (Minecraft folder); marks it seen. */
    private static boolean firstWorldEver() {
        try {
            Path marker = Minecraft.getInstance().gameDirectory.toPath().resolve("chainlink").resolve("world-lists");
            if (Files.exists(marker)) return false;
            Files.createDirectories(marker.getParent());
            Files.writeString(marker, "Chain Link keeps each world's whitelist in <world>/chainlink/allowed.json\n",
                    StandardCharsets.UTF_8);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static UUID hostId() {
        GameProfile host = Minecraft.getInstance().getGameProfile();
        return host == null ? null : host.getId();
    }

    private static List<Player> players(UserWhiteList wl) {
        List<Player> out = new ArrayList<>();
        for (UserWhiteListEntry e : wl.getEntries()) {
            if (((StoredUserEntryAccessor) e).chainlink$getUser() instanceof GameProfile p && p.getId() != null) {
                out.add(new Player(p.getId(), p.getName() == null ? "" : p.getName()));
            }
        }
        return out;
    }
}
