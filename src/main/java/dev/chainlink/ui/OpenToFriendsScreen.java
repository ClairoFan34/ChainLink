package dev.chainlink.ui;

import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.core.safety.WorldAllowList;
import dev.chainlink.core.social.FriendView;
import dev.chainlink.discord.Social;
import dev.chainlink.host.HostSafety;
import dev.chainlink.host.WorldAllowLists;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.HttpUtil;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * "Open to friends": pick who can join, check safety, then open the world (commands off for guests) and invite.
 * Invites go out only once e4mc has an address and the whitelist is on.
 */
public final class OpenToFriendsScreen extends Screen {
    private static final int ROW = 24;
    private final Screen parent;
    private final Set<Long> picked = new LinkedHashSet<>();
    /** "Also post the link to the Discord channel": off every time, the host ticks it when they want it. */
    private boolean postToChannel;
    private final List<Hit> hits = new ArrayList<>();
    private int scroll;
    private Component status = Component.empty();

    /** Vanilla's Open to LAN settings (game mode, commands, port). Made when the screen first opens. */
    private OpenSettingsScreen.Settings lan;

    private record Hit(int x, int y, int w, int h, Runnable action) {}

    public OpenToFriendsScreen(Screen parent) {
        super(Component.translatable("chainlink.open.title"));
        this.parent = parent;
    }

    /** Ticks the friends who were allowed on this world last time, once, when the screen first opens. */
    private boolean rememberedPicks;

    @Override
    protected void init() {
        super.init();
        if (rememberedPicks) return;
        rememberedPicks = true;
        IntegratedServer server = minecraft.getSingleplayerServer();
        // Like vanilla's Open to LAN, guests start in the world's game mode.
        if (server != null) lan = new OpenSettingsScreen.Settings(server.getDefaultGameType());
        // Only before opening: once the world is open, ticking someone means sending them another invite.
        if (server == null || server.isPublished() || !Social.get().ready()) return;
        List<WorldAllowList.Player> saved = WorldAllowLists.saved(server);
        if (saved.isEmpty()) return;
        // Friends without Chain Link: bring back the Minecraft name typed for them before, so they can be picked.
        WorldAllowList.namesByFriend(saved).forEach((id, name) -> {
            if (Social.get().minecraftName(id).isEmpty()) Social.get().setTypedName(id, name);
        });
        Map<Long, String> names = new LinkedHashMap<>();
        for (FriendView.Friend f : candidates()) names.put(f.discordId(), f.minecraftName().orElse(null));
        for (long id : WorldAllowList.picks(saved, names)) {
            if (names.get(id) != null) picked.add(id); // a friend can only be invited once their name is known
        }
    }

    private List<FriendView.Friend> candidates() {
        List<FriendView.Friend> out = new ArrayList<>();
        for (FriendView.Group g : FriendView.group(Social.get().friends(), "")) out.addAll(g.friends());
        return out;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Ore.background(g, width, height);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        hits.clear();
        super.render(g, mx, my, pt);
        ChainLinkNav.draw(g, font, width, mx, my, ChainLinkNav.Tab.WORLD, parent,
                (hx, hy, hw, hh, action) -> hits.add(new Hit(hx, hy, hw, hh, action)), this::onClose);
        int top = ChainLinkNav.HEIGHT + 8;
        int w = Math.min(width - 16, 460), h = Math.min(height - top - 8, 280);
        int x = (width - w) / 2, y = top + (height - top - 8 - h) / 2;
        Ore.panel(g, x, y, w, h);
        IntegratedServer server = minecraft.getSingleplayerServer();
        String world = server == null ? "your world" : server.getWorldData().getLevelName();
        g.fill(x + 1, y + 1, x + w - 1, y + 22, Ore.BLACK);
        g.drawString(font, Ore.fit(font, Component.translatable("chainlink.open.heading", world).getString(), w - 16), x + 8, y + 8, Ore.WHITE, false);

        int leftW = w - 190, colY = y + 30, listH = h - 30 - 36;
        drawPicker(g, mx, my, x + 8, colY, leftW - 8, listH);
        drawChecks(g, mx, my, x + leftW + 8, colY, 174, server);

        // Footer
        int fy = y + h - 30;
        g.fill(x + 1, fy - 4, x + w - 1, y + h - 1, Ore.PICK);
        boolean open = server != null && server.isPublished();
        String verb = dev.chainlink.settings.ChainLinkSettings.messageInvites() ? "notify" : "allow";
        Component go = open ? Component.translatable("chainlink.open." + verb, picked.size())
                : Component.translatable("chainlink.open.open_and_" + verb, picked.size());
        int gw = font.width(go) + 24;
        button(g, mx, my, x + w - gw - 8, fy, gw, 22, go, Ore.Style.GREEN, server != null && (!open || !picked.isEmpty() || postToChannel), this::go);
        button(g, mx, my, x + w - gw - 8 - 70, fy, 62, 22, Component.translatable("gui.cancel"), Ore.Style.DARK, true, this::onClose);
        int statusX = x + 10;
        Component line = status;
        if (!open && lan != null) {
            Component label = Component.translatable("chainlink.lan.button");
            int lw = font.width(label) + 16;
            button(g, mx, my, x + 8, fy, lw, 22, label, Ore.Style.DARK, true,
                    () -> minecraft.setScreen(new OpenSettingsScreen(this, lan)));
            statusX += lw + 4;
            if (line.getString().isEmpty()) line = summary();
        }
        if (!line.getString().isEmpty()) g.drawString(font, Ore.fit(font, line.getString(), x + w - gw - 84 - statusX), statusX, fy + 7, Ore.MUTED, false);
    }

