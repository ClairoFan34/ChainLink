package dev.chainlink.discord;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import dev.chainlink.core.net.Backoff;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The connection to Discord: signing in with the Discord Social SDK, staying connected, and signing out, all from the
 * client thread. {@link Social} does the rest (friends, status, invites) once this says it's ready.
 *
 * <p>Only one sign-in runs at a time. When the connection drops, Chain Link tries again by itself, waiting longer each
 * time ({@link Backoff}), and never shows Discord's approval prompt unless the player clicked something.
 *
 * <p>Privacy and safety rules followed here:
 * <ul>
 *   <li>The access token lives only in local variables during the callback chain and is freed from native
 *       memory right away. The refresh token is kept only in the OS password store ({@link TokenStore}),
 *       never in a file of ours. Neither is ever logged or shown.</li>
 *   <li>Names are not logged or sent to chat, because Minecraft writes chat to latest.log.</li>
 *   <li>Every native call is wrapped so a Java-side failure can't crash the game.</li>
 * </ul>
 */
public final class DiscordSession {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/discord");
    /** Chain Link's Discord application id. Public, not a secret. */
    public static final long APPLICATION_ID = 1583472745709183179L;
    private static final String LIB_NAME = "discord_partner_sdk";
    private static final Pattern SECRETISH = Pattern.compile("[A-Za-z0-9._~+/=-]{24,}");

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

    /** Goes up with every sign-in and sign-out, so an answer that belongs to an earlier one is ignored. */
    private int attempt;
    /** Whether the SDK's connection is up. Discord can report "ready" more than once for the same connection. */
    private boolean live;
    private long liveSince;
    /** Whether the SDK has been given a sign-in since the player last signed out. */
    private boolean hasToken;
    private final Backoff backoff = new Backoff();
    /** When to try again after losing the connection, or 0. */
    private long retryAt;

    // Strong references: JNA callbacks must not be garbage-collected while the SDK holds them.
    private final List<Object> keepAlive = new ArrayList<>();
    private static final DiscordNative.FreeFn NO_FREE = userData -> {};

    public static synchronized DiscordSession get() {
        if (instance == null) instance = new DiscordSession();
        return instance;
    }

    public Phase phase() { return phase; }
    /** What's happening, for the player, with the time to the next try when there is one. */
    public String detail() {
        if (phase != Phase.FAILED || retryAt == 0) return detail;
        long seconds = Math.max(1, (retryAt - System.currentTimeMillis() + 999) / 1000);
        return detail + " " + text("retry_in", seconds);
    }
    public String selfName() { return selfName; }

    /** Call every client tick. Cheap when nothing is running. */
    public void tick() {
        if (lib == null) return;
        try {
            lib.Discord_RunCallbacks();
        } catch (Throwable t) {
            fail(text("error", t.getClass().getSimpleName()), t);
        }
        if (retryAt != 0 && phase == Phase.FAILED && System.currentTimeMillis() >= retryAt) {
            retryAt = 0;
            silent = true;
            begin();
        }
    }

    /** Starts (or restarts) sign-in because the player asked: may show Discord's approval prompt. */
    public void start() {
        silent = false;
        retryAt = 0;
        backoff.reset();
        begin();
    }

