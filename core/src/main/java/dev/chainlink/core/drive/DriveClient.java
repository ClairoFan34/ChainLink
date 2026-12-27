package dev.chainlink.core.drive;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.chainlink.core.drive.DriveException.Kind;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * The few things Chain Link does in Google Drive: list its own world files, send and fetch them in pieces that survive
 * a dropped connection, and change the small notes on them. Blocking, so use it from a worker thread.
 */
public final class DriveClient {
    private static final String FIELDS = "id,name,size,md5Checksum,modifiedTime,trashed,appProperties,parents";
    private static final int PIECE = 8 << 20; // Google wants multiples of 256 KB
    private static final int TRIES = 6;

    /** Gives an access token. {@code renew} when Google refused the last one. */
    public interface Access {
        String token(boolean renew) throws IOException;
    }

    /** A file or folder in Drive. Notes are only visible to Chain Link. {@code parent} is the folder it's in. */
    public record DriveFile(String id, String name, long size, String md5, String modified, Map<String, String> notes,
                            String parent) {}

    private final HttpClient http;
    private final GoogleAuth.Endpoints endpoints;
    private final Access access;
    private final long retryMs;

    public DriveClient(HttpClient http, GoogleAuth.Endpoints endpoints, Access access) {
        this(http, endpoints, access, 1000);
    }

    DriveClient(HttpClient http, GoogleAuth.Endpoints endpoints, Access access, long retryMs) {
        this.http = http;
        this.endpoints = endpoints;
        this.access = access;
        this.retryMs = retryMs;
    }

    /** The address of the Google account, to show who is signed in. */
    public String account() throws IOException {
        JsonObject user = get(endpoints.drive() + "/about?fields=" + enc("user(emailAddress)")).getAsJsonObject("user");
        return user == null || !user.has("emailAddress") ? "" : user.get("emailAddress").getAsString();
    }

    /** Chain Link's files that carry this note, leaving out the ones in the trash. */
    public List<DriveFile> list(String note, String value) throws IOException {
        List<DriveFile> out = new ArrayList<>();
        String page = "";
        do {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("q", "trashed=false and appProperties has { key='" + note + "' and value='" + value + "' }");
            q.put("spaces", "drive");
            q.put("pageSize", "100");
            q.put("fields", "nextPageToken,files(" + FIELDS + ")");
            if (!page.isEmpty()) q.put("pageToken", page);
            JsonObject o = get(endpoints.drive() + "/files?" + GoogleAuth.form(q));
            if (o.has("files")) for (JsonElement e : o.getAsJsonArray("files")) out.add(file(e.getAsJsonObject()));
            page = o.has("nextPageToken") ? o.get("nextPageToken").getAsString() : "";
        } while (!page.isEmpty());
        return out;
    }

    /** @throws DriveException MISSING when it's gone, in the trash, or in another account */
    public DriveFile get(DriveFileId id) throws IOException {
        JsonObject o = get(url(id));
        if (o.has("trashed") && o.get("trashed").getAsBoolean()) throw new DriveException(Kind.MISSING, "in the trash");
        return file(o);
    }

