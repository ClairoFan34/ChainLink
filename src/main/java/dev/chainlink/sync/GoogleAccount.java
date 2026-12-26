package dev.chainlink.sync;

import dev.chainlink.core.drive.DriveClient;
import dev.chainlink.core.drive.DriveException;
import dev.chainlink.core.drive.DriveException.Kind;
import dev.chainlink.core.drive.GoogleAuth;
import dev.chainlink.discord.TokenStore;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Properties;
import java.util.function.Function;

/**
 * The player's Google sign-in. It happens once per computer in their own browser, and is kept in the system's password
 * store. Tokens are never logged.
 */
public final class GoogleAccount {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/sync");
    private static final int WAIT_MS = 5 * 60_000;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private static final GoogleAuth.Client CLIENT = client();
    private static final TokenStore STORE = TokenStore.google();

    static GoogleAuth.Endpoints endpoints = GoogleAuth.Endpoints.GOOGLE;

    private static boolean loaded; // guarded by the class
    private static String refresh = ""; // guarded by the class
    private static GoogleAuth.Tokens tokens; // guarded by the class
    private static volatile boolean signedIn;
    private static volatile String address = "";
    private static volatile ServerSocket waiting;
    private static volatile Kind problem;

    private GoogleAccount() {}

    private static GoogleAuth.Client client() {
        Properties p = new Properties();
        try (InputStream in = GoogleAccount.class.getResourceAsStream("/chainlink/google-client.properties")) {
            if (in != null) p.load(in);
        } catch (IOException e) {
            LOG.debug("No Google client in this build");
        }
        return new GoogleAuth.Client(p.getProperty("id", ""), p.getProperty("secret", ""));
    }

    /** False in a build without Google's client details. Then nothing about Drive is shown or done. */
    public static boolean available() {
        return !CLIENT.id().isEmpty() && !CLIENT.secret().isEmpty();
    }

    /** Quick, for screens. Right once {@link #load} ran, which happens as the game starts. */
    public static boolean signedIn() {
        return signedIn;
    }

    /** Who is signed in, or empty while that isn't known. */
    public static String address() {
        return address;
    }

    public static boolean isWaiting() {
        return waiting != null;
    }

    /** What went wrong with the last sign-in, or null. */
    public static Kind problem() {
        return problem;
    }

    /** Reads the saved sign-in. Worker thread: the Keychain can ask the player first. */
    static synchronized void load() {
        if (loaded || !available()) return;
        loaded = true;
        refresh = STORE.load().orElse("");
        signedIn = !refresh.isEmpty();
    }

    private static GoogleAuth auth() {
        return new GoogleAuth(HTTP, endpoints, CLIENT);
    }

    static DriveClient drive() {
        return new DriveClient(HTTP, endpoints, GoogleAccount::token);
    }

    private static synchronized String token(boolean renew) throws IOException {
        load();
        if (refresh.isEmpty()) throw new DriveException(Kind.SIGNED_OUT, "not signed in");
        if (renew || tokens == null || System.currentTimeMillis() > tokens.expiresAt()) {
            try {
                tokens = auth().refresh(refresh);
            } catch (DriveException e) {
                if (e.kind() == Kind.SIGNED_OUT) forget();
                throw e;
            }
        }
        return tokens.access();
    }

    private static synchronized void forget() {
        refresh = "";
        tokens = null;
        signedIn = false;
        address = "";
        STORE.delete();
    }

    /** Opens the browser and waits for the answer. {@code done} runs on the client thread, also when it didn't work. */
    public static void signIn(Runnable done) {
        browser(a -> auth().page(a), "chainlink.sync.browser.", t -> {
            finish(t);
            LOG.info("Signed in to Google");
            readAddress();
        }, done);
    }

    /**
     * Opens the browser for the player to pick a file that a friend shared with them, which is what lets Chain Link use
     * it. {@code done} runs on the client thread in every case, so check afterwards whether the file can be used.
     */
    static void pick(DriveClient.DriveFileId file, Runnable done) {
        String mine = address;
        browser(a -> auth().pick(a, file, mine), "chainlink.cloud.browser.", t -> {
            // They can switch accounts in the browser. That must not sign them in here as someone else.
            if (new DriveClient(HTTP, endpoints, renew -> t.access()).account().equalsIgnoreCase(mine)) finish(t);
            else LOG.warn("The file was picked with another Google account");
        }, done);
    }

    private interface Then {
        void accept(GoogleAuth.Tokens tokens) throws IOException;
    }

