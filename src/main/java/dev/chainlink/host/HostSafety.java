package dev.chainlink.host;

import com.mojang.authlib.GameProfile;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.mixin.StoredUserEntryAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.players.UserWhiteList;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.world.level.GameType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Who may join the host's world, and whether the world is safe to share.
 *
 * <p>Reads are cheap snapshots; every change runs on the server thread. Nothing here may throw into the game.
 * The whitelist itself is Minecraft's own ({@code whitelist.json} in the instance folder) and works with /whitelist.
 * Minecraft shares that file between all worlds, so {@link WorldAllowLists} swaps in each world's own list.
 */
public final class HostSafety {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/safety");

    private HostSafety() {}

    public static Optional<IntegratedServer> server() {
        IntegratedServer s = Minecraft.getInstance().getSingleplayerServer();
        return Optional.ofNullable(s);
    }

    /** From IntegratedServerMixin, at the start of Open to LAN. */
    public static void beforePublish(IntegratedServer server) {
        WorldAllowLists.onWorldLoaded(server); // normally done when the world loaded; this makes sure
        try {
            PlayerList list = server.getPlayerList();
            list.setUsingWhiteList(true);
            server.setEnforceWhitelist(true);
            // The host is always allowed (e4mc also lets the owner in), but listing them keeps /whitelist tidy.
            GameProfile host = Minecraft.getInstance().getGameProfile();
            if (host != null && host.getId() != null && !list.getWhiteList().isWhiteListed(host)) {
                list.getWhiteList().add(new UserWhiteListEntry(host));
            }
            LOG.info("Whitelist turned on before opening the world to LAN");
        } catch (Throwable t) {
            // If this fails the safety check below reports WHITELIST_OFF and blocks sharing.
            LOG.error("Could not turn the whitelist on before Open to LAN", t);
        }
    }

    /** Opens the world, which makes e4mc start its tunnel. Returns false if it couldn't. Client thread. */
    public static boolean publish(IntegratedServer server, GameType mode, boolean commands, int port) {
        if (!server.publishServer(mode, commands, port)) return false;
        Minecraft.getInstance().gui.getChat().addMessage(Component.translatable("commands.publish.started", port));
        return true;
    }

    public static SafetyCheck.State state(IntegratedServer server) {
        PlayerList list = server.getPlayerList();
        return new SafetyCheck.State(list.isUsingWhitelist(), list.isAllowCommandsForAllPlayers(), server.usesAuthentication());
    }

    /** Warnings for the current world, or none when not hosting. */
    public static List<SafetyCheck.Warning> warnings() {
        try {
            return server().filter(IntegratedServer::isPublished).map(s -> SafetyCheck.evaluate(state(s))).orElse(List.of());
        } catch (Throwable t) {
            LOG.debug("Safety check failed", t);
            return List.of(SafetyCheck.Warning.WHITELIST_OFF); // fail closed: don't share if we can't tell
        }
    }

    public static boolean sharingAllowed() {
        return SafetyCheck.sharingAllowed(warnings());
    }

    // ---- fixes ----

    public static void turnWhitelistOn() {
        server().ifPresent(s -> s.execute(() -> {
            s.getPlayerList().setUsingWhiteList(true);
            s.setEnforceWhitelist(true);
            s.kickUnlistedPlayers(s.createCommandSourceStack());
        }));
    }

    /** Takes operator commands away from guests. The host keeps commands only if the world itself allows them. */
    public static void restrictCommandsToHost() {
        server().ifPresent(s -> s.execute(() -> {
            PlayerList list = s.getPlayerList();
            list.setAllowCommandsForAllPlayers(false);
            for (ServerPlayer p : list.getPlayers()) list.sendPlayerPermissionLevel(p);
        }));
    }

    // ---- allow list ----

    public record Allowed(String name, java.util.UUID id) {}

