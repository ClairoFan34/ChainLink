package dev.chainlink.discord;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.core.social.FriendView;
import dev.chainlink.core.social.InviteBook;
import dev.chainlink.core.social.Presence;
import dev.chainlink.host.HostSafety;
import dev.chainlink.settings.ChainLinkSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Presence, invites and joining, on top of {@link DiscordSession}. Runs on the client thread only (SDK callbacks
 * fire inside Discord_RunCallbacks, which we call from the client tick).
 *
 * <p>Privacy: friend data stays in memory. Friend names are shown in screens and toasts, never in chat or logs
 * (Minecraft writes chat to latest.log).
 */
public final class Social {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/social");
    private static final long INVITE_MAX_AGE_MS = 6 * 3600_000L;
    private static final long MIN_PRESENCE_INTERVAL_MS = 4000;
    private static final Social INSTANCE = new Social();

    private static final DiscordNative.FreeFn NO_FREE = userData -> {};
    private final List<Object> keepAlive = new ArrayList<>();

    private DiscordNative lib;
    private Memory client;
    private boolean callbacksRegistered;

    private final InviteBook<Memory> invites = new InviteBook<>(this::dropInvite);
    /** Minecraft names the host typed for friends without Chain Link, saved on this computer. */
    private dev.chainlink.core.social.KnownNames typedNames;
    /** Friends seen running Chain Link since the game started. Memory only. */
    private final java.util.Set<Long> seenWithChainLink = new java.util.HashSet<>();
    /**
     * Friends whose Chain Link friend request Discord answered with "already friends". Discord keeps listing that
     * request as waiting, so this is saved on this computer; otherwise it would be back at every start.
     */
    private dev.chainlink.core.social.IdSet answeredRequests;
    /** Friends' Minecraft names seen in their Discord status, saved on this computer for their heads when offline. */
    private dev.chainlink.core.social.KnownNames knownNames;
    /** The signed-in Discord user's id, or 0 until known. */
    private long selfId;

    private String partyId;
    private String lastPresenceSignature = "";
    private long lastPresenceAt;
    private boolean presenceConfirmed;
    /** Whether Chain Link has put anything in the player's Discord status since connecting. */
    private boolean presenceShown;
    private final List<Runnable> afterPresence = new ArrayList<>();

    /** Player counts of friends' open worlds, from their Discord party. Memory only. */
    private final Map<Long, Integer> hostPlayers = new HashMap<>();
    private static final long CLOSE_GRACE_MS = 15_000;

    private List<FriendView.Friend> cachedFriends = List.of();
    private List<FriendView.Friend> cachedOthers = List.of();
    private List<FriendView.Friend> cachedAll = List.of();
    private long cachedAt;

    public static Social get() {
        return INSTANCE;
    }

    public boolean ready() {
        return lib != null && client != null && DiscordSession.get().phase() == DiscordSession.Phase.READY;
    }

    /** From DiscordSession right after the client is created, before it connects: callbacks and launch command. */
    void attach(DiscordNative lib, Memory client) {
        this.lib = lib;
        this.client = client;
        if (callbacksRegistered) return;
        callbacksRegistered = true;
        DiscordNative.ActivityInviteCallback created = (invite, ud) -> safely("invite", () -> onInvite(invite, true));
        DiscordNative.ActivityInviteCallback updated = (invite, ud) -> safely("invite update", () -> onInvite(invite, false));
        DiscordNative.ActivityJoinCallback join = (secret, ud) -> safely("join", () -> {
            String text = Handles.take(lib, secret);
            Minecraft.getInstance().execute(() -> requestJoin(text));
        });
        keepAlive.add(created);
        keepAlive.add(updated);
        keepAlive.add(join);
        lib.Discord_Client_SetActivityInviteCreatedCallback(client, created, NO_FREE, Pointer.NULL);
        lib.Discord_Client_SetActivityInviteUpdatedCallback(client, updated, NO_FREE, Pointer.NULL);
        lib.Discord_Client_SetActivityJoinCallback(client, join, NO_FREE, Pointer.NULL);
        safely("launch command", () -> LaunchCommand.detect().ifPresentOrElse(cmd -> {
            boolean ok = lib.Discord_Client_RegisterLaunchCommand(client, DiscordSession.APPLICATION_ID, Handles.in(cmd)) != 0;
            LOG.info(ok ? "Discord can start this instance from an invite" : "Discord didn't accept the launch command");
        }, () -> LOG.info("This launcher can't be started by Discord; invites need the game running")));
    }

