package dev.chainlink.ui;

import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.core.safety.WorldAllowList;
import dev.chainlink.core.social.FriendView;
import dev.chainlink.discord.Social;
import dev.chainlink.e4mc.E4mcBridge;
import dev.chainlink.host.AllowListScreen;
import dev.chainlink.host.HostSafety;
import dev.chainlink.host.WorldAllowLists;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.CommonComponents;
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
 * "Open to friends": pick who can join, check safety, then open the world (commands off for guests). The friends
 * picked get a pop-up in their game once e4mc has an address and the whitelist is on.
 */
public final class OpenToFriendsScreen extends Screen {
    private static final int ROW = 24;
    /** Space between a section's box and what's in it, and the width of the settings inside theirs. */
    private static final int BOX_PAD = 5, SIDE_W = 174;
    private final Screen parent;
    private final Set<Long> picked = new LinkedHashSet<>();
    /** "Also post the link to the Discord channel": off every time, the host ticks it when they want it. */
    private boolean postToChannel;
    private final List<Hit> hits = new ArrayList<>();
    private int scroll;
    private EditBox search;
    private static final int SEARCH_H = 16, HEADING = 14;
    private Component status = Component.empty();

    /** Vanilla's Open to LAN settings (game mode, commands, port). Made when the screen first opens. */
    private LanSettings lan;
    /** The right-hand panel (LAN settings, safety checks, join link) scrolls on its own. */
    private int sideScroll, sideX = Integer.MAX_VALUE;
    private boolean portFocused;
    /** The Game Mode dropdown: whether its list is open, and where its box was last drawn. */
    private boolean modeOpen;
    private int modeX, modeY;
    private static final int MODE_W = 90, MODE_ROW = 16;

    /** What the world is opened with. An empty port means any free port, like vanilla. */
    private static final class LanSettings {
        GameType gameMode;
        boolean allowCommands;
        String port = "";

        LanSettings(GameType gameMode) {
            this.gameMode = gameMode;
        }
    }

    private static final int MIN_PORT = 1024, MAX_PORT = 65535;
    private static final GameType[] MODES = {GameType.SURVIVAL, GameType.CREATIVE, GameType.ADVENTURE, GameType.SPECTATOR};

    private record Hit(int x, int y, int w, int h, Runnable action) {}

    public OpenToFriendsScreen(Screen parent) {
        super(Component.translatable("chainlink.open.title"));
        this.parent = parent;
    }

    /** Ticks the friends who were allowed on this world last time, once, when the screen first opens. */
    private boolean rememberedPicks;

