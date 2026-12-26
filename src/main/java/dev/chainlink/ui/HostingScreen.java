package dev.chainlink.ui;

import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.discord.DiscordSession;
import dev.chainlink.e4mc.E4mcBridge;
import dev.chainlink.host.AllowListScreen;
import dev.chainlink.host.HostSafety;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * "While playing": the host's view of their open world, from the pause menu. Shows whether the world is open and
 * safe, the join link, who is allowed in (with Remove), and a button to close the world to friends.
 */
public final class HostingScreen extends Screen {
    private static final int ROW = 24, PAD = 8;
    private final Screen parent;
    private final List<Hit> hits = new ArrayList<>();
    private Component status = Component.empty();
    private final Scroller list = new Scroller();

    public HostingScreen(Screen parent) {
        super(Component.translatable("chainlink.host.title"));
        this.parent = parent;
    }

    private String worldName() {
        try {
            IntegratedServer s = minecraft.getSingleplayerServer();
            return s == null ? "" : s.getWorldData().getLevelName();
        } catch (Throwable t) {
            return "";
        }
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        hits.clear();
        Ore.background(g, width, height);
        ChainLinkNav.draw(g, font, width, mx, my, ChainLinkNav.Tab.WORLD, parent,
                (hx, hy, hw, hh, action) -> hits.add(new Hit(hx, hy, hw, hh, action)), this::onClose);
        int w = Math.min(380, width - 20), x = (width - w) / 2, y = ChainLinkNav.HEIGHT + 8;
        int h = height - y - 8;
        Ore.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - PAD * 2, cy = y + PAD;

        // Title row: chain icon, "<World> is open", whitelist badge, Close to friends.
        boolean published = minecraft.getSingleplayerServer() != null && minecraft.getSingleplayerServer().isPublished();
        boolean open = published && ChainLinkClient.LINK.current().isOpen();
        List<SafetyCheck.Warning> warnings = HostSafety.warnings();
        Ore.chainIcon(g, ix, cy);
        String world = worldName();
        Component head = Component.translatable(open ? "chainlink.host.open" : "chainlink.host.not_open",
                world.isEmpty() ? Component.translatable("chainlink.host.your_world").getString() : world)
                .withStyle(ChatFormatting.UNDERLINE);
        int bw = 100;
        boolean wlOn = !warnings.contains(SafetyCheck.Warning.WHITELIST_OFF);
        Component wlTag = Component.translatable(wlOn ? "chainlink.host.wl_on" : "chainlink.host.wl_off");
        int headW = iw - 24 - bw - (published ? font.width(wlTag) + 20 : 6);
        g.drawString(font, Component.literal(Ore.fit(font, head.getString(), headW)).withStyle(ChatFormatting.UNDERLINE),
                ix + 24, cy + 4, Ore.WHITE, false);
        int tagX = ix + 24 + Math.min(headW, font.width(head)) + 6;
        if (published) {
            Ore.tag(g, font, tagX, cy + 2, wlTag, wlOn ? Ore.OK_BG : Ore.BAD_BG, wlOn ? 0xFF9BD67E : Ore.RED);
        }
        if (open) {
            button(g, mx, my, ix + iw - bw, cy, bw, 18, Component.translatable("chainlink.host.close"), Ore.Style.DARK,
                    true, this::confirmClose);
        } else {
            button(g, mx, my, ix + iw - bw, cy, bw, 18, Component.translatable("chainlink.world.open_button"),
                    Ore.Style.GREEN, true, () -> minecraft.setScreen(new OpenToFriendsScreen(parent)));
        }
        cy += 24;

        // Safety warnings, each with a fix where there is one.
        for (SafetyCheck.Warning warning : warnings) {
            Ore.box(g, ix, cy, iw, 18, Ore.BAD_BG);
            String text = Component.translatable("chainlink.short." + warning.name().toLowerCase(Locale.ROOT)).getString();
            g.drawString(font, Ore.fit(font, text, iw - 60), ix + 6, cy + 5, Ore.WHITE, false);
            Runnable fix = switch (warning) {
                case WHITELIST_OFF -> HostSafety::turnWhitelistOn;
                case COMMANDS_FOR_EVERYONE -> HostSafety::restrictCommandsToHost;
                case ACCOUNT_CHECKS_OFF -> null;
            };
            Component fixLabel = Component.translatable("chainlink.check.fix");
            int fixW = Math.max(44, font.width(fixLabel) + 8);
            if (fix != null) button(g, mx, my, ix + iw - fixW - 2, cy + 1, fixW, 16, fixLabel, Ore.Style.LIGHT, true, fix);
            cy += 20;
        }

        // Discord banner: copying the link still works without Discord.
        DiscordSession session = DiscordSession.get();
        if (session.phase() != DiscordSession.Phase.READY) {
            boolean failed = session.phase() == DiscordSession.Phase.FAILED;
            boolean busy = !failed && session.phase() != DiscordSession.Phase.NOT_STARTED;
            Component text = Component.translatable(failed ? "chainlink.host.discord_down"
                    : busy ? "chainlink.host.discord_busy" : "chainlink.host.discord_off");
            var lines = font.split(text, iw - 70);
            int bh = Math.max(20, lines.size() * 10 + 8);
            Ore.box(g, ix, cy, iw, bh, Ore.WARN_BG);
            int ty = cy + 5;
            for (var l : lines) {
                g.drawString(font, l, ix + 6, ty, Ore.WHITE, false);
                ty += 10;
            }
            if (!busy) {
                button(g, mx, my, ix + iw - 58, cy + (bh - 16) / 2, 56, 16,
                        Component.translatable(failed ? "chainlink.host.retry" : "chainlink.host.sign_in"), Ore.Style.LIGHT,
                        true, () -> DiscordSession.get().start());
            }
            cy += bh + 4;
        }

        // Join link and Copy.
        if (open) {
            Optional<JoinAddress> address = ChainLinkClient.LINK.address();
            boolean allowed = HostSafety.sharingAllowed();
            g.drawString(font, Component.translatable("chainlink.host.link"), ix, cy + 5, Ore.MUTED, false);
            int lx = ix + font.width(Component.translatable("chainlink.host.link")) + 6;
            int lw = iw - (lx - ix) - 64;
            Ore.box(g, lx, cy, lw, 18, Ore.BLACK);
            String shown = !allowed ? Component.translatable("chainlink.copy.blocked_short").getString()
                    : address.map(JoinAddress::serverAddress).orElse("…");
            g.drawString(font, Ore.fit(font, shown, lw - 8), lx + 4, cy + 5, allowed ? Ore.WHITE : Ore.RED, false);
            button(g, mx, my, ix + iw - 60, cy, 60, 18, Component.translatable("chainlink.button.copy_short"), Ore.Style.GREEN,
                    allowed && address.isPresent(), () -> {
                        ChainLinkClient.CopyResult r = ChainLinkClient.copyLink();
                        status = Component.translatable("chainlink.copy." + r.name().toLowerCase(Locale.ROOT));
                    });
            cy += 22;
        }

        // Discord channel posting: optional, off until a webhook is set up.
        if (dev.chainlink.share.ChannelPost.supported()) {
            var hook = dev.chainlink.share.ChannelPost.webhook();
            Component label = hook.isPresent()
                    ? Component.translatable("chainlink.channel.row", hook.get().label())
                    : Component.translatable("chainlink.channel.row_off");
            g.drawString(font, Ore.fit(font, label.getString(), iw - 150), ix, cy + 5, Ore.MUTED, false);
            button(g, mx, my, ix + iw - 60, cy, 60, 18, Component.translatable(hook.isPresent()
                    ? "chainlink.channel.change" : "chainlink.channel.set_up"), Ore.Style.DARK, true,
                    () -> minecraft.setScreen(new ChannelScreen(this)));
            if (hook.isPresent()) {
                button(g, mx, my, ix + iw - 60 - 4 - 76, cy, 76, 18, Component.translatable("chainlink.channel.post"),
                        Ore.Style.LIGHT, open && HostSafety.sharingAllowed(), () -> {
                            status = Component.translatable("chainlink.channel.posting");
                            dev.chainlink.share.ChannelPost.post(r -> status = Component.translatable(
                                    "chainlink.channel.result." + r.name().toLowerCase(Locale.ROOT)));
                        });
            }
            cy += 24;
        }

        // Allowed to join.
        List<HostSafety.Allowed> allowedList = HostSafety.allowed();
        var hostProfile = minecraft.getGameProfile();
        UUID hostId = hostProfile == null ? null : hostProfile.getId();
        int guests = (int) allowedList.stream().filter(a -> !a.id().equals(hostId)).count();
        Component heading = Component.translatable("chainlink.host.allowed", guests).withStyle(ChatFormatting.UNDERLINE);
        g.drawString(font, heading, ix, cy + 4, Ore.WHITE, false);
        button(g, mx, my, ix + iw - 84, cy, 84, 16, Component.translatable("chainlink.host.add_friend"), Ore.Style.LIGHT, true,
                () -> minecraft.setScreen(new FriendsScreen(parent)));
        button(g, mx, my, ix + iw - 84 - 4 - 80, cy, 80, 16, Component.translatable("chainlink.host.add_name"),
                Ore.Style.DARK, true, () -> minecraft.setScreen(new AllowListScreen(this)));
        cy += 20;

        int footer = 34;
        int listH = y + h - footer - cy;
        Ore.box(g, ix, cy, iw, listH, 0xFF262728);
        Set<UUID> online = HostSafety.online();
        int top = cy + 2, view = listH - 4, content = allowedList.size() * ROW, barX = ix + iw - 4;
        int rw = content > view ? iw - Scroller.ROOM : iw;
        int ry = top - list.begin(g, hits, ix, top, rw, view, content);
        int over = list.mouseY(mx, my);
        if (allowedList.isEmpty()) {
            g.drawString(font, Component.translatable("chainlink.allow.empty"), ix + 6, ry + 6, Ore.MUTED, false);
        }
        for (int i = 0; i < allowedList.size(); i++, ry += ROW) {
            if (ry + ROW <= top || ry >= top + view) continue;
            HostSafety.Allowed a = allowedList.get(i);
            boolean isHost = a.id().equals(hostId);
            boolean here = online.contains(a.id());
            Ore.avatar(g, font, ix + 4, ry + 2, 18, a.name(), a.id(), !here && !isHost);
            g.drawString(font, Ore.fit(font, a.name(), rw - 200), ix + 28, ry + 7, Ore.WHITE, false);
            Component tag = Component.translatable(isHost ? "chainlink.allow.you"
                    : here ? "chainlink.host.in_world" : "chainlink.host.can_join");
            int tx = ix + rw - 66 - font.width(tag) - 14;
            Ore.tag(g, font, tx, ry + 5, tag, here ? Ore.OK_BG : Ore.PICK, here ? 0xFF9BD67E : Ore.MUTED);
            if (!isHost) {
                button(g, mx, over, ix + rw - 62, ry + 2, 58, 18, Component.translatable("chainlink.allow.remove"),
                        Ore.Style.DARK, true, () -> {
                            HostSafety.remove(a.id());
                            status = Component.translatable("chainlink.allow.removed", a.name());
                        });
            }
            if (i < allowedList.size() - 1) g.fill(ix + 2, ry + ROW - 1, ix + rw - 2, ry + ROW, Ore.ROW_LINE);
        }
        list.end(g, hits, barX, mx, my);

        // Footer: note and Done.
        int fy = y + h - footer + 8;
        Component note = status.getString().isEmpty() ? Component.translatable("chainlink.host.quit_note") : status;
        Component sharedLabel = Component.translatable("chainlink.shared.button");
        int sharedW = font.width(sharedLabel) + 14;
        button(g, mx, my, ix + iw - 84 - sharedW, fy, sharedW, 18, sharedLabel, Ore.Style.DARK,
                minecraft.getSingleplayerServer() != null, () -> minecraft.setScreen(new SharedWorldScreen(this)));
        g.drawString(font, Ore.fit(font, note.getString(), iw - 94 - sharedW), ix, fy + 5,
                status.getString().isEmpty() ? Ore.MUTED : Ore.AMBER, false);
        button(g, mx, my, ix + iw - 80, fy, 80, 18, Component.translatable("gui.done"), Ore.Style.LIGHT, true, this::onClose);

        super.render(g, mx, my, partialTick);
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, int h, Component label, Ore.Style style,
                        boolean enabled, Runnable action) {
        Ore.button(g, font, x, y, w, h, label, style, enabled && Ore.inside(mx, my, x, y, w, h), enabled);
        if (enabled) hits.add(new Hit(x, y, w, h, action));
    }

    private void confirmClose() {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (!yes) {
                minecraft.setScreen(this);
                return;
            }
            UpdatingCopiesScreen.beforeLeaving(this, false, () -> {
                boolean sent = E4mcBridge.stopTunnel();
                if (sent) {
                    HostSafety.disconnectGuests();
                    ChainLinkClient.LINK.close();
                }
                status = Component.translatable(sent ? "chainlink.host.closed" : "chainlink.host.close_failed");
                minecraft.setScreen(this);
            });
        }, Component.translatable("chainlink.host.close_confirm.title"),
                Component.translatable("chainlink.host.close_confirm.body")));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (list.click(mx, my)) return true;
            for (Hit hit : List.copyOf(hits)) {
                if (Ore.inside(mx, my, hit.x(), hit.y(), hit.w(), hit.h())) {
                    minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    hit.action().run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        return list.drag(my) || super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        list.release();
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        list.wheel(dy);
        return true;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // drawn in render()
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