    /** From DiscordSession once connected. */
    void onReady(DiscordNative lib, Memory client) {
        attach(lib, client);
        lastPresenceSignature = "";
        presenceShown = false; // a fresh connection starts with an empty status
        selfId = 0; // may be a different account than last time
        selfId();
    }

    /** The signed-in Discord user's id, or 0 when Discord hasn't said yet. */
    private long selfId() {
        if (selfId != 0 || lib == null || client == null) return selfId;
        Memory self = Handles.newHandle();
        if (lib.Discord_Client_GetCurrentUserV2(client, self) != 0) {
            try {
                selfId = lib.Discord_UserHandle_Id(self);
            } finally {
                lib.Discord_UserHandle_Drop(self);
            }
            // Invites that arrived before we knew who we are: drop any that are our own.
            if (selfId != 0 && invites.remove(selfId)) cachedAt = 0;
        }
        return selfId;
    }

    private dev.chainlink.core.social.KnownNames knownNames() {
        if (knownNames == null) knownNames = dev.chainlink.core.social.KnownNames.load(knownNamesFile());
        return knownNames;
    }

    private static java.nio.file.Path knownNamesFile() {
        return configFile("chainlink-heads.properties");
    }

    private dev.chainlink.core.social.KnownNames typedNames() {
        if (typedNames == null) typedNames = dev.chainlink.core.social.KnownNames.load(configFile("chainlink-typed-names.properties"));
        return typedNames;
    }

    private void saveTypedNames() {
        try {
            typedNames().save(configFile("chainlink-typed-names.properties"),
                    "Chain Link: Minecraft names you typed for friends without Chain Link, by Discord id.");
        } catch (Throwable t) {
            LOG.warn("Couldn't save a typed Minecraft name: {}", t.toString());
        }
    }

    private dev.chainlink.core.social.IdSet answeredRequests() {
        if (answeredRequests == null) answeredRequests = dev.chainlink.core.social.IdSet.load(configFile("chainlink-answered-requests.txt"));
        return answeredRequests;
    }

    private void saveAnsweredRequests() {
        try {
            answeredRequests().save(configFile("chainlink-answered-requests.txt"));
        } catch (Throwable t) {
            LOG.warn("Couldn't save an answered friend request: {}", t.toString());
        }
    }

    private static java.nio.file.Path configFile(String name) {
        return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve(name);
    }

    private void rememberName(long discordId, String minecraftName) {
        // Their own Chain Link knows better than what was typed for them.
        if (typedNames().forget(discordId)) saveTypedNames();
        try {
            if (knownNames().remember(discordId, minecraftName)) knownNames().save(knownNamesFile());
        } catch (Throwable t) {
            LOG.debug("Couldn't save a friend's Minecraft name: {}", t.toString());
        }
    }

    /** A join that arrives while the game is still loading waits here until the main menu is up. */
    private String pendingJoin;