    /** "Survival · Commands off · any free port" beside the settings button, so the host sees what the world opens with. */
    private Component summary() {
        Component port = lan.port == null ? Component.translatable("chainlink.lan.port_auto")
                : Component.translatable("chainlink.lan.port_fixed", lan.port);
        Component commands = Component.translatable(lan.allowCommands ? "chainlink.lan.commands_on" : "chainlink.lan.commands_off");
        return Component.translatable("chainlink.lan.summary", lan.gameMode.getShortDisplayName(), commands, port);
    }

    private void drawPicker(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        g.drawString(font, Component.translatable("chainlink.open.who"), x, y, Ore.MUTED, false);
        String count = picked.size() + " selected";
        g.drawString(font, count, x + w - font.width(count), y, Ore.MUTED, false);
        int top = y + 12, bottom = y + h;
        if (!Social.get().ready()) {
            for (var seq : font.split(Component.translatable("chainlink.open.no_discord"), w)) {
                g.drawString(font, seq, x, top + 4, Ore.MUTED, false);
                top += 10;
            }
            return;
        }
        List<FriendView.Friend> list = candidates();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() * ROW - (bottom - top))));
        g.enableScissor(x, top, x + w, bottom);
        int cy = top - scroll;
        for (FriendView.Friend f : list) {
            if (cy + ROW > top && cy < bottom) {
                boolean on = picked.contains(f.discordId());
                boolean offline = f.section() == FriendView.Section.OFFLINE;
                Ore.box(g, x, cy, w, ROW - 2, offline ? 0xFF252627 : Ore.PICK);
                Ore.box(g, x + 4, cy + 5, 12, 12, on ? Ore.GREEN : Ore.DARK);
                if (on) g.drawString(font, "✔", x + 6, cy + 7, Ore.WHITE, false);
                Ore.avatar(g, font, x + 20, cy + 3, 16, f.displayName(), f.minecraftName(), offline);
                g.drawString(font, Ore.fit(font, f.displayName(), w - 140), x + 40, cy + 7, offline ? Ore.MUTED : Ore.WHITE, false);
                boolean rowVisible = cy >= top && cy + ROW - 2 <= bottom;
                if (f.minecraftName().isPresent()) {
                    if (FriendView.isNickname(f.displayName(), f.minecraftName())) {
                        String n = f.minecraftName().get();
                        g.drawString(font, n, x + w - 6 - font.width(n), cy + 7, Ore.MUTED, false);
                    }
                    if (rowVisible) hits.add(new Hit(x, cy, w, ROW - 2, () -> toggle(f.discordId())));
                } else if (rowVisible) {
                    button(g, mx, my, x + w - 66, cy + 2, 62, 18, Component.translatable("chainlink.friends.add_name"), Ore.Style.LIGHT, true,
                            () -> minecraft.setScreen(new NamePromptScreen(this, f.discordId(), f.displayName())));
                }
            }
            cy += ROW;
        }
        g.disableScissor();
    }

    private void drawChecks(GuiGraphics g, int mx, int my, int x, int y, int w, IntegratedServer server) {
        g.drawString(font, Component.translatable("chainlink.open.checks"), x, y, Ore.MUTED, false);
        int cy = y + 12;
        boolean open = server != null && server.isPublished();
        SafetyCheck.State state = server == null ? new SafetyCheck.State(false, false, true) : HostSafety.state(server);
        // Before opening, Chain Link itself turns the whitelist on and keeps commands off for guests.
        cy = check(g, mx, my, x, cy, w, !open || state.whitelistOn(),
                open ? (state.whitelistOn() ? "chainlink.check.whitelist_on" : "chainlink.check.whitelist_off")
                        : "chainlink.check.whitelist_will", open && !state.whitelistOn() ? HostSafety::turnWhitelistOn : null);
        cy = check(g, mx, my, x, cy, w, state.accountChecksOn(),
                state.accountChecksOn() ? "chainlink.check.accounts_on" : "chainlink.check.accounts_off", null);
        boolean cmdsOk = open ? !state.commandsForEveryone() : lan == null || !lan.allowCommands;
        Runnable cmdsFix = cmdsOk ? null : open ? HostSafety::restrictCommandsToHost : () -> lan.allowCommands = false;
        cy = check(g, mx, my, x, cy, w, cmdsOk, cmdsOk ? "chainlink.check.commands_host" : "chainlink.check.commands_all", cmdsFix);

        cy += 8;
        g.drawString(font, Component.translatable("chainlink.open.without"), x, cy, Ore.MUTED, false);
        cy += 12;
        String addr = ChainLinkClient.LINK.address().map(JoinAddress::serverAddress).orElse("—");
        Ore.box(g, x, cy, w - 58, 20, Ore.BLACK);
        g.drawString(font, Ore.fit(font, addr, w - 66), x + 4, cy + 6, 0xFFD4D6D9, false);
        boolean canCopy = ChainLinkClient.LINK.current().isOpen() && HostSafety.sharingAllowed();
        button(g, mx, my, x + w - 54, cy, 54, 20, Component.translatable("chainlink.button.copy_short"), Ore.Style.LIGHT, canCopy, () -> {
            ChainLinkClient.CopyResult r = ChainLinkClient.copyLink();
            status = Component.translatable("chainlink.copy." + r.name().toLowerCase(Locale.ROOT));
        });
        cy += 26;

        // Optional channel post.
        if (dev.chainlink.share.ChannelPost.supported()) {
            var hook = dev.chainlink.share.ChannelPost.webhook();
            if (hook.isPresent()) {
                Ore.box(g, x, cy + 2, 12, 12, postToChannel ? Ore.GREEN : Ore.BLACK);
                if (postToChannel) g.drawString(font, "✔", x + 3, cy + 4, Ore.WHITE, false);
                g.drawString(font, Ore.fit(font, Component.translatable("chainlink.channel.also_post").getString(), w - 18),
                        x + 16, cy + 4, Ore.WHITE, false);
                hits.add(new Hit(x, cy, w, 16, () -> postToChannel = !postToChannel));
            } else {
                button(g, mx, my, x, cy, w, 16, Component.translatable("chainlink.channel.set_up_long"), Ore.Style.DARK,
                        true, () -> minecraft.setScreen(new ChannelScreen(this)));
            }
        }
    }

    private int check(GuiGraphics g, int mx, int my, int x, int y, int w, boolean ok, String key, Runnable fix) {
        Ore.box(g, x, y, w, 20, ok ? Ore.OK_BG : Ore.WARN_BG);
        Ore.box(g, x + 4, y + 4, 12, 12, ok ? Ore.GREEN : Ore.AMBER);
        g.drawString(font, ok ? "✔" : "!", x + 7, y + 6, ok ? Ore.WHITE : Ore.BLACK, false);
        int textW = w - 24 - (fix != null ? 52 : 0);
        g.drawString(font, Ore.fit(font, Component.translatable(key).getString(), textW), x + 20, y + 6, Ore.WHITE, false);
        if (fix != null) button(g, mx, my, x + w - 50, y + 2, 46, 16, Component.translatable("chainlink.check.fix"), Ore.Style.LIGHT, true, fix);
        return y + 24;
    }

    private void toggle(long id) {
        if (!picked.remove(id)) picked.add(id);
    }

    private void go() {
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server == null) return;
        List<Long> toInvite = List.copyOf(picked);
        if (server.isPublished() && !ChainLinkClient.LINK.current().isOpen()
                && dev.chainlink.e4mc.E4mcBridge.tunnelState() == dev.chainlink.e4mc.E4mcBridge.Tunnel.STOPPED) {
            // Closed to friends earlier: the world stays open to LAN but e4mc's tunnel is off, so nothing would arrive.
            status = Component.translatable("chainlink.open.tunnel_stopped");
            return;
        }
        if (!server.isPublished()) {
            // The host's choices from the settings button (vanilla's Open to LAN options). Commands are off for
            // guests unless the host turned them on there. The whitelist is turned on before the listener starts.
            GameType mode = lan == null ? server.getDefaultGameType() : lan.gameMode;
            boolean commands = lan != null && lan.allowCommands;
            int port = lan == null || lan.port == null ? HttpUtil.getAvailablePort() : lan.port;
            if (!server.publishServer(mode, commands, port)) {
                status = Component.translatable("commands.publish.failed");
                return;
            }
            minecraft.gui.getChat().addMessage(Component.translatable("commands.publish.started", port));
        }
        PendingInvites.queue(toInvite);
        if (postToChannel) dev.chainlink.share.ChannelPost.postWhenOpen();
        minecraft.setScreen(null);
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, int h, Component label, Ore.Style style,
                        boolean enabled, Runnable action) {
        Ore.button(g, font, x, y, w, h, label, style, enabled && Ore.inside(mx, my, x, y, w, h), enabled);
        if (enabled) hits.add(new Hit(x, y, w, h, action));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            // Buttons are added after their row, so check from the end: a row's button wins over the row.
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (Ore.inside(mx, my, h.x(), h.y(), h.w(), h.h())) {
                    minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    h.action().run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        scroll = Math.max(0, scroll - (int) (dy * 12));
        return true;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    /** Invites waiting for e4mc's address. Sent one by one once the world is open and safe to share. */
    public static final class PendingInvites {
        private static final List<Long> QUEUE = new ArrayList<>();
        private static long queuedAt;

        static void queue(List<Long> ids) {
            QUEUE.clear();
            QUEUE.addAll(ids);
            queuedAt = System.currentTimeMillis();
        }

        /** From the client tick, once a second. */
        public static void tick() {
            if (QUEUE.isEmpty()) return;
            Minecraft mc = Minecraft.getInstance();
            if (System.currentTimeMillis() - queuedAt > 60_000) {
                QUEUE.clear();
                SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                        Component.literal("Chain Link"), Component.translatable("chainlink.open.timeout"));
                return;
            }
            if (!ChainLinkClient.LINK.current().isOpen() || !HostSafety.sharingAllowed() || !Social.get().ready()) return;
            List<Long> ids = List.copyOf(QUEUE);
            QUEUE.clear();
            int[] sent = {0};
            int[] allowed = {0};
            boolean[] statusOff = {false};
            int[] done = {0};
            for (long id : ids) {
                Social.get().invite(id, r -> {
                    if (r == Social.InviteResult.SENT) {
                        sent[0]++;
                        FriendsScreen.INVITED.add(id);
                    } else if (r == Social.InviteResult.ALLOWED || r == Social.InviteResult.STATUS_OFF) {
                        // Whitelisted, but no Discord message was sent (message invites or Discord status are off).
                        allowed[0]++;
                        statusOff[0] |= r == Social.InviteResult.STATUS_OFF;
                        FriendsScreen.INVITED.add(id);
                    }
                    if (++done[0] == ids.size()) {
                        Component text;
                        if (allowed[0] > 0) {
                            boolean copied = ChainLinkClient.copyLink() == ChainLinkClient.CopyResult.COPIED;
                            text = Component.translatable((statusOff[0] ? "chainlink.open.allowed_status_off" : "chainlink.open.allowed")
                                    + (copied ? "" : "_nocopy"), allowed[0]);
                        } else {
                            text = Component.translatable("chainlink.open.sent", sent[0], ids.size());
                        }
                        SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                                Component.literal("Chain Link"), text);
                    }
                });
            }
        }
    }
}
