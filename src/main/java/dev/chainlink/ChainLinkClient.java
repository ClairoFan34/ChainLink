package dev.chainlink;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.chainlink.core.link.HostLink;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.discord.DiscordSession;
import dev.chainlink.discord.DiscordTestScreen;
import dev.chainlink.discord.Social;
import dev.chainlink.ui.FriendsScreen;
import dev.chainlink.ui.FriendWorldEntries;
import dev.chainlink.ui.HostingScreen;
import dev.chainlink.ui.OpenToFriendsScreen;
import dev.chainlink.ui.OreToast;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;
import dev.chainlink.e4mc.E4mcBridge;
import dev.chainlink.host.AllowListScreen;
import dev.chainlink.host.HostSafety;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Client wiring: read e4mc's address, keep the world safe to share, and let the host copy the link. */
public final class ChainLinkClient {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink");
    private static final int CHECK_EVERY_TICKS = 20;

    public static final HostLink LINK = new HostLink(t -> LOG.error("Chain Link listener failed (ignored)", t));
    private static int tickCounter;
    private static List<SafetyCheck.Warning> lastWarnings = List.of();

    public static final KeyMapping FRIENDS_KEY = new KeyMapping("key.chainlink.friends", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.chainlink");

    public static final KeyMapping JOIN_KEY = new KeyMapping("key.chainlink.join", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, "key.categories.chainlink");

    private ChainLinkClient() {}

    static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.register(FRIENDS_KEY);
        event.register(JOIN_KEY);
    }

