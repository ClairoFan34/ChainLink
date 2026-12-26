package dev.chainlink.core.drive;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Google sign-in for a desktop app: the player approves in their own browser, which then hands a one-time code to a
 * local address on this computer. Chain Link never sees the password. Only files Chain Link makes, or the player picks
 * for it, can be reached.
 */
public final class GoogleAuth {
    public static final String SCOPE = "https://www.googleapis.com/auth/drive.file";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Where Google is. Only tests use anything but {@link #GOOGLE}. */
    public record Endpoints(String authorize, String token, String drive, String upload) {
        public static final Endpoints GOOGLE = new Endpoints("https://accounts.google.com/o/oauth2/v2/auth",
                "https://oauth2.googleapis.com/token",
                "https://www.googleapis.com/drive/v3", "https://www.googleapis.com/upload/drive/v3");
    }

    /**
     * Which app is asking. Google issues a "secret" for desktop apps and wants it back, but doesn't count on it staying
     * secret. May be empty.
     */
    public record Client(String id, String secret) {}

    /** @param refresh the long-lived sign-in, empty when Google kept the old one */
    public record Tokens(String access, long expiresAt, String refresh) {}

    /** One attempt to sign in. The state and verifier tie the browser's answer to this attempt. */
    public record Attempt(String state, String verifier, String redirect) {
        public static Attempt start(int port) {
            return new Attempt(random(), random(), "http://127.0.0.1:" + port);
        }
    }

    private final HttpClient http;
    private final Endpoints endpoints;
    private final Client client;

    public GoogleAuth(HttpClient http, Endpoints endpoints, Client client) {
        this.http = http;
        this.endpoints = endpoints;
        this.client = client;
    }

    /** The page to open in the browser. */
    public URI page(Attempt a) {
        Map<String, String> q = common(a);
        // Lets the player choose the account, and makes Google send a lasting sign-in every time.
        q.put("prompt", "select_account consent");
        return URI.create(endpoints.authorize() + "?" + form(q));
    }

    /**
     * The page where the player lets Chain Link use a file that a friend shared with them. Google shows only that file.
     *
     * @param account the Google address the file is shared with
     */
    public URI pick(Attempt a, DriveClient.DriveFileId file, String account) {
        Map<String, String> q = common(a);
        q.put("prompt", "consent");
        q.put("login_hint", account);
        q.put("trigger_onepick", "true");
        q.put("file_ids", file.id());
        return URI.create(endpoints.authorize() + "?" + form(q));
    }

    private Map<String, String> common(Attempt a) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("client_id", client.id());
        q.put("redirect_uri", a.redirect());
        q.put("response_type", "code");
        q.put("scope", SCOPE);
        q.put("state", a.state());
        q.put("code_challenge", challenge(a.verifier()));
        q.put("code_challenge_method", "S256");
        q.put("access_type", "offline");
        return q;
    }

    /**
     * Reads the code from the address the browser was sent to.
     *
     * @param target the path and query of the request, such as {@code /?code=...&state=...}
     * @return null when it isn't the answer to this attempt, so it can be ignored
     * @throws DriveException when the player said no
     */
    public static String code(Attempt a, String target) throws DriveException {
        int at = target.indexOf('?');
        if (at < 0) return null;
        Map<String, String> q = new LinkedHashMap<>();
        for (String part : target.substring(at + 1).split("&")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            try {
                q.putIfAbsent(part.substring(0, eq), URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException bad) {
                return null;
            }
        }
        String state = q.getOrDefault("state", "");
        if (!MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), a.state().getBytes(StandardCharsets.UTF_8))) return null;
        if (q.containsKey("error")) throw new DriveException(DriveException.Kind.SIGNED_OUT, "not approved");
        String code = q.get("code");
        return code == null || code.isEmpty() ? null : code;
    }

    public Tokens exchange(Attempt a, String code) throws IOException {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("grant_type", "authorization_code");
        q.put("code", code);
        q.put("code_verifier", a.verifier());
        q.put("redirect_uri", a.redirect());
        JsonObject o = token(q);
        List<String> scopes = Arrays.asList(text(o, "scope").split(" "));
        if (!scopes.contains(SCOPE)) throw new DriveException(DriveException.Kind.NOT_ALLOWED, "Drive wasn't allowed");
        if (text(o, "refresh_token").isEmpty()) throw new DriveException(DriveException.Kind.OTHER, "no lasting sign-in");
        return tokens(o);
    }

    public Tokens refresh(String refreshToken) throws IOException {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("grant_type", "refresh_token");
        q.put("refresh_token", refreshToken);
        return tokens(token(q));
    }

    private static Tokens tokens(JsonObject o) throws DriveException {
        String access = text(o, "access_token");
        if (access.isEmpty()) throw new DriveException(DriveException.Kind.OTHER, "no access token");
        long seconds = o.has("expires_in") ? o.get("expires_in").getAsLong() : 3000;
        return new Tokens(access, System.currentTimeMillis() + (seconds - 60) * 1000, text(o, "refresh_token"));
    }

    private JsonObject token(Map<String, String> fields) throws IOException {
        Map<String, String> q = new LinkedHashMap<>(fields);
        q.put("client_id", client.id());
        if (!client.secret().isEmpty()) q.put("client_secret", client.secret());
        HttpResponse<String> r = post(endpoints.token(), q);
        JsonObject o = DriveClient.json(r.body());
        if (r.statusCode() == 200) return o;
        String error = text(o, "error");
        if (r.statusCode() >= 500) throw new DriveException(DriveException.Kind.OFFLINE, "Google answered " + r.statusCode());
        // invalid_grant: the sign-in expired or was removed in the Google account.
        throw new DriveException(error.equals("invalid_grant") ? DriveException.Kind.SIGNED_OUT : DriveException.Kind.OTHER,
                "sign-in answered " + r.statusCode() + " " + error + ": " + text(o, "error_description"));
    }

    private HttpResponse<String> post(String url, Map<String, String> fields) throws IOException {
        return DriveClient.send(http, HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(fields))).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }

    static String form(Map<String, String> q) {
        return q.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)
                .replace("+", "%20")).collect(Collectors.joining("&"));
    }

    static String challenge(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String random() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
