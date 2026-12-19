package dev.chainlink.discord;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Stage 2 test: sign in with the Discord Social SDK and read the friends list, all from the client thread.
 *
 * <p>Privacy and safety rules followed here:
 * <ul>
 *   <li>The access token lives only in local variables during the callback chain and is freed from native
 *       memory right away. The refresh token is kept only in the OS password store ({@link TokenStore}),
 *       never in a file of ours. Neither is ever logged or shown.</li>
 *   <li>Friend names are kept in memory for the test screen only. They are not logged or sent to chat,
 *       because Minecraft writes chat to latest.log.</li>
 *   <li>Every native call is wrapped so a Java-side failure can't crash the game.</li>
 * </ul>
 */
public final class DiscordSession {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/discord");
    /** Chain Link's Discord application id. Public, not a secret. */
    public static final long APPLICATION_ID = 1583472745709183179L;
    private static final String LIB_NAME = "discord_partner_sdk";
    private static final Pattern SECRETISH = Pattern.compile("[A-Za-z0-9._~+/=-]{24,}");

    public record Friend(String name, String username, int status) {
        public boolean online() {
            return status != DiscordNative.USER_STATUS_OFFLINE && status != DiscordNative.USER_STATUS_INVISIBLE;
        }
    }

    public enum Phase { NOT_STARTED, LOADING, WAITING_FOR_APPROVAL, EXCHANGING, CONNECTING, READY, FAILED }

    private static DiscordSession instance;
    private final TokenStore tokenStore = new TokenStore(APPLICATION_ID);
    private boolean autoStartTried;
    private boolean silent;

    private DiscordNative lib;
    private Memory client;
    private volatile Phase phase = Phase.NOT_STARTED;
    private volatile String detail = "";
    private volatile String selfName = "";
    private volatile List<Friend> friends = List.of();
    private Consumer<DiscordSession> onChange = s -> {};

    // Strong references: JNA callbacks must not be garbage-collected while the SDK holds them.
    private final List<Object> keepAlive = new ArrayList<>();
    private static final DiscordNative.FreeFn NO_FREE = userData -> {};

    public static synchronized DiscordSession get() {
        if (instance == null) instance = new DiscordSession();
        return instance;
    }

    public Phase phase() { return phase; }
    public String detail() { return detail; }
    public String selfName() { return selfName; }
    public List<Friend> friends() { return friends; }
    public void setOnChange(Consumer<DiscordSession> listener) { onChange = listener == null ? s -> {} : listener; }

    /** Call every client tick. Cheap when nothing is running. */
    public void tick() {
        if (lib == null) return;
        try {
            lib.Discord_RunCallbacks();
        } catch (Throwable t) {
            fail("Discord callbacks failed: " + t.getClass().getSimpleName(), t);
        }
    }

    /** Starts (or restarts) sign-in because the player asked: may show Discord's approval prompt. */
    public void start() {
        silent = false;
        begin();
    }

    private void begin() {
        if (phase == Phase.LOADING || phase == Phase.WAITING_FOR_APPROVAL || phase == Phase.EXCHANGING
                || phase == Phase.CONNECTING) {
            return;
        }
        try {
            set(Phase.LOADING, "Loading the Discord SDK…");
            if (lib == null) lib = load();
            if (client == null) {
                client = Handles.newHandle();
                lib.Discord_Client_Init(client);
                lib.Discord_Client_SetApplicationId(client, APPLICATION_ID);
                addLogCallback();
                addStatusCallback();
                Social.get().attach(lib, client); // before Connect, so a join from a Discord invite isn't missed
            } else if (lib.Discord_Client_GetStatus(client) == DiscordNative.STATUS_READY) {
                readFriends();
                return;
            }
            Optional<String> saved = tokenStore.load();
            if (saved.isPresent()) refresh(saved.get());
            else authorize();
        } catch (Throwable t) {
            fail(describeLoadError(t), t);
        }
    }

    /**
     * At game start: reconnect silently if a sign-in is saved. Never prompts. Does nothing when there is no
     * saved sign-in or the SDK library isn't installed.
     */
    public void startSilentlyIfSignedIn() {
        if (autoStartTried) return;
        autoStartTried = true;
        try {
            if (tokenStore.load().isEmpty()) return;
            silent = true;
            begin();
        } catch (Throwable t) {
            fail(describeLoadError(t), t);
        }
    }

