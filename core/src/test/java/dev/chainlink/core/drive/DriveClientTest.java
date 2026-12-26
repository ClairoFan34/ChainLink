package dev.chainlink.core.drive;

import dev.chainlink.core.drive.DriveClient.DriveFile;
import dev.chainlink.core.drive.DriveClient.DriveFileId;
import dev.chainlink.core.drive.DriveException.Kind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class DriveClientTest {
    private final HttpClient http = HttpClient.newHttpClient();
    @TempDir
    Path dir;
    private FakeDrive google;
    private GoogleAuth auth;
    private DriveClient drive;

    @BeforeEach
    void start() throws IOException {
        google = new FakeDrive(0);
        auth = new GoogleAuth(http, google.endpoints(), new GoogleAuth.Client("id", "shh"));
        String[] token = {google.access};
        drive = new DriveClient(http, google.endpoints(), renew -> {
            if (renew) token[0] = auth.refresh("refresh-1").access();
            return token[0];
        }, 1);
    }

    @AfterEach
    void stop() {
        google.close();
    }

    private Path file(int size) throws IOException {
        byte[] b = new byte[size];
        new Random(size).nextBytes(b);
        return Files.write(dir.resolve("f" + size), b);
    }

    private DriveFile upload(DriveFileId id, Path f, Map<String, String> notes) throws IOException {
        return drive.upload(id, "W.zip", notes, f, n -> {}, () -> false);
    }

    private static Kind kind(org.junit.jupiter.api.function.Executable e) {
        return assertThrows(DriveException.class, e).kind();
    }

    @Test
    void signsInThroughTheBrowser() throws Exception {
        var a = GoogleAuth.Attempt.start(5);
        URI page = auth.page(a);
        assertTrue(page.toString().contains("scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file&"));
        assertFalse(page.toString().contains("shh"));
        String back = http.send(HttpRequest.newBuilder(page).build(), HttpResponse.BodyHandlers.discarding())
                .headers().firstValue("Location").orElseThrow();
        assertTrue(back.startsWith("http://127.0.0.1:5/?"));
        String target = back.substring("http://127.0.0.1:5".length());
        assertNull(GoogleAuth.code(GoogleAuth.Attempt.start(5), target), "another attempt's answer is ignored");
        assertNull(GoogleAuth.code(a, "/favicon.ico"));
        String code = GoogleAuth.code(a, target);
        assertEquals("refresh-1", auth.exchange(a, code).refresh());
        assertEquals(Kind.SIGNED_OUT, kind(() -> auth.exchange(a, code)), "a code works once");
        assertEquals(Kind.SIGNED_OUT, kind(() -> GoogleAuth.code(a, "/?error=access_denied&state=" + a.state())));
    }

    @Test
    void noticesWhenDriveWasNotAllowed() throws Exception {
        google.scope = "openid";
        var a = GoogleAuth.Attempt.start(5);
        String back = http.send(HttpRequest.newBuilder(auth.page(a)).build(), HttpResponse.BodyHandlers.discarding())
                .headers().firstValue("Location").orElseThrow();
        assertEquals(Kind.NOT_ALLOWED, kind(() -> auth.exchange(a, GoogleAuth.code(a, back))));
    }

    @Test
    void sendsListsAndFetches() throws IOException {
        Path f = file(20 << 20); // three pieces
        DriveFile up = upload(null, f, Map.of("chainlink", "own-world", "version", "v1"));
        assertEquals(DriveClient.md5(f), up.md5());
        assertEquals("v1", drive.list("chainlink", "own-world").get(0).notes().get("version"));
        assertTrue(drive.list("chainlink", "other").isEmpty());
        Path to = dir.resolve("down");
        drive.download(up, to, n -> {}, () -> false);
        assertEquals(-1, Files.mismatch(f, to));
        assertEquals("player@example.com", drive.account());
    }

    @Test
    void replacingKeepsTheSameFile() throws IOException {
        DriveFile one = upload(null, file(10), Map.of("version", "v1", "openBy", "me"));
        assertEquals(4, drive.start(one, 4).length);
        assertEquals(10, drive.start(one, 100).length);
        Map<String, String> notes = new HashMap<>(Map.of("version", "v2"));
        notes.put("openBy", null);
        DriveFile two = upload(new DriveFileId(one.id()), file(11), notes);
        assertEquals(one.id(), two.id());
        assertEquals(Map.of("version", "v2"), two.notes());
        assertEquals(1, google.files.size());
    }

    @Test
    void continuesAfterTrouble() throws IOException {
        google.breakUploads = 3;
        Path f = file(20 << 20);
        DriveFile up = upload(null, f, Map.of());
        assertArrayEquals(Files.readAllBytes(f), google.files.get(up.id()).bytes);
        google.breakDownloads = 3;
        drive.download(up, dir.resolve("down"), n -> {}, () -> false);
        assertEquals(-1, Files.mismatch(f, dir.resolve("down")));
    }

    @Test
    void renewsAnEndedSignIn() throws IOException {
        google.access = "changed";
        assertEquals("player@example.com", drive.account());
        google.access = "changed again";
        google.refresh = "gone";
        assertEquals(Kind.SIGNED_OUT, kind(drive::account));
    }

    @Test
    void explainsProblems() throws IOException {
        DriveFile up = upload(null, file(10), Map.of());
        assertEquals(Kind.MISSING, kind(() -> drive.get(new DriveFileId("nope"))));
        google.full = true;
        assertEquals(Kind.FULL, kind(() -> upload(null, file(10), Map.of())));
        drive.trash(new DriveFileId(up.id()));
        assertEquals(Kind.MISSING, kind(() -> drive.get(new DriveFileId(up.id()))));
        google.close();
        assertEquals(Kind.OFFLINE, kind(drive::account));
    }

    @Test
    void stoppingLeavesTheOldVersion() throws IOException {
        DriveFile one = upload(null, file(10), Map.of("version", "v1"));
        boolean[] stop = {false};
        assertThrows(IOException.class, () -> drive.upload(new DriveFileId(one.id()), "W.zip", Map.of("version", "v2"),
                file(20 << 20), n -> stop[0] = true, () -> stop[0]));
        assertEquals(one, drive.get(new DriveFileId(one.id())));
    }

    @Test
    void aFriendUsesASharedFileOnceTheyPickedIt() throws Exception {
        DriveFile f = drive.createEmpty("W.zip", Map.of("chainlink", "shared-world"));
        DriveFileId id = new DriveFileId(f.id());
        assertEquals(0, f.size());
        String friend = "friend@example.com";
        DriveClient theirs = new DriveClient(http, google.endpoints(), renew -> auth.refresh("other:" + friend).access(), 1);
        assertEquals(friend, theirs.account());

        String permission = drive.share(id, friend);
        assertEquals(Kind.MISSING, kind(() -> theirs.get(id)), "sharing alone isn't enough");
        var a = GoogleAuth.Attempt.start(5);
        URI page = auth.pick(a, id, friend);
        assertTrue(page.toString().contains("trigger_onepick=true&file_ids=" + f.id()));
        String back = http.send(HttpRequest.newBuilder(URI.create(page + "&as=" + friend)).build(), HttpResponse.BodyHandlers.discarding())
                .headers().firstValue("Location").orElseThrow();
        assertTrue(auth.exchange(a, GoogleAuth.code(a, back)).access().endsWith(friend));

        Path world = file(100);
        theirs.upload(id, "W.zip", Map.of("version", "v2"), world, n -> {}, () -> false);
        assertEquals("v2", drive.get(id).notes().get("version"), "the owner sees what the friend uploaded");
        drive.unshare(id, permission);
        drive.unshare(id, permission);
        assertEquals(Kind.MISSING, kind(() -> theirs.get(id)));
        assertEquals("v2", drive.get(id).notes().get("version"));
    }
}
