package dev.chainlink;

import dev.chainlink.mixin.DisconnectedScreenAccessor;
import dev.chainlink.shared.DriveInvite;
import dev.chainlink.shared.HostSwitch;
import dev.chainlink.shared.LastPlayed;
import dev.chainlink.shared.OpenRequests;
import dev.chainlink.shared.SharedWorld;
import dev.chainlink.sync.WorldSync;
import dev.chainlink.shared.WorldCopies;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.chainlink.core.link.HostLink;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.discord.DiscordSession;
import dev.chainlink.discord.Social;
import dev.chainlink.ui.FriendsScreen;
import dev.chainlink.ui.FriendWorldEntries;
import dev.chainlink.ui.HostingScreen;
import dev.chainlink.ui.MenuHotkey;
import dev.chainlink.ui.OpenToFriendsScreen;
import dev.chainlink.ui.OreToast;
import dev.chainlink.ui.SharedWorldEntries;
import dev.chainlink.ui.WaitingForHostScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import dev.chainlink.e4mc.E4mcBridge;
import dev.chainlink.host.AllowListScreen;
import dev.chainlink.host.HostSafety;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DisconnectedScreen;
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
            InputConstants.Type.KEYSYM, InputConstants.KEY_K, "key.categories.chainlink");

    public static final KeyMapping JOIN_KEY = new KeyMapping("key.chainlink.join", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.KEY_J, "key.categories.chainlink");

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
        NeoForge.EVENT_BUS.addListener(dev.chainlink.ui.Nicknames::onRenderNameTag);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onServerStarted);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onServerStopping);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> {
            SharedWorld.onServerStopped(e.getServer());
            WorldSync.onServerStopped(e.getServer());
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> SharedWorld.onServerTick(e.getServer()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) SharedWorld.onPlayerJoined(p);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) SharedWorld.onPlayerLeft(p);
        });
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onLoggingOut);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingIn e) -> WaitingForHostScreen.joined());
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onScreenOpening);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onScreenInit);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onScreenRender);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onScreenClick);
        MenuHotkey.register(NeoForge.EVENT_BUS);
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
            MenuHotkey.tick();
            while (JOIN_KEY.consumeClick()) {
                if (mc.screen == null) OreToast.joinKey();
            }
            if (tickCounter % 5 == 0) {
                FriendWorldEntries.tick(mc.screen);
                SharedWorldEntries.tick(mc.screen);
            }
        } catch (Throwable t) {
            LOG.debug("Friends key failed (ignored)", t);
        }
        if (++tickCounter < CHECK_EVERY_TICKS) return;
        tickCounter = 0;
        Social.get().tick();
        WorldCopies.tick();
        HostSwitch.tick();
        LastPlayed.tick();
        OpenRequests.tick();
        WorldSync.tick();
        OpenToFriendsScreen.PendingInvites.tick();
        try {
            dev.chainlink.share.ChannelPost.tick();
        } catch (Throwable t) {
            LOG.debug("Channel post check failed (ignored)", t);
        }
        try {
            updateWorldsButton();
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
        SharedWorld.onServerStarted(event.getServer());
        WorldSync.onServerStarted(event.getServer());
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        dev.chainlink.host.WorldAllowLists.onWorldStopping(event.getServer());
        SharedWorld.onServerStopping(event.getServer());
        LINK.close();
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        WorldCopies.onDisconnected();
        HostSwitch.onDisconnected();
        LINK.close();
    }

    // ---- chat messages ----

    /** A host picked this player for a copy of their world. In chat, so it doesn't interrupt play. */
    public static void askToKeepCopy(String world, String size) {
        say(Component.translatable("chainlink.copies.ask", world, size).append(" ")
                .append(action("chainlink.copies.ask.yes", "/chainlink copy_world yes")).append(" ")
                .append(action("chainlink.copies.ask.no", "/chainlink copy_world no")));
    }

    /** The world this player keeps a copy of is in a friend's Google Drive too. */
    public static void offerDrive(String keeper) {
        say(Component.translatable("chainlink.cloud.offer", keeper).append(" ")
                .append(action("chainlink.cloud.offer.yes", "/chainlink drive")));
    }

    public static void say(Component c) {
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
                .then(Commands.literal("copy_world")
                        .then(Commands.literal("yes").executes(ctx -> answerCopy(true)))
                        .then(Commands.literal("no").executes(ctx -> answerCopy(false))))
                .then(Commands.literal("drive").executes(ctx -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.tell(DriveInvite::open);
                    return 1;
                }))
                .then(Commands.literal("signout").executes(ctx -> {
                    DiscordSession.get().signOut();
                    ctx.getSource().sendSystemMessage(prefix().append(Component.translatable("chainlink.discord.signed_out")));
                    return 1;
                })));
    }

    private static int answerCopy(boolean keep) {
        boolean asked = WorldCopies.answer(keep);
        say(Component.translatable(!asked ? "chainlink.copies.not_asked" : keep ? "chainlink.copies.started"
                : "chainlink.copies.declined"));
        return asked ? 1 : 0;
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

    /** The Friends button on the title and multiplayer screens, which counts friends' open worlds. */
    private static Button worldsButton;

    /** Keeps the count right while the screen stays open. */
    private static void updateWorldsButton() {
        if (worldsButton == null) return;
        int worlds = Social.get().openWorlds().size();
        Component label = worlds > 0 ? Component.translatable("chainlink.button.friends_count", worlds)
                : Component.translatable("chainlink.button.friends");
        worldsButton.setMessage(label);
        worldsButton.setWidth(Math.max(100, Minecraft.getInstance().font.width(label) + 16));
    }

    /** When a shared world's host is gone, the game's "Connection lost" makes way for waiting for the next host. */
    private static void onScreenOpening(ScreenEvent.Opening event) {
        try {
            WaitingForHostScreen.insteadOf(event.getNewScreen()).ifPresent(event::setNewScreen);
            if (event.getNewScreen() instanceof DisconnectedScreen lost) {
                HostSwitch.insteadOf(((DisconnectedScreenAccessor) lost).chainlink$getDetails().reason())
                        .ifPresent(event::setNewScreen);
            }
        } catch (Throwable t) {
            LOG.warn("Could not offer to wait for another host: {}", t.toString());
        }
    }

    private static void onScreenInit(ScreenEvent.Init.Post event) {
        try {
            var screen0 = event.getScreen();
            if (screen0 instanceof TitleScreen || screen0 instanceof JoinMultiplayerScreen) {
                worldsButton = Button.builder(Component.empty(), b -> Minecraft.getInstance().setScreen(new FriendsScreen(screen0)))
                        .bounds(6, 6, 100, 20).build();
                updateWorldsButton();
                event.addListener(worldsButton);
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
            // Nothing goes in the bottom-left corner: the world's hosting panel and join link live under
            // Friends > Your world. The only extra button is Open to friends, in vanilla's Open to LAN slot.
            if (mc.getSingleplayerServer() == null || mc.getSingleplayerServer().isPublished()) return;
            Button lan = findOpenToLanButton(event);
            if (lan == null) return; // another mod moved it; Open to friends is still under Friends > Your world
            // e4mc adds no pause menu buttons of its own: it starts its tunnel when the world is published,
            // which Open to friends does.
            event.removeListener(lan);
            event.addListener(Button.builder(Component.translatable("chainlink.world.open_button"),
                            b -> mc.setScreen(new OpenToFriendsScreen(screen)))
                    .bounds(lan.getX(), lan.getY(), lan.getWidth(), lan.getHeight()).build());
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
            int y = screen.height - 16 - 10 * (lastWarnings.size() - 1);
            for (SafetyCheck.Warning w : lastWarnings) {
                event.getGuiGraphics().drawString(Minecraft.getInstance().font,
                        Component.translatable("chainlink.short." + w.name().toLowerCase(Locale.ROOT)), 6, y, 0xFFFF5555);
                y += 10;
            }
        } catch (Throwable t) {
            LOG.debug("Could not draw warnings (ignored)", t);
        }
    }
}