    private void requestJoin(String secret) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getOverlay() != null || mc.screen == null && mc.level == null) {
            pendingJoin = secret;
            return;
        }
        joinBySecret(secret, Optional.empty());
    }

    private void runPendingJoin() {
        if (pendingJoin == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getOverlay() != null || mc.screen == null && mc.level == null) return;
        String secret = pendingJoin;
        pendingJoin = null;
        joinBySecret(secret, Optional.empty());
    }

    // ---- presence ----

    /** Every second from the client tick. Publishes presence when something visible changed. */
    public void tick() {
        safely("pending join", this::runPendingJoin);
        if (!ready()) return;
        safely("presence", () -> {
            invites.expire(System.currentTimeMillis(), INVITE_MAX_AGE_MS);
            dropClosedWorlds();
            dropJoinedWorlds();
            if (!ChainLinkSettings.discordStatus()) {
                hidePresence();
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            boolean hosting = ChainLinkClient.LINK.current().isOpen() && HostSafety.sharingAllowed();
            if (hosting && partyId == null) partyId = Presence.newPartyId();
            if (!hosting) partyId = null;
            Presence.Where where = hosting ? Presence.Where.HOSTING : mc.level != null ? Presence.Where.IN_WORLD : Presence.Where.MENUS;
            int players = 1, max = 8;
            IntegratedServer server = mc.getSingleplayerServer();
            if (hosting && server != null) {
                players = Math.max(1, server.getPlayerCount());
                max = Math.max(players + 1, server.getMaxPlayers());
            }
            String details = Presence.details(mc.getUser().getName());
            String address = hosting ? ChainLinkClient.LINK.address().map(JoinAddress::serverAddress).orElse(null) : null;
            String signature = where + "|" + details + "|" + partyId + "|" + players + "|" + max + "|" + (address != null);
            long now = System.currentTimeMillis();
            if (signature.equals(lastPresenceSignature) || now - lastPresenceAt < MIN_PRESENCE_INTERVAL_MS) return;
            lastPresenceSignature = signature;
            lastPresenceAt = now;
            publish(where, details, hosting ? partyId : null, players, max, address);
        });
    }

    /** Discord status is off in settings: take Chain Link out of the player's Discord status, once. */
    private void hidePresence() {
        partyId = null;
        presenceConfirmed = false;
        lastPresenceSignature = "";
        afterPresence.clear();
        if (!presenceShown) return;
        presenceShown = false;
        lib.Discord_Client_ClearRichPresence(client);
        LOG.info("Discord status is off in Chain Link settings; cleared it");
    }

    /** A setting changed: show or hide the Discord status right away instead of on the next change. */
    public void settingsChanged() {
        if (!ready()) return;
        lastPresenceSignature = "";
        lastPresenceAt = 0;
        tick();
    }

    private void publish(Presence.Where where, String details, String party, int players, int max, String joinSecret) {
        Memory activity = Handles.newHandle();
        Memory partyHandle = null;
        Memory secrets = null;
        lib.Discord_Activity_Init(activity);
        try {
            lib.Discord_Activity_SetType(activity, DiscordNative.ACTIVITY_TYPE_PLAYING);
            lib.Discord_Activity_SetDetails(activity, Handles.in(details));
            lib.Discord_Activity_SetState(activity, Handles.in(where.text));
            if (party != null && joinSecret != null) {
                partyHandle = Handles.newHandle();
                lib.Discord_ActivityParty_Init(partyHandle);
                lib.Discord_ActivityParty_SetId(partyHandle, Handles.in(party));
                lib.Discord_ActivityParty_SetCurrentSize(partyHandle, players);
                lib.Discord_ActivityParty_SetMaxSize(partyHandle, max);
                lib.Discord_ActivityParty_SetPrivacy(partyHandle, DiscordNative.PARTY_PRIVATE);
                lib.Discord_Activity_SetParty(activity, partyHandle);
                // The join address is the secret: Discord only gives it to people we invite.
                secrets = Handles.newHandle();
                lib.Discord_ActivitySecrets_Init(secrets);
                lib.Discord_ActivitySecrets_SetJoin(secrets, Handles.in(joinSecret));
                lib.Discord_Activity_SetSecrets(activity, secrets);
                lib.Discord_Activity_SetSupportedPlatforms(activity, DiscordNative.PLATFORM_DESKTOP);
            }
            presenceConfirmed = false;
            presenceShown = true;
            DiscordNative.ResultCallback cb = (result, ud) -> safely("presence result", () -> {
                String error = resultError(result);
                if (error != null) {
                    LOG.warn("Discord presence update failed: {}", error);
                    lastPresenceSignature = ""; // retry later
                    return;
                }
                presenceConfirmed = true;
                List<Runnable> waiting = new ArrayList<>(afterPresence);
                afterPresence.clear();
                waiting.forEach(Runnable::run);
            });
            keepAlive.add(cb);
            lib.Discord_Client_UpdateRichPresence(client, activity, cb, NO_FREE, Pointer.NULL);
        } finally {
            if (secrets != null) lib.Discord_ActivitySecrets_Drop(secrets);
            if (partyHandle != null) lib.Discord_ActivityParty_Drop(partyHandle);
            lib.Discord_Activity_Drop(activity);
        }
    }

    /**
     * A friend who invited us stopped hosting: drop their invite so the world leaves every list at once, and say so.
     * Discord also marks the invite invalid when they leave the party; this catches it sooner.
     */
    private void dropClosedWorlds() {
        long now = System.currentTimeMillis();
        for (InviteBook.Invite<Memory> invite : invites.all()) {
            if (now - invite.receivedAtMillis() < CLOSE_GRACE_MS) continue; // their presence may lag the invite
            Optional<FriendView.Friend> host = friend(invite.senderId());
            // Offline tells us nothing (they may only have closed Discord); Discord invalidates the invite if needed.
            if (host.isEmpty() || !host.get().online() || host.get().where().orElse(null) == Presence.Where.HOSTING) continue;
            if (invites.remove(invite.senderId())) {
                cachedAt = 0;
                dev.chainlink.ui.OreToast.closed(host.get().displayName(), host.get().minecraftName());
            }
        }
    }

    /**
     * We're in a friend's world now (however we got there: Join here, Discord's own Join, a typed address): their
     * invite is used, so it leaves the Invites list and the worlds list. The host is matched by Minecraft name.
     */
    private void dropJoinedWorlds() {
        Minecraft mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        if (mc.level == null || mc.isLocalServer() || connection == null) return;
        java.util.Set<String> here = new java.util.HashSet<>();
        for (var p : connection.getOnlinePlayers()) here.add(p.getProfile().getName().toLowerCase(java.util.Locale.ROOT));
        for (InviteBook.Invite<Memory> invite : invites.all()) {
            Optional<String> host = minecraftName(invite.senderId());
            if (host.isPresent() && here.contains(host.get().toLowerCase(java.util.Locale.ROOT))
                    && invites.use(invite.senderId())) {
                cachedAt = 0;
            }
        }
    }

    /** A friend's world we were invited to and can join now. */
    public record OpenWorld(long hostId, String hostName, int players) {}

    /** Players in a friend's open world, from their Discord party, or 0 when unknown. */
    public int players(long friendId) {
        return hostPlayers.getOrDefault(friendId, 0);
    }

    /** Worlds we were invited to that are still open, newest first. */
    public List<OpenWorld> openWorlds() {
        if (!ready()) return List.of();
        List<OpenWorld> out = new ArrayList<>();
        for (InviteBook.Invite<Memory> invite : invites.all()) {
            long id = invite.senderId();
            Optional<FriendView.Friend> host = friend(id);
            String name = host.map(FriendView.Friend::displayName).or(() -> displayName(id)).orElseGet(() -> Component.translatable("chainlink.friend.unknown").getString());
            out.add(new OpenWorld(id, name, hostPlayers.getOrDefault(id, 0)));
        }
        return out;
    }

    /** The world closed: stop advertising it right away. Invites we sent become invalid on Discord's side. */
    public void onLinkClosed() {
        if (!ready()) return;
        safely("clear presence", () -> {
            partyId = null;
            lastPresenceSignature = "";
            lastPresenceAt = 0;
            tick();
        });
    }

    // ---- friends ----

    /** Friends who use Chain Link (see {@link FriendView#chainLinkOnly}), refreshed at most twice a second. */
    public List<FriendView.Friend> friends() {
        return refreshFriends() ? cachedFriends : List.of();
    }

    /** Discord friends not on {@link #friends()}: not seen running Chain Link this session. Memory only. */
    public List<FriendView.Friend> otherFriends() {
        return refreshFriends() ? cachedOthers : List.of();
    }

    /** Re-reads Discord's friends at most twice a second. False when signed out. */
    private boolean refreshFriends() {
        if (!ready()) return false;
        long now = System.currentTimeMillis();
        if (now - cachedAt < 500) return true;
        cachedAt = now;
        try {
            List<FriendView.Friend> all = readFriends();
            for (FriendView.Friend f : all) if (f.hasChainLink()) seenWithChainLink.add(f.discordId());
            cachedAll = all;
            cachedFriends = FriendView.chainLinkOnly(all, seenWithChainLink);
            cachedOthers = FriendView.withoutChainLink(all, seenWithChainLink);
        } catch (Throwable t) {
            LOG.debug("Reading friends failed", t);
        }
        return true;
    }

    private List<FriendView.Friend> readFriends() {
        List<FriendView.Friend> out = new ArrayList<>();
        DiscordNative.HandleSpan span = new DiscordNative.HandleSpan();
        lib.Discord_Client_GetRelationships(client, span);
        span.read();
        long n = span.size.longValue();
        try {
            for (long i = 0; i < n; i++) {
                Memory rel = Handles.copyElement(span.ptr, i);
                try {
                    if (lib.Discord_RelationshipHandle_DiscordRelationshipType(rel) != DiscordNative.RELATIONSHIP_FRIEND) continue;
                    Memory user = Handles.newHandle();
                    if (lib.Discord_RelationshipHandle_User(rel, user) == 0) continue;
                    try {
                        long id = lib.Discord_RelationshipHandle_Id(rel);
                        FriendView.Link link = linkOf(lib.Discord_RelationshipHandle_GameRelationshipType(rel));
                        if (link == FriendView.Link.FRIEND) { // Discord's list caught up
                            if (answeredRequests().remove(id)) saveAnsweredRequests();
                        } else if (answeredRequests().contains(id)) link = FriendView.Link.FRIEND;
                        out.add(friendFrom(user, link));
                    } finally {
                        lib.Discord_UserHandle_Drop(user);
                    }
                } finally {
                    lib.Discord_RelationshipHandle_Drop(rel);
                }
            }
        } finally {
            if (span.ptr != null) lib.Discord_Free(span.ptr);
        }
        return List.copyOf(out);
    }

    private static FriendView.Link linkOf(int gameRelationship) {
        return switch (gameRelationship) {
            case DiscordNative.RELATIONSHIP_FRIEND -> FriendView.Link.FRIEND;
            case DiscordNative.RELATIONSHIP_PENDING_OUTGOING -> FriendView.Link.REQUEST_SENT;
            case DiscordNative.RELATIONSHIP_PENDING_INCOMING -> FriendView.Link.REQUEST_RECEIVED;
            default -> FriendView.Link.NONE;
        };
    }

    private FriendView.Friend friendFrom(Memory user, FriendView.Link link) {
        long id = lib.Discord_UserHandle_Id(user);
        DiscordNative.DString s = new DiscordNative.DString();
        lib.Discord_UserHandle_DisplayName(user, s);
        s.read();
        String name = Handles.take(lib, s);
        int status = lib.Discord_UserHandle_Status(user);
        boolean online = status != DiscordNative.USER_STATUS_OFFLINE && status != DiscordNative.USER_STATUS_INVISIBLE;

        Optional<Presence.Where> where = Optional.empty();
        Optional<String> mcName = Optional.empty();
        Memory activity = Handles.newHandle();
        if (lib.Discord_UserHandle_GameActivity(user, activity) != 0) {
            try {
                where = Optional.of(Presence.where(optString(activity, true)));
                mcName = Presence.minecraftName(optString(activity, false));
                readPartySize(id, activity);
            } finally {
                lib.Discord_Activity_Drop(activity);
            }
        }
        if (mcName.isPresent()) rememberName(id, mcName.get());
        if (mcName.isEmpty()) mcName = typedNames().get(id);
        if (mcName.isEmpty()) mcName = knownNames().get(id); // offline, or not in Minecraft right now
        return new FriendView.Friend(id, name, online, where, mcName, invites.from(id).isPresent(), link);
    }

    private void readPartySize(long id, Memory activity) {
        Memory party = Handles.newHandle();
        try {
            if (lib.Discord_Activity_Party(activity, party) == 0) {
                hostPlayers.remove(id);
                return;
            }
            try {
                hostPlayers.put(id, lib.Discord_ActivityParty_CurrentSize(party));
            } finally {
                lib.Discord_ActivityParty_Drop(party);
            }
        } catch (Throwable t) {
            hostPlayers.remove(id); // the count is a nice-to-have
        }
    }

    private String optString(Memory activity, boolean state) {
        DiscordNative.DString s = new DiscordNative.DString();
        byte ok = state ? lib.Discord_Activity_State(activity, s) : lib.Discord_Activity_Details(activity, s);
        if (ok == 0) return null;
        s.read();
        return Handles.take(lib, s);
    }

    /** Any Discord friend, with or without Chain Link. */
    public Optional<FriendView.Friend> friend(long discordId) {
        if (!refreshFriends()) return Optional.empty();
        return cachedAll.stream().filter(f -> f.discordId() == discordId).findFirst();
    }

    /** A friend's Minecraft name, when known (for their skin head). */
    public Optional<String> minecraftName(long discordId) {
        if (discordId != 0 && discordId == selfId()) {
            var me = Minecraft.getInstance().getUser();
            return me == null ? Optional.empty() : Optional.of(me.getName());
        }
        return friend(discordId).flatMap(FriendView.Friend::minecraftName)
                .or(() -> typedNames().get(discordId))
                .or(() -> knownNames().get(discordId));
    }

    private Map<String, String> nicknames = Map.of();
    private long nicknamesAt = -1;

    /**
     * The Discord name of the friend playing as this Minecraft name, when it's a nickname (differs from the
     * Minecraft name), for nametags and the player list. Empty for strangers and when Discord isn't connected.
     */
    public Optional<String> nicknameFor(String minecraftName) {
        if (minecraftName == null || !refreshFriends()) return Optional.empty();
        if (nicknamesAt != cachedAt) {
            Map<String, String> map = new HashMap<>();
            for (FriendView.Friend f : cachedAll) {
                if (FriendView.isNickname(f.displayName(), f.minecraftName())) {
                    map.putIfAbsent(f.minecraftName().get().toLowerCase(java.util.Locale.ROOT), f.displayName());
                }
            }
            nicknames = map;
            nicknamesAt = cachedAt;
        }
        return Optional.ofNullable(nicknames.get(minecraftName.toLowerCase(java.util.Locale.ROOT)));
    }

    /** The Minecraft name the host typed for this friend, if that's where their name comes from. */
    public Optional<String> typedName(long discordId) {
        return typedNames().get(discordId);
    }

    /** The host typed a friend's Minecraft name (for friends without Chain Link). Saved until it's changed. */
    public Optional<String> setTypedName(long discordId, String raw) {
        String name = SafetyCheck.normaliseMinecraftName(raw);
        if (name == null) return Optional.empty();
        if (typedNames().remember(discordId, name)) saveTypedNames();
        cachedAt = 0;
        return Optional.of(name);
    }

    // ---- Chain Link friends ----

    public enum LinkResult { DONE, ALREADY_FRIENDS, FAILED }

    /**
     * Sends, or accepts, a Chain Link friend request. Discord stores the friendship, so the friend stays on the
     * list while offline and nothing is saved on this PC. Only ever called from a button the player clicks:
     * Discord's rules forbid sending or accepting these automatically.
     */
    public void linkFriend(long discordId, boolean accept, Consumer<LinkResult> done) {
        if (!ready()) {
            done.accept(LinkResult.FAILED);
            return;
        }
        safely("chain link friend", () -> {
            DiscordNative.ResultCallback cb = (result, ud) -> safely("friend result", () -> {
                LinkResult outcome = linkResult(result);
                if (outcome == LinkResult.ALREADY_FRIENDS) {
                    // Discord says the friendship exists, but its local list still shows "Add friend". Trust Discord.
                    LOG.info("Already Chain Link friends with this user; updating the list");
                    if (answeredRequests().add(discordId)) saveAnsweredRequests();
                }
                cachedAt = 0;
                done.accept(outcome);
            });
            keepAlive.add(cb);
            if (accept) lib.Discord_Client_AcceptGameFriendRequest(client, discordId, cb, NO_FREE, Pointer.NULL);
            else lib.Discord_Client_SendGameFriendRequestById(client, discordId, cb, NO_FREE, Pointer.NULL);
        });
    }

    private LinkResult linkResult(Pointer result) {
        if (result == null) {
            LOG.warn("Chain Link friend request failed: no result");
            return LinkResult.FAILED;
        }
        int code;
        try {
            code = lib.Discord_ClientResult_Successful(result) != 0 ? 0 : lib.Discord_ClientResult_ErrorCode(result);
        } catch (Throwable t) {
            code = -1; // older SDK without ErrorCode: fall back to the message below
        }
        if (code == 0) {
            lib.Discord_ClientResult_Drop(result);
            return LinkResult.DONE;
        }
        String error = resultError(result); // drops the result
        if (code == DiscordNative.ERROR_ALREADY_FRIENDS
                || (error != null && error.toLowerCase(java.util.Locale.ROOT).contains("already friends"))) {
            return LinkResult.ALREADY_FRIENDS;
        }
        LOG.warn("Chain Link friend request failed ({}): {}", code, error);
        return LinkResult.FAILED;
    }

    // ---- sending invites (host) ----

    /**
     * SENT: whitelisted and invited by Discord message. ALLOWED: whitelisted only, because message invites are off
     * in settings. STATUS_OFF: whitelisted only, because a Discord invite needs the Discord status, which is off.
     */
    public enum InviteResult { SENT, ALLOWED, STATUS_OFF, NEED_NAME, NOT_HOSTING, NOT_FOUND, FAILED }

    /**
     * Whitelists the friend first, then sends the Discord invite if message invites are on in settings. The whitelist
     * is always on before any invite. With message invites off, nothing is sent in Discord.
     */
    public void invite(long discordId, Consumer<InviteResult> done) {
        if (!ready() || !ChainLinkClient.LINK.current().isOpen() || !HostSafety.sharingAllowed()) {
            done.accept(InviteResult.NOT_HOSTING);
            return;
        }
        Optional<String> name = friend(discordId).flatMap(FriendView.Friend::minecraftName);
        if (name.isEmpty()) {
            done.accept(InviteResult.NEED_NAME);
            return;
        }
        HostSafety.allow(name.get()).thenAccept(added -> Minecraft.getInstance().execute(() -> {
            if (added != HostSafety.AddResult.ADDED && added != HostSafety.AddResult.ALREADY_ALLOWED) {
                done.accept(added == HostSafety.AddResult.NOT_FOUND ? InviteResult.NOT_FOUND : InviteResult.FAILED);
                return;
            }
            dev.chainlink.host.WorldAllowLists.rememberFriend(Minecraft.getInstance().getSingleplayerServer(), name.get(), discordId);
            if (!ChainLinkSettings.messageInvites()) {
                done.accept(InviteResult.ALLOWED);
                return;
            }
            if (!ChainLinkSettings.discordStatus()) {
                // Discord only delivers an invite to a world that's in the sender's status.
                done.accept(InviteResult.STATUS_OFF);
                return;
            }
            Runnable send = () -> sendInvite(discordId, done);
            if (presenceConfirmed && partyId != null) send.run();
            else {
                afterPresence.add(send);
                lastPresenceSignature = "";
                lastPresenceAt = 0;
                tick();
            }
        }));
    }

    private void sendInvite(long discordId, Consumer<InviteResult> done) {
        safely("send invite", () -> {
            DiscordNative.ResultCallback cb = (result, ud) -> safely("invite result", () -> {
                String error = resultError(result);
                if (error != null) LOG.warn("Discord invite failed: {}", error);
                done.accept(error == null ? InviteResult.SENT : InviteResult.FAILED);
            });
            keepAlive.add(cb);
            lib.Discord_Client_SendActivityInvite(client, discordId, Handles.in(inviteText()), cb, NO_FREE, Pointer.NULL);
        });
    }

    /** The text Discord shows with the invite, e.g. "Join me in Skyblock (Chain Link)". */
    private static String inviteText() {
        String world = "";
        try {
            IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
            if (server != null) world = server.getWorldData().getLevelName();
        } catch (Throwable ignored) {
            // fall back to the plain text
        }
        world = world == null ? "" : world.replaceAll("[\\p{Cntrl}]", "").strip();
        if (world.length() > 48) world = world.substring(0, 48);
        return world.isEmpty() ? "Join my Minecraft world (Chain Link)" : "Join me in " + world + " (Chain Link)";
    }

    // ---- receiving invites ----

    private void onInvite(Pointer invite, boolean created) {
        Memory handle = Handles.newHandle();
        handle.setPointer(0, invite.getPointer(0)); // we now own this invite (see SDK ownership rules)
        if (lib.Discord_ActivityInvite_ApplicationId(handle) != DiscordSession.APPLICATION_ID
                || lib.Discord_ActivityInvite_Type(handle) != DiscordNative.INVITE_TYPE_JOIN) {
            lib.Discord_ActivityInvite_Drop(handle);
            return;
        }
        long sender = lib.Discord_ActivityInvite_SenderId(handle);
        if (sender == 0 || sender == selfId()) {
            // Discord also hands the sender the invites they send; those aren't invites to us.
            lib.Discord_ActivityInvite_Drop(handle);
            return;
        }
        DiscordNative.DString s = new DiscordNative.DString();
        lib.Discord_ActivityInvite_PartyId(handle, s);
        s.read();
        String party = Handles.take(lib, s);
        boolean valid = lib.Discord_ActivityInvite_IsValid(handle) != 0;
        boolean isNew = created && valid && invites.from(sender).map(i -> !i.partyId().equals(party)).orElse(true);
        if (created) invites.put(sender, party, valid, System.currentTimeMillis(), handle);
        else invites.update(sender, party, valid, System.currentTimeMillis(), handle);
        cachedAt = 0;
        if (isNew) {
            String who = displayName(sender).orElseGet(() -> Component.translatable("chainlink.friend.unknown").getString());
            dev.chainlink.ui.OreToast.invite(sender, who);
        }
    }

    private void dropInvite(Memory handle) {
        try {
            if (lib != null) lib.Discord_ActivityInvite_Drop(handle);
        } catch (Throwable t) {
            LOG.debug("Dropping invite failed", t);
        }
    }

    public List<InviteBook.Invite<Memory>> invites() {
        return invites.all();
    }

    public Optional<String> displayName(long userId) {
        if (!ready()) return Optional.empty();
        Memory user = Handles.newHandle();
        if (lib.Discord_Client_GetUser(client, userId, user) == 0) return Optional.empty();
        try {
            DiscordNative.DString s = new DiscordNative.DString();
            lib.Discord_UserHandle_DisplayName(user, s);
            s.read();
            return Optional.of(Handles.take(lib, s));
        } finally {
            lib.Discord_UserHandle_Drop(user);
        }
    }

    /** Accepts the sender's invite and joins their world. */
    public void accept(long senderId) {
        Optional<InviteBook.Invite<Memory>> invite = invites.from(senderId);
        if (invite.isEmpty() || !ready()) return;
        safely("accept invite", () -> {
            DiscordNative.AcceptActivityInviteCallback cb = (result, secret, ud) -> safely("accept result", () -> {
                String text = Handles.take(lib, secret);
                String error = resultError(result);
                if (error != null) {
                    LOG.warn("Accepting the Discord invite failed: {}", error);
                    toast("chainlink.invite.failed");
                    return;
                }
                // Accepted: the invite is used up, so it leaves the lists even if joining is cancelled.
                if (invites.use(senderId)) cachedAt = 0;
                joinBySecret(text, displayName(senderId));
            });
            keepAlive.add(cb);
            lib.Discord_Client_AcceptActivityInvite(client, invite.get().handle(), cb, NO_FREE, Pointer.NULL);
        });
    }

    // ---- joining ----

    /** Joins the world behind a join secret, asking first if the player is in a world now. */
    public static void joinBySecret(String secret, Optional<String> hostName) {
        Optional<JoinAddress> address = JoinAddress.parse(secret);
        if (address.isEmpty()) {
            LOG.warn("Ignored a join request with an invalid address");
            toast("chainlink.invite.bad_address");
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        String title = Component.translatable("chainlink.mp.world",
                hostName.orElseGet(() -> Component.translatable("chainlink.friend.unknown").getString())).getString();
        Runnable connect = () -> connect(address.get(), title);
        if (mc.level == null) {
            connect.run();
            return;
        }
        Screen previous = mc.screen;
        mc.setScreen(new ConfirmScreen(yes -> {
            if (!yes) {
                mc.setScreen(previous);
                return;
            }
            leaveWorld();
            connect.run();
        }, Component.translatable("chainlink.join.confirm.title", title),
                Component.translatable("chainlink.join.confirm.body")));
    }

    private static void leaveWorld() {
        Minecraft mc = Minecraft.getInstance();
        boolean local = mc.isLocalServer();
        if (mc.level != null) mc.level.disconnect();
        if (local) mc.disconnect(new GenericMessageScreen(Component.translatable("menu.savingLevel")));
        else mc.disconnect();
    }

    private static void connect(JoinAddress address, String title) {
        Minecraft mc = Minecraft.getInstance();
        String text = address.serverAddress();
        ServerData data = new ServerData(title, text, ServerData.Type.OTHER);
        ConnectScreen.startConnecting(new JoinMultiplayerScreen(new TitleScreen()), mc, ServerAddress.parseString(text), data, false, null);
    }

    private static void toast(String key) {
        Minecraft mc = Minecraft.getInstance();
        SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.literal("Chain Link"), Component.translatable(key));
    }

    // ---- helpers ----

    private String resultError(Pointer result) {
        if (result == null) return "no result";
        try {
            if (lib.Discord_ClientResult_Successful(result) != 0) return null;
            DiscordNative.DString s = new DiscordNative.DString();
            lib.Discord_ClientResult_Error(result, s);
            s.read();
            return Handles.take(lib, s).replaceAll("[A-Za-z0-9._~+/=-]{24,}", "[redacted]");
        } finally {
            lib.Discord_ClientResult_Drop(result);
        }
    }

    private static void safely(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            LOG.warn("Chain Link {} failed (ignored): {}", what, t.toString());
        }
    }
}
