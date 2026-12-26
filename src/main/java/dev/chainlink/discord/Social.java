package dev.chainlink.discord;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.core.social.FriendView;
import dev.chainlink.core.social.HostBeacon;
import dev.chainlink.core.social.JoinDesk;
import dev.chainlink.core.social.JoinKeys;
import dev.chainlink.core.social.OpenWorlds;
import dev.chainlink.core.social.Presence;
import dev.chainlink.core.social.VersionBeacon;
import dev.chainlink.core.world.WorldVersion;
import dev.chainlink.host.HostSafety;
import dev.chainlink.mods.JoinCheck;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.LastPlayed;
import dev.chainlink.shared.SharedWorld;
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
 * Presence, friends' worlds and joining, on top of {@link DiscordSession}. Runs on the client thread only (SDK callbacks
 * fire inside Discord_RunCallbacks, which we call from the client tick).
 *
 * <p>Privacy: friend data stays in memory. Friend names are shown in screens and toasts, never in chat or logs
 * (Minecraft writes chat to latest.log).
 */
public final class Social {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/social");
    private static final long MIN_PRESENCE_INTERVAL_MS = 4000;
    private static final Social INSTANCE = new Social();

    private static final DiscordNative.FreeFn NO_FREE = userData -> {};
    private final List<Object> keepAlive = new ArrayList<>();

    private DiscordNative lib;
    private Memory client;
    private boolean callbacksRegistered;

    /** Friends' worlds this player can join now. */
    private final OpenWorlds worlds = new OpenWorlds();
    /** What friends' statuses said about their worlds at the last refresh. */
    private Map<Long, OpenWorlds.Seen> seenHosts = Map.of();
    /** Friends' party ids at the last refresh; see {@link HostBeacon} for what they hold. */
    private Map<Long, String> parties = Map.of();
    /** Minecraft names the host typed for friends without Chain Link, saved on this computer. */
    private dev.chainlink.core.social.KnownNames typedNames;
    /** Friends ever seen running Chain Link: {@link #knownNames} from earlier sessions, plus this one. */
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

    /** Answers friends who press Join on our world, or null while not hosting. */
    private JoinDesk desk;

    /** We pressed Join on a friend's world and are waiting for their game to send the address. */
    private record Asking(long hostId, String session, JoinKeys keys, long since) {}

    private Asking asking;
    private static final long ASK_TIMEOUT_MS = 30_000;
    /** Starts the join secret of a Chain Link world. The host's Discord id follows; the address is never in it. */
    private static final String HOST_SECRET = "cl-host~";
    /** Goes with the versions of shared worlds in our status, see {@link VersionBeacon}. */
    private final String versionSalt = VersionBeacon.newSalt();
    /** Discord refused a status with versions in it, so it goes without. The status matters more. */
    private boolean versionsRefused;
    /** While we ask a friend to open a shared world: the party id that says so, and until when. */
    private String openRequest;
    private long openRequestUntil;
    private static final long OPEN_REQUEST_MS = 5_000;
    /** A host whose invite was accepted in Discord itself, waiting until we can see their world. 0 for none. */
    private long wantedHost;
    private long wantedSince;
    private String lastPresenceSignature = "";
    private long lastPresenceAt;
    /** Whether Chain Link has put anything in the player's Discord status since connecting. */
    private boolean presenceShown;

