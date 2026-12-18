package dev.chainlink;

import com.mojang.brigadier.CommandDispatcher;
import dev.chainlink.core.link.HostLink;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.discord.DiscordSession;
import dev.chainlink.discord.DiscordTestScreen;
import dev.chainlink.e4mc.E4mcBridge;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

/** Client wiring for stage 1: read e4mc's address, track open/closed, and let the host copy the link. */
public final class ChainLinkClient {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink");
    private static final int LIVENESS_CHECK_TICKS = 20;

    public static final HostLink LINK = new HostLink(t -> LOG.error("Chain Link listener failed (ignored)", t));
    private static int tickCounter;

    private ChainLinkClient() {}

    static void init() {
        LINK.addListener(s -> LOG.info(s.isOpen() ? "World is open to friends via e4mc" : "World link closed"));
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onClientTick);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onServerStopping);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onLoggingOut);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(ChainLinkClient::onScreenInit);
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
        DiscordSession.get().tick();
        if (!LINK.current().isOpen() || ++tickCounter < LIVENESS_CHECK_TICKS) return;
        tickCounter = 0;
        try {
            Minecraft mc = Minecraft.getInstance();
            boolean hosting = mc.getSingleplayerServer() != null && mc.getSingleplayerServer().isPublished();
            if (!hosting || E4mcBridge.tunnelState() == E4mcBridge.Tunnel.STOPPED) LINK.close();
        } catch (Throwable t) {
            LOG.debug("Liveness check failed (ignored)", t);
        }
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        LINK.close();
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        LINK.close();
    }

    // ---- Copy link: works with Discord down, needs nothing but e4mc. ----

    /** Copies the join address. Returns false when no world is open. */
    public static boolean copyLink() {
        Optional<JoinAddress> address = LINK.address();
        if (address.isEmpty()) return false;
        Minecraft.getInstance().keyboardHandler.setClipboard(address.get().serverAddress());
        return true;
    }

    private static void onRegisterCommands(RegisterClientCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("chainlink")
                .executes(ctx -> status(ctx.getSource()))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("discordtest").executes(ctx -> {
                    // Open next tick: the chat screen closes itself after a command runs.
                    Minecraft mc = Minecraft.getInstance();
                    mc.tell(() -> {
                        mc.setScreen(new DiscordTestScreen());
                        DiscordSession.get().start();
                    });
                    return 1;
                }))
                .then(Commands.literal("copy").executes(ctx -> {
                    if (copyLink()) {
                        ctx.getSource().sendSystemMessage(prefix().append(Component.translatable("chainlink.link.copied")));
                        return 1;
                    }
                    ctx.getSource().sendSystemMessage(prefix().append(Component.translatable("chainlink.link.none")));
                    return 0;
                })));
    }

    private static int status(CommandSourceStack source) {
        Optional<JoinAddress> address = LINK.address();
        String tunnel = E4mcBridge.tunnelState().name().toLowerCase(java.util.Locale.ROOT);
        if (address.isPresent()) {
            String text = address.get().serverAddress();
            Component link = Component.literal(text).withStyle(s -> s.withColor(ChatFormatting.GREEN)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, text))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.translatable("chat.copy.click"))));
            source.sendSystemMessage(prefix().append(Component.translatable("chainlink.status.open", link, tunnel)));
        } else {
            source.sendSystemMessage(prefix().append(Component.translatable("chainlink.status.closed", tunnel)));
        }
        return 1;
    }

    private static net.minecraft.network.chat.MutableComponent prefix() {
        return Component.literal("[Chain Link] ").withStyle(ChatFormatting.AQUA);
    }

    // ---- Pause menu button ----

    private static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof PauseScreen screen) || !LINK.current().isOpen()) return;
        try {
            Button button = Button.builder(Component.translatable("chainlink.button.copy"), b -> {
                        b.setMessage(Component.translatable(copyLink() ? "chainlink.button.copied" : "chainlink.link.none"));
                    })
                    .bounds(6, screen.height - 26, 120, 20)
                    .build();
            event.addListener(button);
        } catch (Throwable t) {
            LOG.debug("Could not add pause menu button (ignored)", t);
        }
    }
}