    /** Changes notes on a file. A null value removes the note. */
    public DriveFile note(DriveFileId id, Map<String, String> notes) throws IOException {
        JsonObject body = new JsonObject();
        body.add("appProperties", notes(notes));
        return file(json(text(request(url(id)).header("Content-Type", "application/json; charset=UTF-8")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body.toString()))).body()));
    }

    public void rename(DriveFileId id, String name) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        text(request(url(id)).header("Content-Type", "application/json; charset=UTF-8")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body.toString())));
    }

    /** Moves a file to Drive's trash, where the player can still get it back. */
    public void trash(DriveFileId id) throws IOException {
        text(request(url(id)).header("Content-Type", "application/json; charset=UTF-8")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"trashed\":true}")));
    }

    /** Makes a folder, inside {@code parent} or at the top of My Drive when that is null. */
    public DriveFile createFolder(String name, DriveFileId parent, Map<String, String> notes) throws IOException {
        return create(name, "application/vnd.google-apps.folder", parent, notes);
    }

    /** Makes a file with nothing in it yet, at the top of My Drive. */
    public DriveFile createEmpty(String name, Map<String, String> notes) throws IOException {
        return create(name, "application/zip", null, notes);
    }

    private DriveFile create(String name, String type, DriveFileId parent, Map<String, String> notes) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("mimeType", type);
        if (parent != null) {
            JsonArray parents = new JsonArray();
            parents.add(parent.id());
            body.add("parents", parents);
        }
        body.add("appProperties", notes(notes));
        return file(json(text(request(endpoints.drive() + "/files?fields=" + enc(FIELDS))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))).body()));
    }

    /**
     * Lets another Google account read and replace a file. Google doesn't send them an email.
     *
     * @return the id to take it back with
     */
    public String share(DriveFileId id, String address) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("type", "user");
        body.addProperty("role", "writer");
        body.addProperty("emailAddress", address);
        JsonObject o = json(text(request(endpoints.drive() + "/files/" + id.id() + "/permissions?sendNotificationEmail=false&fields=id")
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))).body());
        if (!o.has("id")) throw new DriveException(Kind.OTHER, "unexpected answer");
        return new DriveFileId(o.get("id").getAsString()).id();
    }

    /** Takes back what {@link #share} gave. Fine when that already happened. */
    public void unshare(DriveFileId id, String permission) throws IOException {
        try {
            text(request(endpoints.drive() + "/files/" + id.id() + "/permissions/" + new DriveFileId(permission).id()).DELETE());
        } catch (DriveException e) {
            if (e.kind() != Kind.MISSING) throw e;
        }
    }

    /** Puts a file in a folder, taking it out of where it was, and changes notes on it. Its contents stay. */
    public void move(DriveFileId id, DriveFileId folder, Map<String, String> notes) throws IOException {
        JsonObject o = get(endpoints.drive() + "/files/" + id.id() + "?fields=parents");
        List<String> from = new ArrayList<>();
        if (o.has("parents")) for (JsonElement e : o.getAsJsonArray("parents")) from.add(e.getAsString());
        String url = url(id);
        if (!from.remove(folder.id())) url += "&addParents=" + folder.id();
        if (!from.isEmpty()) url += "&removeParents=" + enc(String.join(",", from));
        JsonObject body = new JsonObject();
        body.add("appProperties", notes(notes));
        text(request(url).header("Content-Type", "application/json; charset=UTF-8")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body.toString())));
    }

    /**
     * Sends a file as a new Drive file, or over an existing one. Drive changes the file and its notes together at the
     * end, so an upload that stops halfway changes nothing.
     *
     * @param id   null for a new file
     * @param sent called with how many bytes have arrived
     */
    public DriveFile upload(DriveFileId id, String name, Map<String, String> notes, Path from, LongConsumer sent,
                            BooleanSupplier cancelled) throws IOException {
        long size = Files.size(from);
        JsonObject meta = new JsonObject();
        meta.addProperty("name", name);
        meta.add("appProperties", notes(notes));
        String url = endpoints.upload() + "/files" + (id == null ? "" : "/" + id.id()) + "?uploadType=resumable&fields=" + enc(FIELDS);
        HttpResponse<String> start = text(request(url).header("Content-Type", "application/json; charset=UTF-8")
                .header("X-Upload-Content-Type", "application/zip").header("X-Upload-Content-Length", Long.toString(size))
                .method(id == null ? "POST" : "PATCH", HttpRequest.BodyPublishers.ofString(meta.toString())));
        URI session = URI.create(start.headers().firstValue("Location")
                .orElseThrow(() -> new DriveException(Kind.OTHER, "no upload address")));
        try (RandomAccessFile in = new RandomAccessFile(from.toFile(), "r")) {
            long at = 0;
            int failed = 0;
            boolean ask = false; // after trouble, ask how much arrived
            while (true) {
                if (cancelled.getAsBoolean()) throw new IOException("Cancelled");
                HttpRequest.Builder r = HttpRequest.newBuilder(session).timeout(Duration.ofMinutes(5));
                if (ask) {
                    r.header("Content-Range", "bytes */" + size).PUT(HttpRequest.BodyPublishers.noBody());
                } else {
                    byte[] piece = new byte[(int) Math.min(PIECE, size - at)];
                    in.seek(at);
                    in.readFully(piece);
                    r.header("Content-Range", size == 0 ? "bytes */0" : "bytes " + at + "-" + (at + piece.length - 1) + "/" + size)
                            .PUT(HttpRequest.BodyPublishers.ofByteArray(piece));
                }
                HttpResponse<String> answer = null;
                try {
                    answer = send(http, r.build(), HttpResponse.BodyHandlers.ofString());
                } catch (DriveException offline) {
                    if (++failed >= TRIES) throw offline;
                }
                int status = answer == null ? 503 : answer.statusCode();
                if (status == 200 || status == 201) {
                    sent.accept(size);
                    return file(json(answer.body()));
                }
                if (status == 308) {
                    // Drive says how much it kept, which can be less than was sent.
                    String range = answer.headers().firstValue("Range").orElse("");
                    long kept = range.isEmpty() ? 0 : Long.parseLong(range.substring(range.lastIndexOf('-') + 1)) + 1;
                    if (kept > at) failed = 0;
                    else if (!ask && ++failed >= TRIES) throw new DriveException(Kind.OFFLINE, "the upload isn't moving");
                    at = Math.min(kept, size);
                    ask = false;
                    sent.accept(at);
                    continue;
                }
                if (status < 500 && status != 429) throw problem(status, answer.body());
                if (answer != null && ++failed >= TRIES) throw new DriveException(Kind.OFFLINE, "Google answered " + status);
                pause(failed, cancelled);
                ask = true;
            }
        }
    }

    /** Fetches a file and checks it. Continues after a dropped connection. */
    public void download(DriveFile file, Path to, LongConsumer got, BooleanSupplier cancelled) throws IOException {
        Files.deleteIfExists(to);
        Files.createFile(to);
        int failed = 0;
        boolean renew = false;
        while (true) {
            long have = Files.size(to);
            if (have >= file.size()) break;
            HttpRequest r = HttpRequest.newBuilder(URI.create(endpoints.drive() + "/files/" + new DriveFileId(file.id()).id() + "?alt=media"))
                    .timeout(Duration.ofSeconds(60)).header("Authorization", "Bearer " + access.token(renew))
                    .header("Range", "bytes=" + have + "-").build();
            renew = false;
            try {
                HttpResponse<InputStream> answer = send(http, r, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = answer.body()) {
                    int status = answer.statusCode();
                    if (status == 401 && failed == 0) {
                        renew = true;
                        failed++;
                        continue;
                    }
                    if (status >= 500 || status == 429) throw new DriveException(Kind.OFFLINE, "Google answered " + status);
                    if (status != 206 && !(status == 200 && have == 0)) {
                        throw problem(status, new String(in.readNBytes(8192), java.nio.charset.StandardCharsets.UTF_8));
                    }
                    try (OutputStream out = Files.newOutputStream(to, StandardOpenOption.APPEND)) {
                        byte[] buf = new byte[64 * 1024];
                        for (int n; (n = in.read(buf)) > 0; ) {
                            if (cancelled.getAsBoolean()) throw new IOException("Cancelled");
                            have += n;
                            if (have > file.size()) throw new DriveException(Kind.OTHER, "the file changed while downloading");
                            out.write(buf, 0, n);
                            got.accept(have);
                            failed = 0;
                        }
                    }
                }
                if (have < file.size()) throw new DriveException(Kind.OFFLINE, "the download stopped early");
            } catch (IOException e) {
                boolean retry = !(e instanceof DriveException d) || d.kind() == Kind.OFFLINE;
                if (cancelled.getAsBoolean() || !retry || ++failed >= TRIES) throw e;
                pause(failed, cancelled);
            }
        }
        if (!md5(to).equals(file.md5())) throw new DriveException(Kind.OTHER, "the download arrived damaged");
    }

    /** The first bytes of a file, without fetching the rest. */
    public byte[] start(DriveFile file, int bytes) throws IOException {
        if (file.size() == 0) return new byte[0];
        HttpRequest r = request(endpoints.drive() + "/files/" + new DriveFileId(file.id()).id() + "?alt=media")
                .header("Authorization", "Bearer " + access.token(false))
                .header("Range", "bytes=0-" + (Math.min(bytes, file.size()) - 1)).build();
        HttpResponse<InputStream> answer = send(http, r, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = answer.body()) {
            byte[] got = in.readNBytes(bytes);
            if (answer.statusCode() / 100 != 2) {
                throw problem(answer.statusCode(), new String(got, java.nio.charset.StandardCharsets.UTF_8));
            }
            return got;
        }
    }

    // ---- plumbing ----

    /** An id that is safe to put in an address. */
    public record DriveFileId(String id) {
        public DriveFileId {
            if (id == null || !id.matches("[A-Za-z0-9_-]{1,200}")) throw new IllegalArgumentException("Bad file id");
        }
    }

    private String url(DriveFileId id) {
        return endpoints.drive() + "/files/" + id.id() + "?fields=" + enc(FIELDS);
    }

    private JsonObject get(String url) throws IOException {
        return json(text(request(url).GET()).body());
    }

    private static HttpRequest.Builder request(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
    }

    /** Sends with the sign-in, once more with a renewed one if Google says it ended, and again after short trouble. */
    private HttpResponse<String> text(HttpRequest.Builder request) throws IOException {
        boolean renew = false;
        for (int tries = 1; ; tries++) {
            HttpResponse<String> r = send(http, request.setHeader("Authorization", "Bearer " + access.token(renew)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 == 2) return r;
            if (r.statusCode() == 401 && !renew) {
                renew = true;
                continue;
            }
            DriveException e = problem(r.statusCode(), r.body());
            if (e.kind() != Kind.OFFLINE || tries >= 3) throw e;
            pause(tries, () -> false);
        }
    }

    static DriveException problem(int status, String body) {
        String reason = "";
        try {
            reason = json(body).getAsJsonObject("error").getAsJsonArray("errors").get(0).getAsJsonObject().get("reason").getAsString();
        } catch (RuntimeException | IOException none) {
            // no details given
        }
        String detail = "Google answered " + status + " " + reason;
        if (status == 401) return new DriveException(Kind.SIGNED_OUT, detail);
        if (status == 404) return new DriveException(Kind.MISSING, detail);
        if (reason.equals("storageQuotaExceeded")) return new DriveException(Kind.FULL, detail);
        if (status == 429 || status >= 500 || reason.contains("ateLimitExceeded")) return new DriveException(Kind.OFFLINE, detail);
        return new DriveException(Kind.OTHER, detail);
    }

    /** Sends, turning "no connection" into {@link Kind#OFFLINE}. */
    static <T> HttpResponse<T> send(HttpClient http, HttpRequest r, HttpResponse.BodyHandler<T> body) throws IOException {
        try {
            return http.send(r, body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        } catch (IOException e) {
            throw new DriveException(Kind.OFFLINE, e.getClass().getSimpleName());
        }
    }

    private void pause(int failed, BooleanSupplier cancelled) throws IOException {
        long until = System.nanoTime() + (retryMs << Math.min(failed, 5)) * 1_000_000;
        while (System.nanoTime() < until && !cancelled.getAsBoolean()) {
            try {
                Thread.sleep(Math.min(100, retryMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted");
            }
        }
    }

    private static JsonObject notes(Map<String, String> notes) {
        JsonObject o = new JsonObject();
        notes.forEach((k, v) -> o.add(k, v == null ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(v)));
        return o;
    }

    private static DriveFile file(JsonObject o) throws IOException {
        try {
            Map<String, String> notes = new LinkedHashMap<>();
            if (o.has("appProperties")) {
                for (var e : o.getAsJsonObject("appProperties").entrySet()) notes.put(e.getKey(), e.getValue().getAsString());
            }
            return new DriveFile(new DriveFileId(o.get("id").getAsString()).id(), o.get("name").getAsString(),
                    o.has("size") ? o.get("size").getAsLong() : 0, o.has("md5Checksum") ? o.get("md5Checksum").getAsString() : "",
                    o.has("modifiedTime") ? o.get("modifiedTime").getAsString() : "", Map.copyOf(notes),
                    o.has("parents") ? o.getAsJsonArray("parents").get(0).getAsString() : "");
        } catch (RuntimeException e) {
            throw new DriveException(Kind.OTHER, "unexpected answer");
        }
    }

    static JsonObject json(String text) throws IOException {
        try {
            JsonElement e = JsonParser.parseString(text);
            return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException e) {
            return new JsonObject();
        }
    }

    private static String enc(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
    }

    public static String md5(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("MD5"); // what Drive offers; only against damage
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