    @Override
    protected void init() {
        initSearch();
        super.init();
        modeOpen = false; // also runs when the window is resized
        if (rememberedPicks) return;
        rememberedPicks = true;
        IntegratedServer server = minecraft.getSingleplayerServer();
        // Like vanilla's Open to LAN, guests start in the world's game mode.
        if (server != null) lan = new LanSettings(server.getDefaultGameType());
        // Only before opening: once friends can join, ticking someone means letting them in now.
        if (server == null || (server.isPublished() && !closedToFriends()) || !Social.get().ready()) return;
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

    private void initSearch() {
        String typed = search == null ? "" : search.getValue();
        search = new EditBox(font, 0, 0, 100, SEARCH_H, Component.translatable("chainlink.friends.search")); // placed when drawn
        search.setHint(Component.translatable("chainlink.friends.search"));
        search.setValue(typed);
        search.setResponder(s -> scroll = 0);
        addWidget(search); // drawn by drawPicker, on top of the panel
    }

    /**
     * Every Discord friend, whether or not they look online: someone set to Invisible looks offline and shows no
     * Chain Link, but can still join once they're allowed. Friends seen with Chain Link come first.
     */
    private List<FriendView.Friend> candidates() {
        List<FriendView.Friend> out = inOrder(Social.get().friends(), "");
        out.addAll(inOrder(Social.get().otherFriends(), ""));
        return out;
    }

    private static List<FriendView.Friend> inOrder(List<FriendView.Friend> friends, String search) {
        List<FriendView.Friend> out = new ArrayList<>();
        for (FriendView.Group g : FriendView.group(friends, search)) out.addAll(g.friends());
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
        int mouseX = mx, mouseY = my;
        if (modeOpen) mx = my = -1; // nothing under the open dropdown lights up
        ChainLinkNav.draw(g, font, width, mx, my, ChainLinkNav.Tab.WORLD, parent,
                (hx, hy, hw, hh, action) -> hits.add(new Hit(hx, hy, hw, hh, action)), this::onClose);
        int top = ChainLinkNav.HEIGHT + 8;
        int w = Math.min(width - 16, 460), h = Math.min(height - top - 8, 280);
        int x = (width - w) / 2, y = top + (height - top - 8 - h) / 2;
        Ore.panel(g, x, y, w, h);
        IntegratedServer server = minecraft.getSingleplayerServer();
        String world = server == null ? Component.translatable("chainlink.host.your_world").getString() : server.getWorldData().getLevelName();
        g.fill(x + 1, y + 1, x + w - 1, y + 22, Ore.BLACK);
        g.drawString(font, Ore.fit(font, Component.translatable("chainlink.open.heading", world).getString(), w - 16), x + 8, y + 8, Ore.WHITE, false);

        // Two separate boxes in different shades: who can join (darker) and the scrolling settings (lighter).
        int boxY = y + 26, boxH = h - 26 - 38;
        int sideBoxW = SIDE_W + BOX_PAD + 8; // the scrollbar sits in the wider right margin
        int sideBoxX = x + w - 6 - sideBoxW;
        int pickBoxX = x + 6, pickBoxW = sideBoxX - 5 - pickBoxX;
        Ore.box(g, pickBoxX, boxY, pickBoxW, boxH, Ore.SECTION_DARK);
        Ore.box(g, sideBoxX, boxY, sideBoxW, boxH, Ore.SECTION_LIGHT);
        int colY = boxY + BOX_PAD, listH = boxH - 2 * BOX_PAD;
        drawPicker(g, mx, my, pickBoxX + BOX_PAD, colY, pickBoxW - 2 * BOX_PAD, listH);
        drawSide(g, mx, my, sideBoxX + BOX_PAD, colY, SIDE_W, listH, server);

        // Footer
        int fy = y + h - 30;
        g.fill(x + 1, fy - 4, x + w - 1, y + h - 1, Ore.PICK);
        boolean open = server != null && server.isPublished() && !closedToFriends();
        String verb = dev.chainlink.settings.ChainLinkSettings.discordStatus() ? "notify" : "allow";
        Component go = open ? Component.translatable("chainlink.open." + verb, picked.size())
                : Component.translatable("chainlink.open.open_and_" + verb, picked.size());
        int gw = font.width(go) + 24;
        button(g, mx, my, x + w - gw - 8, fy, gw, 22, go, Ore.Style.GREEN, server != null && (!open || !picked.isEmpty() || postToChannel), this::go);
        // No Cancel: the x in the top bar and Esc both close this screen.
        if (!status.getString().isEmpty()) g.drawString(font, Ore.fit(font, status.getString(), w - gw - 28), x + 10, fy + 7, Ore.MUTED, false);
        if (modeOpen) drawModeList(g, mouseX, mouseY); // last, so it's on top of everything
    }

    /** The open Game Mode list, under its box (moved up if the window is too short). Only its rows can be clicked. */
    private void drawModeList(GuiGraphics g, int mx, int my) {
        hits.clear();
        int h = MODES.length * MODE_ROW + 2;
        int y = Math.min(modeY + 19, height - h);
        Ore.box(g, modeX, y, MODE_W, h, Ore.PICK);
        g.renderOutline(modeX, y, MODE_W, h, Ore.LIGHT_LOW);
        int cy = y + 1;
        for (GameType mode : MODES) {
            boolean over = Ore.inside(mx, my, modeX, cy, MODE_W, MODE_ROW);
            if (mode == lan.gameMode) g.fill(modeX + 1, cy, modeX + MODE_W - 1, cy + MODE_ROW, Ore.GREEN);
            else if (over) g.fill(modeX + 1, cy, modeX + MODE_W - 1, cy + MODE_ROW, Ore.DARK);
            g.drawString(font, mode.getShortDisplayName(), modeX + 6, cy + 4, Ore.WHITE, false);
            hits.add(new Hit(modeX, cy, MODE_W, MODE_ROW, () -> lan.gameMode = mode));
            cy += MODE_ROW;
        }
    }

    private void drawPicker(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        Component who = Component.translatable("chainlink.open.who");
        g.drawString(font, who, x, y, Ore.MUTED, false);
        String count = picked.size() + " selected";
        if (font.width(who) + 6 + font.width(count) > w) count = String.valueOf(picked.size()); // small windows
        g.drawString(font, count, x + w - font.width(count), y, Ore.MUTED, false);
        // For anyone who isn't a Discord friend, or when Discord isn't connected.
        button(g, mx, my, x, y + h - 18, w, 18, Component.translatable("chainlink.open.by_name"), Ore.Style.DARK,
                minecraft.getSingleplayerServer() != null, () -> minecraft.setScreen(new AllowListScreen(this)));
        int top = y + 12, bottom = y + h - 22;
        search.visible = Social.get().ready();
        if (!Social.get().ready()) {
            for (var seq : font.split(Component.translatable("chainlink.open.no_discord"), w)) {
                g.drawString(font, seq, x, top + 4, Ore.MUTED, false);
                top += 10;
            }
            return;
        }
        if (portFocused && search.isFocused()) setFocused(null); // one text cursor at a time
        search.setX(x);
        search.setY(top);
        search.setWidth(w);
        search.render(g, mx, my, 0);
        top += SEARCH_H + 4;
        List<FriendView.Friend> list = inOrder(Social.get().friends(), search.getValue());
        int withChainLink = list.size();
        list.addAll(inOrder(Social.get().otherFriends(), search.getValue()));
        boolean heading = list.size() > withChainLink;
        int contentH = list.size() * ROW + (heading ? HEADING : 0);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, contentH - (bottom - top))));
        if (list.isEmpty()) {
            g.drawString(font, Ore.fit(font, Component.translatable("chainlink.open.no_match").getString(), w), x, top + 4, Ore.MUTED, false);
        }
        g.enableScissor(x, top, x + w, bottom);
        int cy = top - scroll;
        for (int i = 0; i < list.size(); i++) {
            FriendView.Friend f = list.get(i);
            if (heading && i == withChainLink) {
                g.drawString(font, Ore.fit(font, Component.translatable("chainlink.open.other_friends").getString(), w), x, cy + 3, Ore.MUTED, false);
                cy += HEADING;
            }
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

    /**
     * The right-hand panel: LAN settings (before the world is open), safety checks, the join link and the channel
     * post. It scrolls when it doesn't fit.
     */
    private void drawSide(GuiGraphics g, int mx, int my, int x, int y, int w, int h, IntegratedServer server) {
        sideX = x - BOX_PAD;
        int first = hits.size();
        int maxScroll = Math.max(0, sideContentH - h);
        sideScroll = Math.max(0, Math.min(sideScroll, maxScroll));
        g.enableScissor(x, y, x + w, y + h);
        int end = drawSideContent(g, mx, my, x, y - sideScroll, w, server);
        g.disableScissor();
        sideContentH = end - (y - sideScroll);
        // Only the visible part of the panel can be clicked.
        for (int i = hits.size() - 1; i >= first; i--) {
            Hit hit = hits.get(i);
            int top = Math.max(hit.y(), y), bottom = Math.min(hit.y() + hit.h(), y + h);
            if (bottom <= top) hits.remove(i);
            else hits.set(i, new Hit(hit.x(), top, hit.w(), bottom - top, hit.action()));
        }
        if (sideContentH > h) { // scrollbar in the panel's right margin
            int barH = Math.max(12, h * h / sideContentH);
            int barY = y + (h - barH) * sideScroll / Math.max(1, sideContentH - h);
            g.fill(x + w + 2, y, x + w + 4, y + h, Ore.ROW_LINE);
            g.fill(x + w + 2, barY, x + w + 4, barY + barH, Ore.LIGHT_LOW);
        }
    }

    private int sideContentH;

    private int drawSideContent(GuiGraphics g, int mx, int my, int x, int y, int w, IntegratedServer server) {
        int cy = y;
        boolean open = server != null && server.isPublished();
        if (!open && lan != null) {
            g.drawString(font, Component.translatable("lanServer.otherPlayers"), x, cy, Ore.MUTED, false);
            cy += 12;
            // Game mode and port: label on the left, the control on the right.
            g.drawString(font, Component.translatable("selectWorld.gameMode"), x, cy + 6, Ore.WHITE, false);
            modeX = x + w - MODE_W;
            modeY = cy;
            Ore.box(g, modeX, cy, MODE_W, 20, Ore.BLACK);
            boolean overMode = Ore.inside(mx, my, modeX, cy, MODE_W, 20);
            if (modeOpen || overMode) g.renderOutline(modeX, cy, MODE_W, 20, Ore.LIGHT_LOW);
            g.drawString(font, Ore.fit(font, lan.gameMode.getShortDisplayName().getString(), MODE_W - 24), modeX + 6, cy + 6, Ore.WHITE, false);
            for (int i = 0; i < 4; i++) { // a small down arrow
                g.fill(modeX + MODE_W - 14 + i, cy + 8 + i, modeX + MODE_W - 7 - i, cy + 9 + i, Ore.MUTED);
            }
            hits.add(new Hit(modeX, cy, MODE_W, 20, () -> modeOpen = true));
            cy += 24;
            Ore.checkbox(g, font, x, cy + 4, lan.allowCommands);
            g.drawString(font, Ore.fit(font, Component.translatable("selectWorld.allowCommands").getString(), w - 18),
                    x + 16, cy + 6, Ore.WHITE, false);
            hits.add(new Hit(x, cy, w, 20, () -> lan.allowCommands = !lan.allowCommands));
            cy += 24;
            g.drawString(font, Component.translatable("lanServer.port"), x, cy + 6, Ore.WHITE, false);
            int bx = x + w - 90;
            Component error = portError();
            Ore.box(g, bx, cy, 90, 20, Ore.BLACK);
            if (portFocused) g.renderOutline(bx, cy, 90, 20, error == null ? Ore.WHITE : Ore.RED);
            boolean caret = portFocused && (System.currentTimeMillis() / 500) % 2 == 0;
            if (lan.port.isEmpty() && !portFocused) {
                g.drawString(font, Component.translatable("chainlink.lan.port_hint"), bx + 4, cy + 6, Ore.MUTED, false);
            } else {
                g.drawString(font, lan.port + (caret ? "_" : ""), bx + 4, cy + 6, error == null ? 0xFFD4D6D9 : Ore.RED, false);
            }
            hits.add(new Hit(bx, cy, 90, 20, () -> portFocused = true));
            cy += 24;
            if (error != null) {
                for (var seq : font.split(error, w)) {
                    g.drawString(font, seq, x, cy, Ore.RED, false);
                    cy += 10;
                }
                cy += 2;
            }
            cy += 8;
        }

        g.drawString(font, Component.translatable("chainlink.open.checks"), x, cy, Ore.MUTED, false);
        cy += 12;
        SafetyCheck.State state = server == null ? new SafetyCheck.State(false, false, true) : HostSafety.state(server);
        // Before opening, Chain Link itself turns the whitelist on, and guests get commands only if allowed above.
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
                Ore.checkbox(g, font, x, cy + 2, postToChannel);
                g.drawString(font, Ore.fit(font, Component.translatable("chainlink.channel.also_post").getString(), w - 18),
                        x + 16, cy + 4, Ore.WHITE, false);
                hits.add(new Hit(x, cy, w, 16, () -> postToChannel = !postToChannel));
            } else {
                button(g, mx, my, x, cy, w, 16, Component.translatable("chainlink.channel.set_up_long"), Ore.Style.DARK,
                        true, () -> minecraft.setScreen(new ChannelScreen(this)));
            }
            cy += 20;
        }
        return cy;
    }

    /** Null when the typed port is fine (or empty: any free port). Same range and check as vanilla. */
    private Component portError() {
        if (lan == null || lan.port.isEmpty()) return null;
        int port;
        try {
            port = Integer.parseInt(lan.port);
        } catch (NumberFormatException e) {
            return Component.translatable("chainlink.lan.port_invalid", MIN_PORT, MAX_PORT);
        }
        if (port < MIN_PORT || port > MAX_PORT) return Component.translatable("chainlink.lan.port_invalid", MIN_PORT, MAX_PORT);
        return null;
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

    /** The world was open and has been closed to friends: opening it again only restarts e4mc's tunnel. */
    static boolean closedToFriends() {
        return !ChainLinkClient.LINK.current().isOpen() && E4mcBridge.canRestart();
    }

    private void toggle(long id) {
        if (!picked.remove(id)) picked.add(id);
    }

    private void go() {
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server == null) return;
        List<Long> toInvite = List.copyOf(picked);
        if (closedToFriends()) {
            // Closed to friends earlier: the world is still open to LAN, so only e4mc's tunnel has to start again. The
            // whitelist goes on first; the server handles these in order.
            HostSafety.turnWhitelistOn();
            if (!E4mcBridge.restartTunnel()) {
                status = Component.translatable("chainlink.open.cant_reopen");
                return;
            }
        }
        if (!server.isPublished()) {
            // The host's choices from the settings button (vanilla's Open to LAN options). Commands are off for
            // guests unless the host turned them on there. The whitelist is turned on before the listener starts.
            GameType mode = lan == null ? server.getDefaultGameType() : lan.gameMode;
            boolean commands = lan != null && lan.allowCommands;
            int port;
            if (lan == null || lan.port.isEmpty()) {
                port = HttpUtil.getAvailablePort();
            } else {
                Component error = portError();
                if (error == null && !HttpUtil.isPortAvailable(Integer.parseInt(lan.port))) {
                    error = Component.translatable("chainlink.lan.port_unavailable");
                }
                if (error != null) {
                    status = error;
                    return;
                }
                port = Integer.parseInt(lan.port);
            }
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
        portFocused = false; // the port box's own hit focuses it again
        boolean closing = modeOpen;
        modeOpen = false; // any click closes the dropdown: on a row it also picks that mode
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
        return closing || super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        modeOpen = false;
        if (x >= sideX) sideScroll = Math.max(0, sideScroll - (int) (dy * 12));
        else scroll = Math.max(0, scroll - (int) (dy * 12));
        return true;
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        if (portFocused && lan != null) {
            if (c >= '0' && c <= '9' && lan.port.length() < 5) lan.port += c;
            return true;
        }
        return super.charTyped(c, modifiers);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (modeOpen && key == 256) { // Esc closes the dropdown first
            modeOpen = false;
            return true;
        }
        if (portFocused && lan != null) {
            if (key == 259 && !lan.port.isEmpty()) lan.port = lan.port.substring(0, lan.port.length() - 1); // Backspace
            if (key == 256 || key == 257 || key == 335 || key == 258) portFocused = false; // Esc, Enter, Tab: done typing
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    /** Friends waiting for e4mc's address. Whitelisted one by one once the world is open and safe to share. */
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
            int[] notified = {0};
            int[] needLink = {0};
            boolean[] statusOff = {false};
            int[] done = {0};
            for (long id : ids) {
                Social.get().invite(id, r -> {
                    if (r == Social.InviteResult.NOTIFIED) notified[0]++;
                    if (r.needsLink()) needLink[0]++;
                    statusOff[0] |= r == Social.InviteResult.STATUS_OFF;
                    if (++done[0] < ids.size()) return;
                    Component text;
                    if (needLink[0] > 0) {
                        boolean copied = ChainLinkClient.copyLink() == ChainLinkClient.CopyResult.COPIED;
                        text = Component.translatable((statusOff[0] ? "chainlink.open.allowed_status_off" : "chainlink.open.some_need_link")
                                + (copied ? "" : "_nocopy"), needLink[0]);
                    } else {
                        text = Component.translatable("chainlink.open.notified", notified[0], ids.size());
                    }
                    SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                            Component.literal("Chain Link"), text);
                });
            }
        }
    }
}
