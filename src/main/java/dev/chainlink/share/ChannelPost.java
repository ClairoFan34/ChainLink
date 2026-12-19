package dev.chainlink.share;

import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.share.Webhook;
import dev.chainlink.discord.TokenStore;
import dev.chainlink.host.HostSafety;
import dev.chainlink.ui.OreToast;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Optional: posts the join link to a Discord channel through a webhook. Off until the host sets a webhook up, and
 * even then it only posts when the host asks (a button, or a box ticked when opening the world).
 *
 * <p>The webhook URL is a password. It lives in the system password store (Windows Credential Manager or the macOS
 * Keychain), never in a file or the config folder, and is never logged or shown; only its last digits are.
 * Posting never blocks the game and never affects copying the link.
 */
public final class ChannelPost {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/share");
    private static final TokenStore STORE = TokenStore.webhook();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private static Optional<Webhook> cached;
    private static boolean pending;
    private static long pendingSince;

    public enum Result { POSTED, NOT_SET, NOT_OPEN, BLOCKED, FAILED }

    private ChannelPost() {}

    public static boolean supported() {
        return TokenStore.supported();
    }

    /** The saved webhook, read once from the password store. */
    public static synchronized Optional<Webhook> webhook() {
        if (cached == null) cached = STORE.load().flatMap(Webhook::parse);
        return cached;
    }

    public static synchronized boolean save(Webhook webhook) {
        boolean ok = STORE.save(webhook.secret());
        if (ok) cached = Optional.of(webhook);
        return ok;
    }

    public static synchronized void forget() {
        STORE.delete();
        cached = Optional.empty();
    }

    /** Posts the link now. {@code done} runs on the client thread. */
    public static void post(Consumer<Result> done) {
        Minecraft mc = Minecraft.getInstance();
        Optional<Webhook> hook = webhook();
        Optional<JoinAddress> address = ChainLinkClient.LINK.address();
        if (hook.isEmpty()) {
            done.accept(Result.NOT_SET);
            return;
        }
        if (address.isEmpty()) {
            done.accept(Result.NOT_OPEN);
            return;
        }
        if (!HostSafety.sharingAllowed()) { // the whitelist must be on before the link goes anywhere
            done.accept(Result.BLOCKED);
            return;
        }
        String world = "";
        IntegratedServer server = mc.getSingleplayerServer();
        if (server != null) world = server.getWorldData().getLevelName();
        String body = Webhook.body(mc.getUser().getName(), world, address.get().serverAddress());
        HttpRequest request = HttpRequest.newBuilder(hook.get().uri())
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("User-Agent", "ChainLink (Minecraft mod)")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HTTP.sendAsync(request, HttpResponse.BodyHandlers.discarding()).whenComplete((response, error) -> {
            Result r;
            if (error != null) {
                LOG.warn("Posting the link to Discord failed: {}", error.getClass().getSimpleName());
                r = Result.FAILED;
            } else if (response.statusCode() / 100 != 2) {
                LOG.warn("Discord refused the channel post (HTTP {})", response.statusCode());
                r = Result.FAILED;
            } else {
                r = Result.POSTED;
            }
            mc.execute(() -> done.accept(r));
        });
    }

    /** Posts once the world is open and safe (used when the host ticked "post to channel" before opening). */
    public static void postWhenOpen() {
        pending = true;
        pendingSince = System.currentTimeMillis();
    }

    /** From the client tick, once a second. */
    public static void tick() {
        if (!pending) return;
        if (System.currentTimeMillis() - pendingSince > 60_000) {
            pending = false;
            return;
        }
        if (!ChainLinkClient.LINK.current().isOpen() || !HostSafety.sharingAllowed()) return;
        pending = false;
        post(ChannelPost::toast);
    }

    public static void toast(Result r) {
        OreToast.info(Component.literal("Chain Link"),
                Component.translatable("chainlink.channel.result." + r.name().toLowerCase(java.util.Locale.ROOT)));
    }
}