    private void begin() {
        if (phase == Phase.LOADING || phase == Phase.WAITING_FOR_APPROVAL || phase == Phase.EXCHANGING
                || phase == Phase.CONNECTING) {
            return;
        }
        try {
            attempt++;
            set(Phase.LOADING, text("loading"));
            if (lib == null) lib = load();
            if (client == null) {
                client = Handles.newHandle();
                lib.Discord_Client_Init(client);
                lib.Discord_Client_SetApplicationId(client, APPLICATION_ID);
                addLogCallback();
                addStatusCallback();
                Social.get().attach(lib, client); // before Connect, so a join from a Discord invite isn't missed
            } else {
                int status = lib.Discord_Client_GetStatus(client);
                if (status == DiscordNative.STATUS_READY) {
                    connected();
                    return;
                }
                if (connecting(status)) { // the SDK is already on it: a second Connect would only get in the way
                    set(Phase.CONNECTING, text("connecting"));
                    return;
                }
            }
            Optional<String> saved = tokenStore.load();
            if (saved.isPresent()) refresh(saved.get());
            else if (silent && hasToken) { // it couldn't be saved, but this connection's sign-in may still be good
                set(Phase.CONNECTING, text("connecting"));
                lib.Discord_Client_Connect(client);
            } else if (silent) set(Phase.NOT_STARTED, text("expired"));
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
        attempt++;
        retryAt = 0;
        live = false;
        hasToken = false;
        set(Phase.NOT_STARTED, text("signed_out_detail")); // first, so the disconnect below isn't taken for a lost connection
        try {
            if (lib != null && client != null) lib.Discord_Client_Disconnect(client);
        } catch (Throwable t) {
            LOG.debug("Disconnect failed", t);
        }
        selfName = "";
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
            return text("no_library");
        }
        if (t instanceof NoClassDefFoundError) return text("no_jna");
        return text("error", t.getClass().getSimpleName());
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
                if (phase == Phase.NOT_STARTED) return; // signed out: whatever the old connection does is over
                if (status == DiscordNative.STATUS_READY) {
                    connected();
                    return;
                }
                if (live) backoff.connectionLasted(System.currentTimeMillis() - liveSince);
                live = false;
                if (status == DiscordNative.STATUS_DISCONNECTED) {
                    // While a sign-in is being approved or exchanged there's no connection to lose yet.
                    if (phase != Phase.READY && phase != Phase.CONNECTING) return;
                    DiscordNative.DString s = new DiscordNative.DString();
                    lib.Discord_Client_ErrorToString(error, s);
                    s.read();
                    LOG.info("Disconnected from Discord: {} ({})", Handles.take(lib, s), errorDetail);
                    lost(text("lost"));
                } else if (connecting(status) && phase == Phase.FAILED) {
                    set(Phase.CONNECTING, text("connecting"));
                }
                // Anything else is the SDK moving along, or reconnecting by itself while the phase stays READY.
            } catch (Throwable t) {
                fail(text("error", t.getClass().getSimpleName()), t);
            }
        };
        keepAlive.add(cb);
        lib.Discord_Client_SetStatusChangedCallback(client, cb, NO_FREE, Pointer.NULL);
    }

    private static boolean connecting(int status) {
        return status == DiscordNative.STATUS_CONNECTING || status == DiscordNative.STATUS_CONNECTED
                || status == DiscordNative.STATUS_RECONNECTING || status == DiscordNative.STATUS_HTTP_WAIT;
    }

    /** The connection is up. Does its work once per connection, however often Discord says so. */
    private void connected() {
        if (live && phase == Phase.READY) return;
        live = true;
        liveSince = System.currentTimeMillis();
        retryAt = 0;
        Memory self = Handles.newHandle();
        if (lib.Discord_Client_GetCurrentUserV2(client, self) != 0) {
            try {
                selfName = displayName(self);
            } finally {
                lib.Discord_UserHandle_Drop(self);
            }
        }
        set(Phase.READY, "");
        Social.get().onReady(lib, client);
        LOG.info("Connected to Discord");
    }

    /** The connection dropped or couldn't be made, but the sign-in is still good: try again in a while. */
    private void lost(String message) {
        live = false;
        long delay = backoff.nextDelayMs();
        retryAt = System.currentTimeMillis() + delay;
        LOG.info("No connection to Discord; trying again in {} s", delay / 1000);
        set(Phase.FAILED, message);
    }

    // ---- sign-in chain: Authorize -> GetToken -> UpdateToken -> Connect ----

    private void authorize() {
        int mine = attempt;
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
                if (mine != attempt) return;
                if (error != null) {
                    fail(text("sign_in_failed", error), null);
                    return;
                }
                exchange(codeText, verifierText, redirect);
            } catch (Throwable t) {
                fail(text("error", t.getClass().getSimpleName()), t);
            } finally {
                codeText = null;
            }
        };
        keepAlive.add(cb);
        set(Phase.WAITING_FOR_APPROVAL, text("approve"));
        lib.Discord_Client_Authorize(client, args, cb, NO_FREE, Pointer.NULL);
        lib.Discord_AuthorizationArgs_Drop(args);
        lib.Discord_AuthorizationCodeChallenge_Drop(challenge);
        lib.Discord_AuthorizationCodeVerifier_Drop(verifier);
    }

    private void exchange(String code, String verifier, String redirectUri) {
        set(Phase.EXCHANGING, text("finishing"));
        DiscordNative.TokenExchangeCallback cb = tokenCallback(false);
        keepAlive.add(cb);
        lib.Discord_Client_GetToken(client, APPLICATION_ID, Handles.in(code), Handles.in(verifier),
                Handles.in(redirectUri), cb, NO_FREE, Pointer.NULL);
    }

    /** Uses a saved refresh token to get a fresh access token without asking the player. */
    private void refresh(String refreshToken) {
        set(Phase.CONNECTING, text("connecting"));
        DiscordNative.TokenExchangeCallback cb = tokenCallback(true);
        keepAlive.add(cb);
        lib.Discord_Client_RefreshToken(client, APPLICATION_ID, Handles.in(refreshToken), cb, NO_FREE, Pointer.NULL);
    }

    /**
     * Handles a token response: saves the new refresh token (Discord rotates it on every use) to the OS
     * password store and connects with the access token.
     */
    private DiscordNative.TokenExchangeCallback tokenCallback(boolean isSilentRefresh) {
        int mine = attempt;
        return (result, accessToken, refreshToken, tokenType, expiresIn, scopes, userData) -> {
            String access = null;
            String refresh = null;
            try {
                access = Handles.take(lib, accessToken);
                refresh = Handles.take(lib, refreshToken);
                Handles.take(lib, scopes);
                boolean temporary = temporary(result);
                String error = resultError(result);
                if (mine != attempt) return; // signed out, or signing in again, since this was asked
                if (error != null) {
                    if (temporary && isSilentRefresh) {
                        lost(text("unreachable")); // e.g. no internet: the saved sign-in is still good, so keep it
                        return;
                    }
                    if (isSilentRefresh) {
                        // Saved sign-in expired or was revoked in Discord: forget it.
                        tokenStore.delete();
                        if (silent) {
                            // At game start: never pop up an approval prompt by surprise.
                            set(Phase.NOT_STARTED, text("expired"));
                        } else {
                            authorize();
                        }
                        return;
                    }
                    fail(text("sign_in_failed", error), null);
                    return;
                }
                if (!refresh.isEmpty() && !tokenStore.save(refresh) && TokenStore.supported()) {
                    LOG.warn("Discord sign-in works but couldn't be saved; you'll be asked again next launch");
                }
                useToken(access);
            } catch (Throwable t) {
                fail(text("error", t.getClass().getSimpleName()), t);
            } finally {
                access = null;
                refresh = null;
            }
        };
    }

    private void useToken(String accessToken) {
        int mine = attempt;
        DiscordNative.UpdateTokenCallback cb = (result, userData) -> {
            try {
                boolean temporary = temporary(result);
                String error = resultError(result);
                if (mine != attempt) return;
                if (error != null) {
                    if (temporary) lost(text("unreachable"));
                    else fail(text("sign_in_failed", error), null);
                    return;
                }
                hasToken = true;
                int status = lib.Discord_Client_GetStatus(client);
                if (status == DiscordNative.STATUS_READY) {
                    connected();
                    return;
                }
                set(Phase.CONNECTING, text("connecting"));
                if (!connecting(status)) lib.Discord_Client_Connect(client); // never connect twice
            } catch (Throwable t) {
                fail(text("error", t.getClass().getSimpleName()), t);
            }
        };
        keepAlive.add(cb);
        lib.Discord_Client_UpdateToken(client, DiscordNative.TOKEN_TYPE_BEARER, Handles.in(accessToken), cb, NO_FREE, Pointer.NULL);
    }

    /**
     * Whether a failure says nothing about the sign-in itself (no internet, Discord busy or down), so trying again later
     * makes sense. Reads the result without dropping it.
     */
    private boolean temporary(Pointer result) {
        if (result == null) return false;
        try {
            if (lib.Discord_ClientResult_Successful(result) != 0) return false;
            if (lib.Discord_ClientResult_Type(result) == DiscordNative.ERROR_TYPE_NETWORK) return true;
            int http = lib.Discord_ClientResult_Status(result);
            return http == 429 || http >= 500 || lib.Discord_ClientResult_Retryable(result) != 0;
        } catch (UnsatisfiedLinkError olderSdk) {
            return false;
        }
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

    private String displayName(Memory user) {
        DiscordNative.DString s = new DiscordNative.DString();
        lib.Discord_UserHandle_DisplayName(user, s);
        s.read();
        return Handles.take(lib, s);
    }

    // ---- state ----

    private void set(Phase p, String text) {
        phase = p;
        detail = text;
    }

    private static String text(String key, Object... args) {
        return Component.translatable("chainlink.discord." + key, args).getString();
    }

    /** Something trying again won't fix by itself. The player can still press the button. */
    private void fail(String message, Throwable t) {
        retryAt = 0;
        if (t != null) LOG.warn("Discord: {}", message, t); else LOG.warn("Discord: {}", message);
        set(Phase.FAILED, message);
    }
}
