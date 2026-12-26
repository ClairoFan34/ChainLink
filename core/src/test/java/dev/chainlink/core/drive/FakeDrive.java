package dev.chainlink.core.drive;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;

/**
 * Stands in for Google's sign-in and Drive on this computer, following their documented answers. For tests, and by
 * hand with {@link #main} to try the game against it.
 */
final class FakeDrive implements AutoCloseable {
    static final class Stored {
        String name;
        byte[] bytes = {};
        final Map<String, String> notes = new TreeMap<>();
        boolean trashed;
        final List<String> parents = new ArrayList<>(List.of("root"));
    }

    record Session(String fileId, JsonObject meta, long size, java.io.ByteArrayOutputStream got) {}

    final Map<String, Stored> files = Collections.synchronizedMap(new LinkedHashMap<>());
    final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<String, String> challenges = new HashMap<>();
    private final HttpServer server;
    final String base;
    volatile String access = "access-1", refresh = "refresh-1", scope = GoogleAuth.SCOPE;
    volatile boolean secretNeeded = true, full;
    /** How many of the next upload pieces and downloads break halfway. */
    volatile int breakUploads, breakDownloads;
    private int next = 1;

    FakeDrive(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    GoogleAuth.Endpoints endpoints() {
        return new GoogleAuth.Endpoints(base + "/auth", base + "/token", base + "/drive", base + "/upload");
    }

    public static void main(String[] args) throws Exception {
        new FakeDrive(Integer.parseInt(args[0]));
        Thread.sleep(Long.MAX_VALUE);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private synchronized void handle(HttpExchange x) throws IOException {
        try (x) {
            String path = x.getRequestURI().getPath(), method = x.getRequestMethod();
            requests.add(method + " " + path);
            Map<String, String> q = query(x.getRequestURI().getRawQuery());
            byte[] body = x.getRequestBody().readAllBytes();
            if (path.equals("/auth")) {
                String code = "code-" + next++;
                challenges.put(code, q.get("code_challenge"));
                x.getResponseHeaders().add("Location", q.get("redirect_uri") + "/?state=" + enc(q.get("state")) + "&code=" + code);
                x.sendResponseHeaders(302, -1);
            } else if (path.equals("/token")) {
                token(x, query(new String(body, StandardCharsets.UTF_8)));
            } else if (path.startsWith("/session/")) {
                piece(x, path.substring(9), body);
            } else if (!("Bearer " + access).equals(x.getRequestHeaders().getFirst("Authorization"))) {
                error(x, 401, "authError");
            } else if (path.equals("/drive/about")) {
                json(x, 200, JsonParser.parseString("{\"user\":{\"emailAddress\":\"player@example.com\"}}").getAsJsonObject());
            } else if (path.startsWith("/upload/files")) {
                JsonObject meta = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
                String id = path.length() > 14 ? path.substring(14) : null;
                if (id != null && !files.containsKey(id)) {
                    error(x, 404, "notFound");
                    return;
                }
                if (full) {
                    error(x, 403, "storageQuotaExceeded");
                    return;
                }
                String s = "s" + next++;
                sessions.put(s, new Session(id, meta, Long.parseLong(x.getRequestHeaders().getFirst("X-Upload-Content-Length")),
                        new java.io.ByteArrayOutputStream()));
                x.getResponseHeaders().add("Location", base + "/session/" + s);
                x.sendResponseHeaders(200, -1);
            } else if (path.equals("/drive/files") && method.equals("POST")) {
                JsonObject meta = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
                String id = "folder-" + next++;
                Stored f = new Stored();
                apply(f, meta);
                if (meta.has("parents")) {
                    f.parents.clear();
                    meta.getAsJsonArray("parents").forEach(p -> f.parents.add(p.getAsString()));
                }
                files.put(id, f);
                json(x, 200, describe(id, f));
            } else if (path.equals("/drive/files")) {
                JsonArray out = new JsonArray();
                var m = java.util.regex.Pattern.compile("key='(.*?)' and value='(.*?)'").matcher(q.get("q"));
                if (!m.find()) throw new IOException("no note in " + q);
                files.forEach((id, f) -> {
                    if (!f.trashed && m.group(2).equals(f.notes.get(m.group(1)))) out.add(describe(id, f));
                });
                JsonObject o = new JsonObject();
                o.add("files", out);
                json(x, 200, o);
            } else {
                file(x, method, path.substring("/drive/files/".length()), q, body);
            }
        }
    }

    private void file(HttpExchange x, String method, String id, Map<String, String> q, byte[] body) throws IOException {
        Stored f = files.get(id);
        if (f == null) {
            error(x, 404, "notFound");
        } else if ("media".equals(q.get("alt"))) {
            String[] range = x.getRequestHeaders().getFirst("Range").substring("bytes=".length()).split("-");
            int from = Integer.parseInt(range[0]);
            if (range.length > 1) {
                byte[] part = java.util.Arrays.copyOfRange(f.bytes, from, Integer.parseInt(range[1]) + 1);
                x.sendResponseHeaders(206, part.length);
                x.getResponseBody().write(part);
                return;
            }
            boolean cut = breakDownloads > 0 && breakDownloads-- > 0;
            x.sendResponseHeaders(206, f.bytes.length - from);
            x.getResponseBody().write(f.bytes, from, cut ? (f.bytes.length - from) / 2 : f.bytes.length - from);
            x.getResponseBody().flush();
        } else {
            if (method.equals("PATCH")) {
                apply(f, JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject());
                if (q.containsKey("removeParents")) f.parents.removeAll(List.of(q.get("removeParents").split(",")));
                if (q.containsKey("addParents")) f.parents.add(q.get("addParents"));
            }
            json(x, 200, describe(id, f));
        }
    }

    private void piece(HttpExchange x, String key, byte[] body) throws IOException {
        Session s = sessions.get(key);
        if (s == null) {
            error(x, 404, "notFound");
            return;
        }
        String range = x.getRequestHeaders().getFirst("Content-Range");
        if (!range.startsWith("bytes */")) {
            long from = Long.parseLong(range.substring(6, range.indexOf('-')));
            if (from != s.got().size()) throw new IOException("piece at " + from + " but have " + s.got().size());
            if (breakUploads > 0) {
                breakUploads--;
                s.got().write(body, 0, body.length / 2);
                x.sendResponseHeaders(503, -1);
                return;
            }
            s.got().write(body);
        }
        if (s.got().size() < s.size()) {
            if (s.got().size() > 0) x.getResponseHeaders().add("Range", "bytes=0-" + (s.got().size() - 1));
            x.sendResponseHeaders(308, -1);
            return;
        }
        String id = s.fileId() == null ? "file-" + next++ : s.fileId();
        Stored f = files.computeIfAbsent(id, i -> new Stored());
        f.bytes = s.got().toByteArray();
        apply(f, s.meta());
        json(x, 200, describe(id, f));
    }

    private void token(HttpExchange x, Map<String, String> q) throws IOException {
        JsonObject o = new JsonObject();
        boolean first = "authorization_code".equals(q.get("grant_type"));
        boolean ok = first ? GoogleAuth.challenge(q.get("code_verifier")).equals(challenges.remove(q.get("code"))) : refresh.equals(q.get("refresh_token"));
        if (secretNeeded && !"shh".equals(q.get("client_secret"))) {
            o.addProperty("error", "invalid_request");
        } else if (!ok) {
            o.addProperty("error", "invalid_grant");
        } else {
            access = "access-" + next++;
            o.addProperty("access_token", access);
            o.addProperty("expires_in", 3600);
            o.addProperty("scope", scope);
            if (first) o.addProperty("refresh_token", refresh);
        }
        json(x, o.has("error") ? 400 : 200, o);
    }

    private static void apply(Stored f, JsonObject meta) {
        if (meta.has("name")) f.name = meta.get("name").getAsString();
        if (meta.has("trashed")) f.trashed = meta.get("trashed").getAsBoolean();
        if (meta.has("appProperties")) meta.getAsJsonObject("appProperties").entrySet().forEach(e -> {
            if (e.getValue().isJsonNull()) f.notes.remove(e.getKey());
            else f.notes.put(e.getKey(), e.getValue().getAsString());
            if (!e.getValue().isJsonNull() && (e.getKey() + e.getValue().getAsString()).getBytes(StandardCharsets.UTF_8).length > 124) {
                throw new IllegalArgumentException("note too long");
            }
        });
    }

    private static JsonObject describe(String id, Stored f) {
        JsonObject o = new JsonObject(), notes = new JsonObject();
        f.notes.forEach(notes::addProperty);
        o.addProperty("id", id);
        o.addProperty("name", f.name);
        o.addProperty("size", Integer.toString(f.bytes.length));
        try {
            o.addProperty("md5Checksum", HexFormat.of().formatHex(java.security.MessageDigest.getInstance("MD5").digest(f.bytes)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        o.addProperty("trashed", f.trashed);
        o.addProperty("modifiedTime", "2026-12-23T00:00:00.000Z");
        o.add("appProperties", notes);
        JsonArray parents = new JsonArray();
        f.parents.forEach(parents::add);
        o.add("parents", parents);
        return o;
    }

    private static void error(HttpExchange x, int status, String reason) throws IOException {
        json(x, status, JsonParser.parseString("{\"error\":{\"errors\":[{\"reason\":\"" + reason + "\"}]}}").getAsJsonObject());
    }

    private static void json(HttpExchange x, int status, JsonObject o) throws IOException {
        byte[] b = o.toString().getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status, b.length);
        x.getResponseBody().write(b);
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> q = new HashMap<>();
        if (raw != null) Arrays.stream(raw.split("&")).map(p -> p.split("=", 2)).forEach(p ->
                q.put(p[0], p.length < 2 ? "" : URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
        return q;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