    static void init() {
        LINK.addListener(s -> {
            LOG.info(s.isOpen() ? "World is open to friends via e4mc" : "World link closed");
            if (s.isOpen()) Minecraft.getInstance().execute(ChainLinkClient::announceOpen);
            else {
                lastWarnings = List.of();
                Minecraft.getInstance().execute(() -> Social.get().onLinkClosed());
            }
        });
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onClientTick);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onServerStarted);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onServerStopping);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onLoggingOut);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onScreenInit);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onScreenRender);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onScreenClick);
    }

    /** From {@code ChatComponentMixin}. Never throws. */
    public static void onChatLine(Component message) {
        try {
            E4mcBridge.readAnnouncement(message).ifPresent(LINK::open);
        } catch (Throwable t) {
            LOG.debug("Ignoring chat line error", t);
        }
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        DiscordSession.get().startSilentlyIfSignedIn();
        DiscordSession.get().tick();
        try {
            Minecraft mc = Minecraft.getInstance();
            while (FRIENDS_KEY.consumeClick()) {
                if (mc.screen == null) mc.setScreen(new FriendsScreen(null));
            }
            while (JOIN_KEY.consumeClick()) {
                if (mc.screen == null) OreToast.joinKey();
            }
            if (tickCounter % 5 == 0) FriendWorldEntries.tick(mc.screen);
        } catch (Throwable t) {
            LOG.debug("Friends key failed (ignored)", t);
        }
        if (++tickCounter < CHECK_EVERY_TICKS) return;
        tickCounter = 0;
        Social.get().tick();
        OpenToFriendsScreen.PendingInvites.tick();
        try {
            dev.chainlink.share.ChannelPost.tick();
        } catch (Throwable t) {
            LOG.debug("Channel post check failed (ignored)", t);
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            boolean hosting = mc.getSingleplayerServer() != null && mc.getSingleplayerServer().isPublished();
            if (LINK.current().isOpen() && (!hosting || E4mcBridge.tunnelState() == E4mcBridge.Tunnel.STOPPED)) {
                LINK.close();
            }
            if (hosting) {
                List<SafetyCheck.Warning> now = HostSafety.warnings();
                for (SafetyCheck.Warning w : now) {
                    if (!lastWarnings.contains(w)) postWarning(w); // warn once each time a problem appears
                }
                lastWarnings = now;
            }
        } catch (Throwable t) {
            LOG.debug("Periodic check failed (ignored)", t);
        }
    }

    private static void onServerStarted(ServerStartedEvent event) {
        dev.chainlink.host.WorldAllowLists.onWorldLoaded(event.getServer());
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        dev.chainlink.host.WorldAllowLists.onWorldStopping(event.getServer());
        LINK.close();
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        LINK.close();
    }

    // ---- chat messages ----

    private static void say(Component c) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.gui.getChat().addMessage(prefix().append(c));
    }

    private static MutableComponent prefix() {
        return Component.literal("[Chain Link] ").withStyle(ChatFormatting.AQUA);
    }

    private static MutableComponent action(String key, String command) {
        return Component.translatable(key).withStyle(s -> s.withColor(ChatFormatting.YELLOW).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command)));
    }

    private static void announceOpen() {
        try {
            int count = HostSafety.allowed().size();
            say(Component.translatable("chainlink.open.summary", count).append(" ")
                    .append(action("chainlink.action.who", "/chainlink who")));
            lastWarnings = HostSafety.warnings();
            for (SafetyCheck.Warning w : lastWarnings) postWarning(w);
        } catch (Throwable t) {
            LOG.debug("Could not post the open summary", t);
        }
    }

    private static void postWarning(SafetyCheck.Warning w) {
        MutableComponent line = Component.translatable("chainlink.warn." + w.name().toLowerCase(Locale.ROOT))
                .withStyle(ChatFormatting.RED);
        switch (w) {
            case WHITELIST_OFF -> line.append(" ").append(action("chainlink.action.fix", "/chainlink fix whitelist"));
            case COMMANDS_FOR_EVERYONE -> line.append(" ").append(action("chainlink.action.fix", "/chainlink fix commands"));
            case ACCOUNT_CHECKS_OFF -> { } // can't be fixed from inside the game
        }
        say(line);
    }

    // ---- copy link: needs only e4mc, works with Discord down ----

    public enum CopyResult { COPIED, NOT_OPEN, BLOCKED }

    public static CopyResult copyLink() {
        Optional<JoinAddress> address = LINK.address();
        if (address.isEmpty()) return CopyResult.NOT_OPEN;
        if (!HostSafety.sharingAllowed()) return CopyResult.BLOCKED;
        Minecraft.getInstance().keyboardHandler.setClipboard(address.get().serverAddress());
        return CopyResult.COPIED;
    }

    // ---- commands ----

    private static void onRegisterCommands(RegisterClientCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("chainlink")
                .executes(ctx -> status(ctx.getSource()))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("copy").executes(ctx -> {
                    CopyResult r = copyLink();
                    ctx.getSource().sendSystemMessage(prefix().append(Component.translatable(
                            "chainlink.copy." + r.name().toLowerCase(Locale.ROOT))));
                    return r == CopyResult.COPIED ? 1 : 0;
                }))
                .then(Commands.literal("who").executes(ctx -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.getSingleplayerServer() == null) {
                        ctx.getSource().sendSystemMessage(prefix().append(Component.translatable("chainlink.allow.not_hosting")));
                        return 0;
                    }
                    mc.tell(() -> mc.setScreen(new HostingScreen(null)));
                    return 1;
                }))
                .then(Commands.literal("allow").then(Commands.argument("name", StringArgumentType.word()).executes(ctx -> {
                    String name = StringArgumentType.getString(ctx, "name");
                    HostSafety.allow(name).thenAccept(r -> Minecraft.getInstance().execute(() ->
                            say(Component.translatable("chainlink.allow.result." + r.name().toLowerCase(Locale.ROOT), name))));
                    return 1;
                })))
                .then(Commands.literal("fix")
                        .then(Commands.literal("whitelist").executes(ctx -> {
                            HostSafety.turnWhitelistOn();
                            ctx.getSource().sendSystemMessage(prefix().append(Component.translatable("chainlink.fixed.whitelist")));
                            return 1;
                        }))
                        .then(Commands.literal("commands").executes(ctx -> {
                            HostSafety.restrictCommandsToHost();
                            ctx.getSource().sendSystemMessage(prefix().append(Component.translatable("chainlink.fixed.commands")));
                            return 1;
                        })))
                .then(Commands.literal("signout").executes(ctx -> {
                    DiscordSession.get().signOut();
                    ctx.getSource().sendSystemMessage(prefix().append(Component.translatable("chainlink.discord.signed_out")));
                    return 1;
                }))
                .then(Commands.literal("discordtest").executes(ctx -> {
                    // Open next tick: the chat screen closes itself after a command runs.
                    Minecraft mc = Minecraft.getInstance();
                    mc.tell(() -> {
                        mc.setScreen(new DiscordTestScreen());
                        DiscordSession.get().start();
                    });
                    return 1;
                })));
    }

    private static int status(CommandSourceStack source) {
        Optional<JoinAddress> address = LINK.address();
        String tunnel = E4mcBridge.tunnelState().name().toLowerCase(Locale.ROOT);
        if (address.isPresent()) {
            String text = address.get().serverAddress();
            Component link = Component.literal(text).withStyle(s -> s.withColor(ChatFormatting.GREEN)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, text))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.translatable("chat.copy.click"))));
            if (HostSafety.sharingAllowed()) {
                source.sendSystemMessage(prefix().append(Component.translatable("chainlink.status.open", link, tunnel)));
            } else {
                source.sendSystemMessage(prefix().append(Component.translatable("chainlink.status.blocked", tunnel)));
            }
        } else {
            source.sendSystemMessage(prefix().append(Component.translatable("chainlink.status.closed", tunnel)));
        }
        for (SafetyCheck.Warning w : HostSafety.warnings()) postWarning(w);
        return 1;
    }

    // ---- pause menu ----

    private static void onScreenInit(ScreenEvent.Init.Post event) {
        try {
            var screen0 = event.getScreen();
            if (screen0 instanceof TitleScreen || screen0 instanceof JoinMultiplayerScreen) {
                int invites = Social.get().invites().size();
                Component label = invites > 0 ? Component.translatable("chainlink.button.friends_count", invites)
                        : Component.translatable("chainlink.button.friends");
                int bw = Math.max(100, Minecraft.getInstance().font.width(label) + 16);
                event.addListener(Button.builder(label, b -> Minecraft.getInstance().setScreen(new FriendsScreen(screen0)))
                        .bounds(6, 6, bw, 20).build());
                return;
            }
        } catch (Throwable t) {
            LOG.debug("Could not add Friends button (ignored)", t);
        }
        if (!(event.getScreen() instanceof PauseScreen screen)) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            event.addListener(Button.builder(Component.translatable("chainlink.button.friends"),
                            b -> mc.setScreen(new FriendsScreen(screen)))
                    .bounds(6, 6, 100, 20).build());
            if (mc.getSingleplayerServer() == null) return;
            if (!mc.getSingleplayerServer().isPublished()) {
                Button lan = findOpenToLanButton(event);
                var openToFriends = Button.builder(Component.translatable("chainlink.world.open_button"),
                        b -> mc.setScreen(new OpenToFriendsScreen(screen)));
                if (lan != null) {
                    // Take over vanilla's "Open to LAN" slot. e4mc adds no pause menu buttons of its own: it starts
                    // its tunnel when the world is published, which "Open to friends" does.
                    openToFriends.bounds(lan.getX(), lan.getY(), lan.getWidth(), lan.getHeight());
                    event.removeListener(lan);
                } else {
                    openToFriends.bounds(6, screen.height - 26, 140, 20);
                }
                event.addListener(openToFriends.build());
                return;
            }
            if (LINK.current().isOpen()) {
                boolean allowed = HostSafety.sharingAllowed();
                Button copy = Button.builder(Component.translatable("chainlink.button.copy"), b ->
                                b.setMessage(Component.translatable(copyLink() == CopyResult.COPIED
                                        ? "chainlink.button.copied" : "chainlink.copy.blocked_short")))
                        .bounds(6, screen.height - 26, 140, 20).build();
                copy.active = allowed;
                if (!allowed) copy.setTooltip(Tooltip.create(Component.translatable("chainlink.copy.blocked")));
                event.addListener(copy);
            }
            var host = mc.getGameProfile();
            long guests = HostSafety.allowed().stream()
                    .filter(a -> host == null || !a.id().equals(host.getId())).count();
            Component hostingLabel = Component.translatable("chainlink.button.hosting", guests);
            event.addListener(Button.builder(hostingLabel, b -> mc.setScreen(new HostingScreen(screen)))
                    .bounds(6, screen.height - 48, Math.max(140, mc.font.width(hostingLabel) + 16), 20).build());
        } catch (Throwable t) {
            LOG.debug("Could not add pause menu buttons (ignored)", t);
        }
    }

    /** Vanilla's "Open to LAN" button on the pause menu, or null when it is missing (published, or moved by another mod). */
    private static Button findOpenToLanButton(ScreenEvent.Init.Post event) {
        for (var listener : event.getListenersList()) {
            if (listener instanceof Button b && b.getMessage().getContents() instanceof TranslatableContents t
                    && "menu.shareToLan".equals(t.getKey())) {
                return b;
            }
        }
        return null;
    }

    /** Clicks on a toast's Join button, in any menu. */
    private static void onScreenClick(ScreenEvent.MouseButtonPressed.Pre event) {
        try {
            if (event.getButton() == 0 && OreToast.click(event.getMouseX(), event.getMouseY())) event.setCanceled(true);
        } catch (Throwable t) {
            LOG.debug("Toast click failed (ignored)", t);
        }
    }

    private static void onScreenRender(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof PauseScreen screen) || lastWarnings.isEmpty()) return;
        try {
            int y = screen.height - 62 - 10 * (lastWarnings.size() - 1);
            for (SafetyCheck.Warning w : lastWarnings) {
                event.getGuiGraphics().drawString(Minecraft.getInstance().font,
                        Component.translatable("chainlink.short." + w.name().toLowerCase(Locale.ROOT)), 6, y, 0xFF5555);
                y += 10;
            }
        } catch (Throwable t) {
            LOG.debug("Could not draw warnings (ignored)", t);
        }
    }
}