    /** @param answers start of the texts the browser shows at the end */
    private static void browser(Function<GoogleAuth.Attempt, URI> page, String answers, Then then, Runnable done) {
        cancelSignIn();
        problem = null;
        Thread t = new Thread(() -> {
            try {
                // Only this computer can reach this address, and the port is a new one each time.
                try (ServerSocket socket = new ServerSocket(0, 5, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}))) {
                    waiting = socket;
                    GoogleAuth.Attempt attempt = GoogleAuth.Attempt.start(socket.getLocalPort());
                    Util.getPlatform().openUri(page.apply(attempt));
                    then.accept(waitForAnswer(socket, attempt, answers));
                }
            } catch (DriveException e) {
                LOG.warn("Google sign-in didn't work: {}", e.getMessage());
                problem = e.kind();
            } catch (IOException e) {
                LOG.info("Google sign-in stopped: {}", e.getMessage()); // cancelled, or no answer
            } catch (Throwable e) {
                LOG.error("Google sign-in failed", e);
                problem = Kind.OTHER;
            } finally {
                waiting = null;
                Minecraft.getInstance().execute(done);
            }
        }, "Chain Link Google sign-in");
        t.setDaemon(true);
        t.start();
    }

    public static void cancelSignIn() {
        ServerSocket s = waiting;
        if (s == null) return;
        try {
            s.close();
        } catch (IOException ignored) {
            // it stops either way
        }
    }

    private static synchronized void finish(GoogleAuth.Tokens t) {
        loaded = true;
        refresh = t.refresh();
        tokens = t;
        signedIn = true;
        STORE.save(refresh); // when that isn't possible, the sign-in lasts until the game closes
    }

    /** The browser only says it worked once Google has really signed the player in. */
    private static GoogleAuth.Tokens waitForAnswer(ServerSocket socket, GoogleAuth.Attempt attempt, String answers) throws IOException {
        long until = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            socket.setSoTimeout((int) Math.max(1, until - System.currentTimeMillis()));
            try (Socket s = socket.accept()) {
                s.setSoTimeout(5_000);
                // Browsers may also ask for an icon, or open a connection and say nothing.
                try {
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                    String[] line = readLine(in).split(" ");
                    if (line.length < 2 || !line[0].equals("GET")) continue;
                    GoogleAuth.Tokens signedIn;
                    try {
                        String code = GoogleAuth.code(attempt, line[1]);
                        signedIn = code == null ? null : auth().exchange(attempt, code);
                    } catch (DriveException no) {
                        try {
                            answer(s, answers + "no");
                        } catch (IOException gone) {
                            LOG.debug("The browser didn't wait for the answer");
                        }
                        throw no;
                    }
                    try {
                        answer(s, signedIn == null ? null : answers + "yes");
                    } catch (IOException gone) {
                        LOG.debug("The browser didn't wait for the answer");
                    }
                    if (signedIn != null) return signedIn;
                } catch (DriveException no) {
                    throw no;
                } catch (IOException unusable) {
                    LOG.debug("Ignoring a request while waiting for Google");
                }
            } catch (SocketTimeoutException e) {
                throw new IOException("no answer in time");
            }
        }
    }

    private static String readLine(BufferedReader in) throws IOException {
        StringBuilder s = new StringBuilder();
        for (int c; (c = in.read()) >= 0 && c != '\n' && s.length() < 8192; ) if (c != '\r') s.append((char) c);
        return s.toString();
    }

    private static void answer(Socket s, String key) throws IOException {
        byte[] body = (key == null ? "" : "<!doctype html><meta charset=utf-8><title>Chain Link</title>"
                + "<body style='font:18px sans-serif;text-align:center;margin-top:20vh'>"
                + Component.translatable(key).getString()).getBytes(StandardCharsets.UTF_8);
        s.getOutputStream().write(("HTTP/1.1 " + (key == null ? "404 Not Found" : "200 OK")
                + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        s.getOutputStream().write(body);
        s.getOutputStream().flush();
    }

    /** Worker thread. */
    static void readAddress() {
        if (!signedIn || !address.isEmpty()) return;
        try {
            address = drive().account();
        } catch (IOException e) {
            LOG.debug("Couldn't read the Google address: {}", e.getMessage());
        }
    }

    /**
     * Signs out on this computer only. Telling Google to end it could also end it on the player's other computers.
     * Worlds stay where they are. Worker thread.
     */
    static synchronized void signOut() {
        load();
        forget();
        LOG.info("Signed out of Google on this computer");
    }
}