    /** Snapshot of the whitelist, sorted by name. Call from the client thread; reads are safe enough for display. */
    public static List<Allowed> allowed() {
        List<Allowed> out = new ArrayList<>();
        server().ifPresent(s -> {
            for (UserWhiteListEntry e : s.getPlayerList().getWhiteList().getEntries()) {
                if (((StoredUserEntryAccessor) e).chainlink$getUser() instanceof GameProfile p && p.getId() != null) {
                    out.add(new Allowed(p.getName() == null ? p.getId().toString() : p.getName(), p.getId()));
                }
            }
        });
        out.sort(Comparator.comparing(a -> SafetyCheck.nameKey(a.name())));
        return out;
    }

    public enum AddResult { ADDED, ALREADY_ALLOWED, INVALID_NAME, NOT_FOUND, NOT_HOSTING, FAILED }

    /** Looks the name up with Mojang (off the game threads) and adds it. Completes on an arbitrary thread. */
    public static CompletableFuture<AddResult> allow(String rawName) {
        String name = SafetyCheck.normaliseMinecraftName(rawName);
        if (name == null) return CompletableFuture.completedFuture(AddResult.INVALID_NAME);
        Optional<IntegratedServer> server = server();
        if (server.isEmpty()) return CompletableFuture.completedFuture(AddResult.NOT_HOSTING);
        IntegratedServer s = server.get();
        GameProfileCache cache = s.getProfileCache();
        if (cache == null) return CompletableFuture.completedFuture(AddResult.FAILED);
        return cache.getAsync(name).thenCompose(found -> {
            if (found.isEmpty()) return CompletableFuture.completedFuture(AddResult.NOT_FOUND);
            GameProfile profile = found.get();
            return CompletableFuture.supplyAsync(() -> {
                UserWhiteList wl = s.getPlayerList().getWhiteList();
                if (wl.isWhiteListed(profile)) return AddResult.ALREADY_ALLOWED;
                wl.add(new UserWhiteListEntry(profile));
                WorldAllowLists.save(s);
                return AddResult.ADDED;
            }, s);
        }).exceptionally(t -> {
            LOG.warn("Could not add a player to the whitelist: {}", t.toString());
            return AddResult.FAILED;
        });
    }

    /** Removes a player and disconnects them if they're in the world. Never removes the host. */
    public static void remove(java.util.UUID id) {
        server().ifPresent(s -> s.execute(() -> {
            GameProfile host = Minecraft.getInstance().getGameProfile();
            if (host != null && id.equals(host.getId())) return;
            UserWhiteList wl = s.getPlayerList().getWhiteList();
            for (UserWhiteListEntry e : new ArrayList<>(wl.getEntries())) {
                if (((StoredUserEntryAccessor) e).chainlink$getUser() instanceof GameProfile p && id.equals(p.getId())) {
                    wl.remove(e);
                }
            }
            WorldAllowLists.save(s);
            ServerPlayer online = s.getPlayerList().getPlayer(id);
            if (online != null) {
                online.connection.disconnect(Component.translatable("multiplayer.disconnect.not_whitelisted"));
            }
        }));
    }

    /** Players in the world now, by id. Includes the host. */
    public static java.util.Set<java.util.UUID> online() {
        java.util.Set<java.util.UUID> ids = new java.util.HashSet<>();
        try {
            server().ifPresent(s -> {
                for (ServerPlayer p : s.getPlayerList().getPlayers()) ids.add(p.getUUID());
            });
        } catch (Throwable t) {
            LOG.debug("Could not list players", t);
        }
        return ids;
    }

    /** Disconnects everyone but the host, e.g. when the host closes the world to friends. Keeps the whitelist. */
    public static void disconnectGuests() {
        server().ifPresent(s -> s.execute(() -> {
            GameProfile host = Minecraft.getInstance().getGameProfile();
            for (ServerPlayer p : new ArrayList<>(s.getPlayerList().getPlayers())) {
                if (host != null && p.getUUID().equals(host.getId())) continue;
                p.connection.disconnect(Component.translatableWithFallback(
                        "chainlink.host.closed_disconnect", "The host closed this world to friends."));
            }
        }));
    }
}