    /** Forgets the saved sign-in and disconnects. */
    public void signOut() {
        tokenStore.delete();
        try {
            if (lib != null && client != null) lib.Discord_Client_Disconnect(client);
        } catch (Throwable t) {
            LOG.debug("Disconnect failed", t);
        }
        friends = List.of();
        selfName = "";
        set(Phase.NOT_STARTED, "Signed out. Your saved Discord sign-in was removed.");
    }

    public boolean hasSavedSignIn() {
        return tokenStore.load().isPresent();
    }

    // ---- loading ----

    private static DiscordNative load() {
        Path gameDir = Minecraft.getInstance().gameDirectory.toPath();
        Path natives = gameDir.resolve("chainlink").resolve("natives");
        unpackBundledLibrary(natives);
        if (Files.isDirectory(natives)) NativeLibrary.addSearchPath(LIB_NAME, natives.toAbsolutePath().toString());
        String override = System.getProperty("chainlink.discordSdkDir");
        if (override != null && !override.isBlank()) NativeLibrary.addSearchPath(LIB_NAME, override);
        return Native.load(LIB_NAME, DiscordNative.class);
    }

    /**
     * Copies Discord's library, bundled in release jars (Discord's terms: shipped as part of the app), into the
     * natives folder, since the system can only load it from a file. Skipped when a copy is already there (one the
     * player put there wins), on systems without a bundled library, and in builds without one.
     */
    private static void unpackBundledLibrary(Path natives) {
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String resource, file;
            if (os.contains("win")) {
                resource = "/chainlink/natives/windows-x64/discord_partner_sdk.dll";
                file = "discord_partner_sdk.dll";
            } else if (os.contains("mac")) {
                resource = "/chainlink/natives/macos/libdiscord_partner_sdk.dylib";
                file = "libdiscord_partner_sdk.dylib";
            } else {
                return;
            }
            Path target = natives.resolve(file);
            if (Files.exists(target)) return;
            try (var in = DiscordSession.class.getResourceAsStream(resource)) {
                if (in == null) return;
                Files.createDirectories(natives);
                Path tmp = natives.resolve(file + ".part");
                Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                LOG.info("Unpacked Discord's library for Chain Link");
            }
        } catch (Throwable t) {
            LOG.warn("Couldn't unpack Discord's library (Discord features stay off): {}", t.toString());
        }
    }

    private static String describeLoadError(Throwable t) {
        if (t instanceof UnsatisfiedLinkError) {
            return "Couldn't load Discord's library (discord_partner_sdk). Put it in <instance>/minecraft/chainlink/natives/.";
        }
        if (t instanceof NoClassDefFoundError) return "JNA isn't available to mods in this setup.";
        return "Discord SDK error: " + t.getClass().getSimpleName();
    }

    // ---- callbacks we register once ----

    private void addLogCallback() {
        DiscordNative.LogCallback cb = (message, severity, userData) -> {
            String text;
            try {
                text = Handles.take(lib, message);
            } catch (Throwable t) {
                return;
            }
            // SDK logs can include request details; redact anything that looks like a token or id before logging.
            String safe = SECRETISH.matcher(text).replaceAll("[redacted]");
            if (safe.length() > 300) safe = safe.substring(0, 300) + "…";
            if (severity >= DiscordNative.LOG_ERROR) LOG.warn("Discord SDK: {}", safe);
            else LOG.debug("Discord SDK: {}", safe);
        };
        keepAlive.add(cb);
        lib.Discord_Client_AddLogCallback(client, cb, NO_FREE, Pointer.NULL, DiscordNative.LOG_WARNING);
    }

    private void addStatusCallback() {
        DiscordNative.StatusChangedCallback cb = (status, error, errorDetail, userData) -> {
            try {
                if (status == DiscordNative.STATUS_READY) {
                    readFriends();
                } else if (status == DiscordNative.STATUS_DISCONNECTED && error != 0) {
                    DiscordNative.DString s = new DiscordNative.DString();
                    lib.Discord_Client_ErrorToString(error, s);
                    s.read();
                    fail("Disconnected from Discord: " + Handles.take(lib, s) + " (" + errorDetail + ")", null);
                } else if (phase != Phase.READY && phase != Phase.FAILED) {
                    DiscordNative.DString s = new DiscordNative.DString();
                    lib.Discord_Client_StatusToString(status, s);
                    s.read();
                    set(Phase.CONNECTING, "Discord: " + Handles.take(lib, s));
                }
            } catch (Throwable t) {
                fail("Status callback failed", t);
            }
        };
        keepAlive.add(cb);
        lib.Discord_Client_SetStatusChangedCallback(client, cb, NO_FREE, Pointer.NULL);
    }

    // ---- sign-in chain: Authorize -> GetToken -> UpdateToken -> Connect ----

    private void authorize() {
        Memory verifier = Handles.newHandle();
        lib.Discord_Client_CreateAuthorizationCodeVerifier(client, verifier);
        Memory challenge = Handles.newHandle();
        lib.Discord_AuthorizationCodeVerifier_Challenge(verifier, challenge);
        DiscordNative.DString verifierOut = new DiscordNative.DString();
        lib.Discord_AuthorizationCodeVerifier_Verifier(verifier, verifierOut);
        verifierOut.read();
        String verifierText = Handles.take(lib, verifierOut);

        DiscordNative.DString scopesOut = new DiscordNative.DString();
        lib.Discord_Client_GetDefaultPresenceScopes(scopesOut);
        scopesOut.read();
        String scopes = Handles.take(lib, scopesOut);

        Memory args = Handles.newHandle();
        lib.Discord_AuthorizationArgs_Init(args);
        lib.Discord_AuthorizationArgs_SetClientId(args, APPLICATION_ID);
        lib.Discord_AuthorizationArgs_SetScopes(args, Handles.in(scopes));
        lib.Discord_AuthorizationArgs_SetCodeChallenge(args, challenge);

        DiscordNative.AuthorizationCallback cb = (result, code, redirectUri, userData) -> {
            String codeText = "";
            String redirect = "";
            try {
                codeText = Handles.take(lib, code);
                redirect = Handles.take(lib, redirectUri);
                String error = resultError(result);
                if (error != null) {
                    fail("Sign-in was cancelled or failed: " + error, null);
                    return;
                }
                exchange(codeText, verifierText, redirect);
            } catch (Throwable t) {
                fail("Sign-in callback failed", t);
            } finally {
                codeText = null;
            }
        };
        keepAlive.add(cb);
        set(Phase.WAITING_FOR_APPROVAL, "Approve Chain Link in Discord (or in your browser if Discord is closed).");
        lib.Discord_Client_Authorize(client, args, cb, NO_FREE, Pointer.NULL);
        lib.Discord_AuthorizationArgs_Drop(args);
        lib.Discord_AuthorizationCodeChallenge_Drop(challenge);
        lib.Discord_AuthorizationCodeVerifier_Drop(verifier);
    }

    private void exchange(String code, String verifier, String redirectUri) {
        set(Phase.EXCHANGING, "Finishing sign-in…");
        DiscordNative.TokenExchangeCallback cb = tokenCallback(false);
        keepAlive.add(cb);
        lib.Discord_Client_GetToken(client, APPLICATION_ID, Handles.in(code), Handles.in(verifier),
                Handles.in(redirectUri), cb, NO_FREE, Pointer.NULL);
    }

    /** Uses a saved refresh token to get a fresh access token without asking the player. */
    private void refresh(String refreshToken) {
        set(Phase.CONNECTING, "Reconnecting with your saved sign-in…");
        DiscordNative.TokenExchangeCallback cb = tokenCallback(true);
        keepAlive.add(cb);
        lib.Discord_Client_RefreshToken(client, APPLICATION_ID, Handles.in(refreshToken), cb, NO_FREE, Pointer.NULL);
    }

    /**
     * Handles a token response: saves the new refresh token (Discord rotates it on every use) to the OS
     * password store and connects with the access token.
     */
    private DiscordNative.TokenExchangeCallback tokenCallback(boolean isSilentRefresh) {
        return (result, accessToken, refreshToken, tokenType, expiresIn, scopes, userData) -> {
            String access = null;
            String refresh = null;
            try {
                access = Handles.take(lib, accessToken);
                refresh = Handles.take(lib, refreshToken);
                Handles.take(lib, scopes);
                String error = resultError(result);
                if (error != null) {
                    if (isSilentRefresh) {
                        // Saved sign-in expired or was revoked in Discord: forget it.
                        tokenStore.delete();
                        if (silent) {
                            // At game start: never pop up an approval prompt by surprise.
                            set(Phase.NOT_STARTED, "Your saved Discord sign-in expired. Sign in again to see friends.");
                        } else {
                            authorize();
                        }
                        return;
                    }
                    fail("Token exchange failed: " + error, null);
                    return;
                }
                if (!refresh.isEmpty() && !tokenStore.save(refresh) && TokenStore.supported()) {
                    LOG.warn("Discord sign-in works but couldn't be saved; you'll be asked again next launch");
                }
                useToken(access);
            } catch (Throwable t) {
                fail("Token callback failed", t);
            } finally {
                access = null;
                refresh = null;
            }
        };
    }

    private void useToken(String accessToken) {
        DiscordNative.UpdateTokenCallback cb = (result, userData) -> {
            try {
                String error = resultError(result);
                if (error != null) {
                    fail("Discord rejected the sign-in: " + error, null);
                    return;
                }
                set(Phase.CONNECTING, "Connecting to Discord…");
                lib.Discord_Client_Connect(client);
            } catch (Throwable t) {
                fail("Connect failed", t);
            }
        };
        keepAlive.add(cb);
        lib.Discord_Client_UpdateToken(client, DiscordNative.TOKEN_TYPE_BEARER, Handles.in(accessToken), cb, NO_FREE, Pointer.NULL);
    }

    /** Null when successful, else the SDK's error text. Always drops the result. */
    private String resultError(Pointer result) {
        if (result == null) return "no result";
        try {
            if (lib.Discord_ClientResult_Successful(result) != 0) return null;
            DiscordNative.DString s = new DiscordNative.DString();
            lib.Discord_ClientResult_Error(result, s);
            s.read();
            String text = Handles.take(lib, s);
            return SECRETISH.matcher(text).replaceAll("[redacted]");
        } finally {
            lib.Discord_ClientResult_Drop(result);
        }
    }

    // ---- friends ----

    private void readFriends() {
        String me = "";
        Memory self = Handles.newHandle();
        if (lib.Discord_Client_GetCurrentUserV2(client, self) != 0) {
            me = displayName(self);
            lib.Discord_UserHandle_Drop(self);
        }
        DiscordNative.HandleSpan span = new DiscordNative.HandleSpan();
        lib.Discord_Client_GetRelationships(client, span);
        span.read();
        List<Friend> list = new ArrayList<>();
        long n = span.size.longValue();
        try {
            for (long i = 0; i < n; i++) {
                Memory rel = Handles.copyElement(span.ptr, i);
                try {
                    if (lib.Discord_RelationshipHandle_DiscordRelationshipType(rel) != DiscordNative.RELATIONSHIP_FRIEND) continue;
                    Memory user = Handles.newHandle();
                    if (lib.Discord_RelationshipHandle_User(rel, user) != 0) {
                        try {
                            list.add(new Friend(displayName(user), username(user), lib.Discord_UserHandle_Status(user)));
                        } finally {
                            lib.Discord_UserHandle_Drop(user);
                        }
                    }
                } finally {
                    lib.Discord_RelationshipHandle_Drop(rel);
                }
            }
        } finally {
            if (span.ptr != null) lib.Discord_Free(span.ptr);
        }
        list.sort(Comparator.comparing((Friend f) -> !f.online()).thenComparing(f -> f.name().toLowerCase(Locale.ROOT)));
        friends = List.copyOf(list);
        selfName = me;
        long online = list.stream().filter(Friend::online).count();
        set(Phase.READY, "Signed in. " + list.size() + " friends, " + online + " online.");
        Social.get().onReady(lib, client);
        LOG.info("Discord test signed in: {} friends, {} online", list.size(), online); // counts only, no names
    }

    private String displayName(Memory user) {
        DiscordNative.DString s = new DiscordNative.DString();
        lib.Discord_UserHandle_DisplayName(user, s);
        s.read();
        return Handles.take(lib, s);
    }

    private String username(Memory user) {
        DiscordNative.DString s = new DiscordNative.DString();
        lib.Discord_UserHandle_Username(user, s);
        s.read();
        return Handles.take(lib, s);
    }

    // ---- state ----

    private void set(Phase p, String text) {
        phase = p;
        detail = text;
        try {
            onChange.accept(this);
        } catch (Throwable ignored) {
        }
    }

    private void fail(String message, Throwable t) {
        if (t != null) LOG.warn("Discord test: {}", message, t); else LOG.warn("Discord test: {}", message);
        set(Phase.FAILED, message);
    }
}