    /** Player counts of friends' open worlds, from their Discord party. Memory only. */
    private final Map<Long, Integer> hostPlayers = new HashMap<>();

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
        DiscordNative.ActivityJoinCallback join = (secret, ud) -> safely("join", () -> {
            String text = Handles.take(lib, secret);
            Minecraft.getInstance().execute(() -> requestJoin(text));
        });
        keepAlive.add(join);
        lib.Discord_Client_SetActivityJoinCallback(client, join, NO_FREE, Pointer.NULL);
        safely("launch command", () -> LaunchCommand.detect().ifPresentOrElse(cmd -> {
            boolean ok = lib.Discord_Client_RegisterLaunchCommand(client, DiscordSession.APPLICATION_ID, Handles.in(cmd)) != 0;
            LOG.info(ok ? "Discord's Join button can start this instance" : "Discord didn't accept the launch command");
        }, () -> LOG.info("This launcher can't be started by Discord")));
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
        acceptSecret(secret);
    }

    private void runPendingJoin() {
        if (pendingJoin == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getOverlay() != null || mc.screen == null && mc.level == null) return;
        String secret = pendingJoin;
        pendingJoin = null;
        acceptSecret(secret);
    }

    /** Someone pressed Join in Discord itself. */
    private void acceptSecret(String secret) {
        if (secret == null || !secret.startsWith(HOST_SECRET)) {
            joinBySecret(secret, Optional.empty()); // from a host with an older Chain Link
            return;
        }
        try {
            wantedHost = Long.parseUnsignedLong(secret.substring(HOST_SECRET.length()));
            wantedSince = 0;
        } catch (NumberFormatException e) {
            toast("chainlink.invite.bad_address");
        }
    }

    private void joinWantedHost() {
        if (wantedHost == 0) return;
        long now = System.currentTimeMillis();
        if (wantedSince == 0) wantedSince = now;
        long host = wantedHost;
        if (worlds.from(host).isEmpty() && now - wantedSince < ASK_TIMEOUT_MS) return; // friends may still be loading
        wantedHost = 0;
        join(host);
    }

    // ---- presence ----

    /** Every second from the client tick. Publishes presence when something visible changed. */
    public void tick() {
        safely("pending join", this::runPendingJoin);
        if (!ready()) return;
        safely("friends' worlds", this::updateWorlds);
        safely("join from Discord", this::joinWantedHost);
        safely("join answer", this::checkAnswer);
        safely("presence", () -> {
            if (!ChainLinkSettings.discordStatus()) {
                hidePresence();
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            boolean hosting = ChainLinkClient.LINK.current().isOpen() && HostSafety.sharingAllowed() && !SharedWorld.movingAway();
            if (hosting && desk == null) desk = new JoinDesk();
            if (!hosting) desk = null;
            Presence.Where where = hosting ? Presence.Where.HOSTING : mc.level != null ? Presence.Where.IN_WORLD : Presence.Where.MENUS;
            int players = 1, max = 8;
            IntegratedServer server = mc.getSingleplayerServer();
            if (hosting && server != null) {
                players = Math.max(1, server.getPlayerCount());
                max = Math.max(players + 1, server.getMaxPlayers());
            }
            String details = Presence.details(mc.getUser().getName(), GameShown.dimension(mc));
            String company = GameShown.company(mc);
            if (!company.isEmpty()) details += " · " + company;
            GameShown.Game game = GameShown.get(mc);
            Optional<JoinAddress> address = hosting ? ChainLinkClient.LINK.address() : Optional.empty();
            String party = asking != null ? HostBeacon.Ask.encode(asking.keys().publicKey(), asking.session())
                    : address.map(this::hostParty).orElse(null);
            if (!hosting) max = 1; // only matters while asking, when there's a party but no world
            boolean versions = false;
            if (party == null && !hosting) {
                party = System.currentTimeMillis() < openRequestUntil ? openRequest : versionsParty();
                versions = party != null;
                if (versions) players = max = 0; // nobody to count
            }
            // Discord only offers its own invite button for a status with a join secret, so without one it stays away.
            String secret = hosting && ChainLinkSettings.discordInvites() && selfId() != 0
                    ? HOST_SECRET + Long.toUnsignedString(selfId()) : null;
            String signature = where + "|" + details + "|" + party + "|" + players + "|" + max + "|" + (secret != null) + "|" + game;
            long now = System.currentTimeMillis();
            if (signature.equals(lastPresenceSignature) || now - lastPresenceAt < MIN_PRESENCE_INTERVAL_MS) return;
            lastPresenceSignature = signature;
            lastPresenceAt = now;
            publish(game, where, details, party, players, max, secret, versions);
        });
    }

    /** Discord status is off in settings: take Chain Link out of the player's Discord status, once. */
    private void hidePresence() {
        desk = null;
        asking = null;
        lastPresenceSignature = "";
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

    private void publish(GameShown.Game game, Presence.Where where, String details, String party, int players, int max, String joinSecret,
                         boolean versions) {
        Memory activity = Handles.newHandle();
        Memory partyHandle = null;
        Memory secrets = null;
        Memory assets = null;
        lib.Discord_Activity_Init(activity);
        try {
            lib.Discord_Activity_SetType(activity, DiscordNative.ACTIVITY_TYPE_PLAYING);
            // The modpack and its icon, in place of Chain Link's own.
            lib.Discord_Activity_SetName(activity, Handles.in(game.name()));
            if (game.icon() != null) {
                assets = Handles.newHandle();
                lib.Discord_ActivityAssets_Init(assets);
                lib.Discord_ActivityAssets_SetLargeImage(assets, Handles.in(game.icon()));
                lib.Discord_ActivityAssets_SetLargeText(assets, Handles.in(game.about()));
                lib.Discord_Activity_SetAssets(activity, assets);
            }
            lib.Discord_Activity_SetDetails(activity, Handles.in(details));
            lib.Discord_Activity_SetState(activity, Handles.in(where.text));
            if (party != null) {
                partyHandle = Handles.newHandle();
                lib.Discord_ActivityParty_Init(partyHandle);
                lib.Discord_ActivityParty_SetId(partyHandle, Handles.in(party));
                if (max > 0) {
                    lib.Discord_ActivityParty_SetCurrentSize(partyHandle, players);
                    lib.Discord_ActivityParty_SetMaxSize(partyHandle, max);
                }
                lib.Discord_ActivityParty_SetPrivacy(partyHandle, DiscordNative.PARTY_PRIVATE);
                lib.Discord_Activity_SetParty(activity, partyHandle);
            }
            if (party != null && joinSecret != null) {
                // Lets Discord's own Join button work if the host invites someone from Discord themselves. It only
                // says whose world it is; their game then asks ours for the address like any other Join.
                secrets = Handles.newHandle();
                lib.Discord_ActivitySecrets_Init(secrets);
                lib.Discord_ActivitySecrets_SetJoin(secrets, Handles.in(joinSecret));
                lib.Discord_Activity_SetSecrets(activity, secrets);
                lib.Discord_Activity_SetSupportedPlatforms(activity, DiscordNative.PLATFORM_DESKTOP);
            }
            presenceShown = true;
            DiscordNative.ResultCallback cb = (result, ud) -> safely("presence result", () -> {
                String error = resultError(result);
                if (error != null) {
                    LOG.warn("Discord presence update failed: {}", error);
                    if (versions) versionsRefused = true;
                    lastPresenceSignature = ""; // retry later
                    return;
                }
            });
            keepAlive.add(cb);
            lib.Discord_Client_UpdateRichPresence(client, activity, cb, NO_FREE, Pointer.NULL);
        } finally {
            if (secrets != null) lib.Discord_ActivitySecrets_Drop(secrets);
            if (assets != null) lib.Discord_ActivityAssets_Drop(assets);
            if (partyHandle != null) lib.Discord_ActivityParty_Drop(partyHandle);
            lib.Discord_Activity_Drop(activity);
        }
    }

    /** The world closed: stop advertising it right away, so it leaves friends' lists. */
    public void onLinkClosed() {
        if (!ready()) return;
        safely("clear presence", () -> {
            desk = null;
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
            Map<Long, OpenWorlds.Seen> hosts = new HashMap<>();
            Map<Long, String> read = new HashMap<>();
            List<FriendView.Friend> all = readFriends(hosts, read);
            seenHosts = hosts;
            parties = read;
            // A Minecraft name is only remembered from a friend's own Chain Link, so those friends have it.
            seenWithChainLink.addAll(knownNames().ids());
            for (FriendView.Friend f : all) if (f.hasChainLink()) seenWithChainLink.add(f.discordId());
            cachedAll = all;
            cachedFriends = FriendView.chainLinkOnly(all, seenWithChainLink);
            cachedOthers = FriendView.withoutChainLink(all, seenWithChainLink);
        } catch (Throwable t) {
            LOG.debug("Reading friends failed", t);
        }
        return true;
    }

    private List<FriendView.Friend> readFriends(Map<Long, OpenWorlds.Seen> hosts, Map<Long, String> parties) {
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
                        out.add(friendFrom(user, link, hosts, parties));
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

    private FriendView.Friend friendFrom(Memory user, FriendView.Link link, Map<Long, OpenWorlds.Seen> hosts,
                                         Map<Long, String> parties) {
        long id = lib.Discord_UserHandle_Id(user);
        DiscordNative.DString s = new DiscordNative.DString();
        lib.Discord_UserHandle_DisplayName(user, s);
        s.read();
        String name = Handles.take(lib, s);
        int status = lib.Discord_UserHandle_Status(user);
        boolean online = status != DiscordNative.USER_STATUS_OFFLINE && status != DiscordNative.USER_STATUS_INVISIBLE;

        Optional<Presence.Where> where = Optional.empty();
        Optional<String> mcName = Optional.empty();
        String party = null;
        Memory activity = Handles.newHandle();
        if (lib.Discord_UserHandle_GameActivity(user, activity) != 0) {
            try {
                where = Optional.of(Presence.where(optString(activity, true)));
                mcName = Presence.minecraftName(optString(activity, false));
                party = readParty(id, activity);
            } finally {
                lib.Discord_Activity_Drop(activity);
            }
        }
        hosts.put(id, seen(where, party));
        if (party != null) parties.put(id, party);
        if (mcName.isPresent()) rememberName(id, mcName.get());
        if (mcName.isEmpty()) mcName = typedNames().get(id);
        if (mcName.isEmpty()) mcName = knownNames().get(id); // offline, or not in Minecraft right now
        return new FriendView.Friend(id, name, online, where, mcName, worlds.from(id).isPresent() && !inWorldOf(mcName), link);
    }

    /** Reads the player count, and returns the party id (null when there is none). */
    private String readParty(long id, Memory activity) {
        Memory party = Handles.newHandle();
        try {
            if (lib.Discord_Activity_Party(activity, party) == 0) {
                hostPlayers.remove(id);
                return null;
            }
            try {
                hostPlayers.put(id, lib.Discord_ActivityParty_CurrentSize(party));
                DiscordNative.DString s = new DiscordNative.DString();
                lib.Discord_ActivityParty_Id(party, s);
                s.read();
                return Handles.take(lib, s);
            } finally {
                lib.Discord_ActivityParty_Drop(party);
            }
        } catch (Throwable t) {
            hostPlayers.remove(id);
            LOG.debug("Reading a friend's party failed", t);
            return null;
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

    // ---- letting friends in (host) ----

    /**
     * What happened after whitelisting a friend. NOTIFIED: their game is running Chain Link, so it shows the pop-up.
     * NOT_PLAYING: they use Chain Link but aren't in Minecraft; they get the pop-up if they start it while the world
     * is open. NO_CHAINLINK: never seen with Chain Link, so they need the link. LOOKS_OFFLINE: offline, or online but set to
     * Invisible, which Discord doesn't let us tell apart. STATUS_OFF: the player's Discord
     * status is off in settings, so no friend's game can see the world and they need the link too.
     */
    public enum InviteResult {
        NOTIFIED, NOT_PLAYING, NO_CHAINLINK, LOOKS_OFFLINE, STATUS_OFF, NEED_NAME, NOT_HOSTING, NOT_FOUND, FAILED;

        /** Whether the friend is on the whitelist now. */
        public boolean allowed() {
            return this == NOTIFIED || needsLink();
        }

        /** Whitelisted, but maybe no pop-up right now: the host should send them the join link. */
        public boolean needsLink() {
            return this == NOT_PLAYING || this == NO_CHAINLINK || this == LOOKS_OFFLINE || this == STATUS_OFF;
        }
    }

    /**
     * Whitelists the friend. That alone makes the "is hosting" pop-up appear in their game, because the status we
     * publish says who is allowed. Nothing is sent as a Discord message.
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
            done.accept(reach(discordId)); // the next tick publishes the new list of allowed players
        }));
    }

    private InviteResult reach(long discordId) {
        if (!ChainLinkSettings.discordStatus()) return InviteResult.STATUS_OFF;
        Optional<FriendView.Friend> f = friend(discordId);
        if (f.isPresent() && f.get().hasChainLink()) return InviteResult.NOTIFIED;
        if (f.isPresent() && !f.get().online()) return InviteResult.LOOKS_OFFLINE;
        boolean uses = seenWithChainLink.contains(discordId) || f.isPresent() && f.get().link() == FriendView.Link.FRIEND;
        return uses ? InviteResult.NOT_PLAYING : InviteResult.NO_CHAINLINK;
    }

    /**
     * The party id to publish while hosting: the address, sealed for the allowed friends who pressed Join just now, or
     * else who is allowed. When the whitelist is too long to fit, friends who are running Chain Link now go first.
     */
    private String hostParty(JoinAddress address) {
        java.util.UUID me = Minecraft.getInstance().getUser().getProfileId();
        List<HostSafety.Allowed> allowed = new ArrayList<>(HostSafety.allowed());
        allowed.removeIf(a -> a.id().equals(me));
        Optional<java.util.UUID> world = SharedWorld.world();
        if (allowed.size() + (world.isPresent() ? 1 : 0) > HostBeacon.CAPACITY) {
            java.util.Set<String> playing = new java.util.HashSet<>();
            for (FriendView.Friend f : cachedAll) {
                if (f.hasChainLink()) f.minecraftName().map(SafetyCheck::nameKey).ifPresent(playing::add);
            }
            allowed.sort(java.util.Comparator.comparing(a -> !playing.contains(SafetyCheck.nameKey(a.name()))));
        }
        List<java.util.UUID> ids = new ArrayList<>();
        world.ifPresent(ids::add); // see HostBeacon.isWorld
        allowed.forEach(a -> ids.add(a.id()));
        return desk.partyId(allowedAsking(allowed), address, ids, System.currentTimeMillis());
    }

    /**
     * The keys of friends asking to join who are on the whitelist. Discord vouches for the Discord account a status
     * belongs to, so a friend can't claim a Minecraft name that was allowed for a different Discord friend.
     */
    private List<String> allowedAsking(List<HostSafety.Allowed> allowed) {
        List<String> keys = new ArrayList<>();
        for (FriendView.Friend f : cachedAll) {
            Optional<HostBeacon.Ask> ask = HostBeacon.Ask.parse(parties.get(f.discordId())).filter(a -> a.isFor(desk.session()));
            if (ask.isEmpty() || f.minecraftName().isEmpty()) continue;
            String name = SafetyCheck.nameKey(f.minecraftName().get());
            if (allowed.stream().noneMatch(a -> SafetyCheck.nameKey(a.name()).equals(name))) continue;
            boolean someoneElse = dev.chainlink.host.WorldAllowLists.saved(Minecraft.getInstance().getSingleplayerServer()).stream()
                    .anyMatch(p -> SafetyCheck.nameKey(p.name()).equals(name) && p.discordId() != 0 && p.discordId() != f.discordId());
            if (!someoneElse) keys.add(ask.get().guestKey());
        }
        return keys;
    }

    // ---- friends' worlds ----

    /** Notices friends' worlds opening and closing, and shows the pop-ups. */
    private void updateWorlds() {
        if (!refreshFriends()) return;
        OpenWorlds.News news = worlds.update(seenHosts, System.currentTimeMillis());
        if (news.opened().isEmpty() && news.closed().isEmpty()) return;
        cachedAt = 0;
        if (!ChainLinkSettings.hostingPopups()) return;
        for (long id : news.opened()) {
            if (!inWorldOf(id)) dev.chainlink.ui.OreToast.hosting(id, displayName(id).orElseGet(() -> Component.translatable("chainlink.friend.unknown").getString()));
        }
        for (long id : news.closed()) {
            Optional<FriendView.Friend> host = friend(id);
            // Still hosting means they took us off the whitelist: the world just leaves the lists.
            if (host.isEmpty() || host.get().where().orElse(null) == Presence.Where.HOSTING) continue;
            dev.chainlink.ui.OreToast.closed(host.get().displayName(), host.get().minecraftName());
        }
    }

    /** What a friend's status says about a world we could join. */
    private static OpenWorlds.Seen seen(Optional<Presence.Where> where, String party) {
        if (where.isEmpty()) return OpenWorlds.Seen.UNKNOWN; // offline, or their Chain Link lost Discord for a moment
        if (where.get() != Presence.Where.HOSTING) return OpenWorlds.Seen.NOT_OPEN;
        if (HostBeacon.Answer.parse(party).isPresent() || HostBeacon.Ask.parse(party).isPresent()) return OpenWorlds.Seen.BUSY;
        java.util.UUID me = Minecraft.getInstance().getUser().getProfileId();
        return HostBeacon.parse(party).filter(b -> b.allows(me)).map(OpenWorlds.Seen::open).orElse(OpenWorlds.Seen.NOT_OPEN);
    }

    /** Whether we're playing in this friend's world now, however we got there. Matched by Minecraft name. */
    private boolean inWorldOf(long hostId) {
        return inWorldOf(minecraftName(hostId));
    }

    private static boolean inWorldOf(Optional<String> host) {
        Minecraft mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        if (mc.level == null || mc.isLocalServer() || connection == null) return false;
        return host.isPresent() && connection.getOnlinePlayers().stream()
                .anyMatch(p -> p.getProfile().getName().equalsIgnoreCase(host.get()));
    }

    /** A friend's world we're allowed to join now. */
    public record OpenWorld(long hostId, String hostName, int players) {}

    /** Players in a friend's open world, from their Discord party, or 0 when unknown. */
    public int players(long friendId) {
        return hostPlayers.getOrDefault(friendId, 0);
    }

    /** Friends' worlds we can join, newest first. Leaves out the one we're in. */
    public List<OpenWorld> openWorlds() {
        if (!ready()) return List.of();
        List<OpenWorld> out = new ArrayList<>();
        for (long id : worlds.hosts()) {
            if (inWorldOf(id)) continue;
            out.add(new OpenWorld(id, displayName(id).orElseGet(() -> Component.translatable("chainlink.friend.unknown").getString()), players(id)));
        }
        return out;
    }

    /** A friend who has this shared world open to us now, leaving out openings we already know are over. */
    public Optional<Long> hostOf(java.util.UUID world, java.util.Set<String> over) {
        if (!ready()) return Optional.empty();
        return worlds.hosts().stream().filter(id -> worlds.from(id)
                .filter(b -> b.isWorld(world) && !over.contains(b.session())).isPresent()).findFirst();
    }

    /** The openings of this shared world that friends' statuses show now. */
    public java.util.Set<String> openingsOf(java.util.UUID world) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (long id : worlds.hosts()) {
            worlds.from(id).filter(b -> b.isWorld(world)).ifPresent(b -> out.add(b.session()));
        }
        return out;
    }

    // ---- versions of shared worlds ----

    /** Tells friends which versions of shared worlds are here, or null when there's nothing to tell. */
    private String versionsParty() {
        if (versionsRefused) return null;
        java.util.UUID me = Minecraft.getInstance().getUser().getProfileId();
        return VersionBeacon.encode(versionSalt, LastPlayed.all().stream()
                .filter(w -> w.members().keySet().stream().anyMatch(id -> !id.equals(me)))
                .map(w -> new VersionBeacon.Played(w.version(), w.at())).toList()).orElse(null);
    }

    /** A friend who's online and has a version of a shared world that we don't, and when it was played. */
    public record Elsewhere(long friend, String name, java.time.Instant at) {}

    /**
     * The friend with the latest version that isn't among ours. Empty doesn't mean that ours is the newest: friends who
     * are offline, hosting something else or on an older Chain Link don't say what they have.
     */
    public Optional<Elsewhere> versionElsewhere(java.util.UUID world, List<WorldVersion> ours) {
        if (!refreshFriends()) return Optional.empty();
        List<Elsewhere> found = new ArrayList<>();
        for (FriendView.Friend f : cachedAll) {
            VersionBeacon.parse(parties.get(f.discordId())).flatMap(b -> b.unknown(world, ours))
                    .ifPresent(at -> found.add(new Elsewhere(f.discordId(), f.displayName(), at)));
        }
        return found.stream().max(java.util.Comparator.comparing(Elsewhere::at));
    }

    /** Asks a friend's game to open this shared world. Lasts a few seconds, so call it again while still waiting. */
    public void askToOpen(long friend, java.util.UUID world) {
        VersionBeacon.parse(parties.get(friend)).ifPresent(b -> openRequest = VersionBeacon.request(b.salt(), world));
        if (openRequest != null) openRequestUntil = System.currentTimeMillis() + OPEN_REQUEST_MS;
    }

    /** A friend who would like our version of a shared world. */
    public record Asker(long id, String name, String minecraftName) {}

    /** The friends asking us to open this shared world. The caller checks that they share it. */
    public List<Asker> askingFor(java.util.UUID world) {
        if (!refreshFriends()) return List.of();
        String request = VersionBeacon.request(versionSalt, world);
        return cachedAll.stream().filter(f -> f.minecraftName().isPresent() && request.equals(parties.get(f.discordId())))
                .map(f -> new Asker(f.discordId(), f.displayName(), f.minecraftName().get())).toList();
    }

    /** Whether we pressed Join and the host's game hasn't answered yet. */
    public boolean waitingForAnswer() {
        return asking != null;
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

    /** Asks a friend's game to let us into their open world, then joins: the Join button on the pop-up, the friends list and the worlds list. */
    public void join(long hostId) {
        Optional<HostBeacon> world = worlds.from(hostId);
        if (world.isEmpty()) {
            toast("chainlink.join.gone");
            return;
        }
        if (!ChainLinkSettings.discordStatus()) {
            toast("chainlink.join.status_off"); // asking goes through our own status
            return;
        }
        String session = world.get().session();
        if (asking != null && asking.hostId() == hostId && asking.session().equals(session)) return; // already waiting
        asking = new Asking(hostId, session, new JoinKeys(), System.currentTimeMillis());
        dev.chainlink.ui.OreToast.info(Component.translatable("chainlink.join.asking.title", displayName(hostId).orElse("your friend")),
                Component.translatable("chainlink.join.asking.body"));
    }

    /** Joins once the host's game has answered, or gives up. */
    private void checkAnswer() {
        if (asking == null) return;
        Asking a = asking;
        Optional<JoinAddress> address = HostBeacon.Answer.parse(parties.get(a.hostId()))
                .filter(answer -> answer.session().equals(a.session())).flatMap(answer -> answer.read(a.keys()));
        if (address.isPresent()) {
            asking = null;
            if (!inWorldOf(a.hostId())) joinBySecret(address.get().serverAddress(), displayName(a.hostId()));
        } else if (worlds.from(a.hostId()).filter(w -> w.session().equals(a.session())).isEmpty()) {
            asking = null;
            toast("chainlink.join.gone");
        } else if (System.currentTimeMillis() - a.since() >= ASK_TIMEOUT_MS) {
            asking = null;
            toast("chainlink.join.no_answer");
        }
    }

    // ---- joining ----

    /** Joins the world behind a join secret: checks the player's mods, then asks first if they are in a world now. */
    public static void joinBySecret(String secret, Optional<String> hostName) {
        Optional<JoinAddress> address = JoinAddress.parse(secret);
        if (address.isEmpty()) {
            LOG.warn("Ignored a join request with an invalid address");
            toast("chainlink.invite.bad_address");
            return;
        }
        String title = Component.translatable("chainlink.mp.world",
                hostName.orElseGet(() -> Component.translatable("chainlink.friend.unknown").getString())).getString();
        JoinCheck.run(address.get(), title, () -> joinChecked(address.get(), title));
    }

    /** The player's mods are fine for this world, or they chose to join anyway. */
    private static void joinChecked(JoinAddress address, String title) {
        Minecraft mc = Minecraft.getInstance();
        Runnable connect = () -> connect(address, title);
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
