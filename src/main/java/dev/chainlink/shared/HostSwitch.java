package dev.chainlink.shared;

import dev.chainlink.ChainLinkClient;
import dev.chainlink.discord.Social;
import dev.chainlink.host.HostSafety;
import dev.chainlink.shared.CopyMessages.HostAnswer;
import dev.chainlink.shared.CopyMessages.HostAsk;
import dev.chainlink.shared.CopyMessages.InWorld;
import dev.chainlink.shared.CopyMessages.Moving;
import dev.chainlink.ui.HostAskScreen;
import dev.chainlink.ui.SharedGateScreen;
import dev.chainlink.ui.WaitingForHostScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.HttpUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Everything around a shared world changing hosts, on the computers of the friends who play in it: being asked to host,
 * leaving when the world moves, and noticing that the host is gone. Client thread.
 */
public final class HostSwitch {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/shared");
    /** Reasons for a lost connection that mean the host is gone, not that they sent this player away. */
    private static final Set<String> HOST_GONE = Set.of("disconnect.endOfStream", "disconnect.timeout", "disconnect.lost",
            "disconnect.genericReason", "multiplayer.disconnect.generic", "multiplayer.disconnect.server_shutdown");
    private static final long JUST_LEFT_MS = 5_000;

    /** The shared world we're playing in at a friend's, or null. */
    private static InWorld here;
    /** The one we were in just before the connection ended. */
    private static InWorld left;
    private static long leftAt;
    /** The host's question, until it's answered. */
    private static HostAskScreen question;
    private static long askedAt;
    /** The world that opens to friends by itself once it has loaded, because this player took it over. */
    private static UUID opening;
    /** Hosts already warned about, so each opening is only mentioned once. */
    private static String warned = "";

    private HostSwitch() {}

    // ---- from the host's game ----

    static void onInWorld(InWorld m) {
        if (Minecraft.getInstance().getSingleplayerServer() != null) return;
        here = new InWorld(m.world(), WorldCopies.clean(m.name()), WorldCopies.clean(m.host()), m.mayHost());
    }

    static void onHostAsk(HostAsk m) {
        Minecraft mc = Minecraft.getInstance();
        if (here == null || !here.world().equals(m.world()) || !here.mayHost()) return;
        askedAt = System.currentTimeMillis();
        question = new HostAskScreen(mc.screen, here.host(), here.name(), yes -> {
            question = null;
            if (yes) {
                WorldCopies.agreeToHost(m.world());
                ChainLinkClient.say(Component.translatable("chainlink.host_ask.started"));
            }
            var connection = mc.getConnection();
            if (connection != null && connection.hasChannel(HostAnswer.TYPE)) connection.send(new HostAnswer(yes));
        });
        mc.setScreen(question);
    }

    /** The question comes back if another screen took its place, like the one after dying, and goes when it's too late. */
    private static void keepAsking() {
        if (question == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (System.currentTimeMillis() - askedAt > SharedWorld.ANSWER_MS) {
            if (mc.screen == question) question.onClose();
            question = null;
        } else if (mc.screen == null) mc.setScreen(question);
    }

    static void onMoving(Moving m) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSingleplayerServer() != null || here == null || !here.world().equals(m.world())) return;
        String name = here.name();
        Set<String> over = Social.get().openingsOf(m.world());
        String to = WorldCopies.clean(m.to());
        LOG.info(m.you() ? "This computer hosts the shared world from now on" : "The shared world is moving to another host");
        leaveWorld();
        Screen menu = new TitleScreen();
        if (m.you()) SharedGateScreen.takeOver(m.world(), menu);
        else mc.setScreen(new WaitingForHostScreen(m.world(), name, to, null, over));
    }

    // ---- on the old host's computer ----

    /** The next host has everything: closes the world here and waits to join it there. */
    public static void letGo(String to) {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        Optional<UUID> world = SharedWorld.world();
        if (server == null || world.isEmpty()) return;
        String name = server.getWorldData().getLevelName();
        leaveWorld();
        mc.setScreen(new WaitingForHostScreen(world.get(), name, to, null, Set.of()));
    }

    /** Like Save and Quit or Disconnect. The caller picks the next screen. */
    private static void leaveWorld() {
        Minecraft mc = Minecraft.getInstance();
        boolean local = mc.isLocalServer();
        if (mc.level != null) mc.level.disconnect();
        if (local) mc.disconnect(new GenericMessageScreen(Component.translatable("menu.savingLevel")));
        else mc.disconnect();
    }

    // ---- the host is gone ----

    public static void onDisconnected() {
        left = here;
        leftAt = System.currentTimeMillis();
        DriveInvite.onDisconnected();
        here = null;
        question = null;
    }

    /** From the game's "Connection lost" screen: the one to show instead, if the world could go on elsewhere. */
    public static Optional<Screen> insteadOf(Component reason) {
        InWorld was = left;
        left = null;
        if (was == null || System.currentTimeMillis() - leftAt > JUST_LEFT_MS) return Optional.empty();
        if (!(reason.getContents() instanceof TranslatableContents t) || !HOST_GONE.contains(t.getKey())) return Optional.empty();
        // The generic one is an internal error message.
        Component shown = t.getKey().equals("disconnect.genericReason") ? Component.translatable("disconnect.lost") : reason;
        return Optional.of(new WaitingForHostScreen(was.world(), was.name(), was.host(), shown,
                Social.get().openingsOf(was.world())));
    }

    // ---- hosting ----

    /** The world that's about to load opens to friends by itself. */
    public static void openWhenLoaded(UUID world) {
        opening = world;
    }

    /** It didn't load. */
    public static void dontOpen() {
        opening = null;
    }

    /** Every second from the client tick. */
    public static void tick() {
        keepAsking();
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) return;
        Optional<UUID> world = SharedWorld.world();
        if (opening != null) {
            boolean right = world.filter(opening::equals).isPresent();
            opening = null;
            if (right) openToFriends(server);
            return;
        }
        if (world.isPresent() && server.isPublished()) warnAboutSecondHost(world.get());
    }

    static void openToFriends(IntegratedServer server) {
        if (server.isPublished()) return;
        boolean open = HostSafety.publish(server, server.getDefaultGameType(), false, HttpUtil.getAvailablePort());
        ChainLinkClient.say(Component.translatable(open ? "chainlink.moving.hosting" : "commands.publish.failed"));
    }

    /** Nothing can stop two members from hosting at once, but both are told. */
    private static void warnAboutSecondHost(UUID world) {
        Social social = Social.get();
        Optional<Long> other = social.hostOf(world, Set.of());
        if (other.isEmpty()) return;
        String opening = String.join(",", social.openingsOf(world));
        if (opening.equals(warned)) return;
        warned = opening;
        // Their Discord name isn't used: chat is written to the log.
        ChainLinkClient.say(Component.translatable("chainlink.moving.two_hosts",
                social.minecraftName(other.get()).orElse("?")));
    }
}
