package dev.chainlink.ui;

import com.mojang.blaze3d.platform.InputConstants;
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
import dev.chainlink.host.WorldRules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.HttpUtil;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;

/**
 * "Open to friends": pick who can join, set the world rules, then open the world (commands off for guests). The friends
 * picked get a pop-up in their game once e4mc has an address and the whitelist is on.
 */
public final class OpenToFriendsScreen extends Screen {
    private static final int ROW = 24;
    /** Space between a section's box and what's in it, and the width of the settings inside theirs. */
    private static final int BOX_PAD = 5, SIDE_W = 174;
    /** From one setting's box to the next, and from its edge to what's inside. */
    private static final int NEXT = 28, INSET = 5;
    private final Screen parent;
    private final Set<Long> picked = new LinkedHashSet<>();
    /** "Also post the link to the Discord channel": off every time, the host ticks it when they want it. */
    private boolean postToChannel;
    private final List<Hit> hits = new ArrayList<>();
    private final Scroller friends = new Scroller(), side = new Scroller();
    /** Where the settings panel begins, to tell which of the two the mouse wheel is over. */
    private int sideX;
    private EditBox search;
    private static final int SEARCH_H = 16, HEADING = 14;
    private Component status = Component.empty();

    /** Vanilla's Open to LAN settings (game mode, commands, port). Made when the screen first opens. */
    private LanSettings lan;
    /** The right-hand panel (LAN settings, world rules, join link) scrolls on its own. */
    private boolean portFocused;
    /** The dropdown whose list is open (Game Mode or Difficulty), or null. */
    private Menu menu;
    private static final int MENU_W = 90, MENU_ROW = 16;

    /** An open dropdown list: where its box is, what's in it and which one is picked now. */
    private record Menu(int x, int y, List<Component> names, int selected, IntConsumer pick) {}

    /**
     * The world rules as shown, and as they were when the screen opened. Until the world is open to friends, changes
     * wait for the Open button, so leaving the screen changes nothing. After that they apply right away.
     */
    private WorldRules rules, rulesBefore;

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
    private static final List<GameType> MODES = List.of(GameType.SURVIVAL, GameType.CREATIVE, GameType.ADVENTURE, GameType.SPECTATOR);
    private static final List<Difficulty> DIFFICULTIES = List.of(Difficulty.PEACEFUL, Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD);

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
        menu = null; // also runs when the window is resized
        if (rememberedPicks) return;
        rememberedPicks = true;
        IntegratedServer server = minecraft.getSingleplayerServer();
        // Like vanilla's Open to LAN, guests start in the world's game mode.
        if (server != null) {
            lan = new LanSettings(server.getDefaultGameType());
            rules = rulesBefore = WorldRules.of(server);
        }
        // Only before opening: once friends can join, ticking someone means letting them in now.
        if (server == null || openToFriends(server) || !Social.get().ready()) return;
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
        search.setResponder(s -> friends.top());
        addWidget(search); // drawn by drawPicker, on top of the panel
    }

    /**
     * Every Discord friend, whether or not they look online: someone set to Invisible looks offline and shows no
     * Chain Link, but can still join once they're allowed.
     */
    private List<FriendView.Friend> candidates() {
        List<FriendView.Friend> out = new ArrayList<>(Social.get().friends());
        out.addAll(Social.get().otherFriends());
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
        if (menu != null) mx = my = -1; // nothing under the open dropdown lights up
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

        // Two separate boxes: who can join, and the settings.
        int boxY = y + 26, boxH = h - 26 - 38;
        int sideBoxW = SIDE_W + BOX_PAD + 8; // the scrollbar sits in the wider right margin
        int sideBoxX = x + w - 6 - sideBoxW;
        int pickBoxX = x + 6, pickBoxW = sideBoxX - 5 - pickBoxX;
        Ore.box(g, pickBoxX, boxY, pickBoxW, boxH, Ore.SECTION_DARK);
        Ore.box(g, sideBoxX, boxY, sideBoxW, boxH, Ore.SECTION_DARK);
        int colY = boxY + BOX_PAD, listH = boxH - 2 * BOX_PAD;
        drawPicker(g, mx, my, pickBoxX + BOX_PAD, colY, pickBoxW - 2 * BOX_PAD, listH);
        drawSide(g, mx, my, sideBoxX + BOX_PAD, colY, SIDE_W, listH, server);

        // Footer
        int fy = y + h - 30;
        g.fill(x + 1, fy - 4, x + w - 1, y + h - 1, Ore.PICK);
        boolean open = server != null && openToFriends(server);
        String verb = dev.chainlink.settings.ChainLinkSettings.discordStatus() ? "notify" : "allow";
        Component go = open ? Component.translatable("chainlink.open." + verb, picked.size())
                : Component.translatable("chainlink.open.open_and_" + verb, picked.size());
        int gw = font.width(go) + 24;
        button(g, mx, my, x + w - gw - 8, fy, gw, 22, go, Ore.Style.GREEN, server != null && (!open || !picked.isEmpty() || postToChannel), this::go);
        // No Cancel: the x in the top bar and Esc both close this screen.
        if (!status.getString().isEmpty()) g.drawString(font, Ore.fit(font, status.getString(), w - gw - 28), x + 10, fy + 7, Ore.MUTED, false);
        if (menu != null) drawMenu(g, mouseX, mouseY); // last, so it's on top of everything
    }

    /** The open dropdown's list, under its box (moved up if the window is too short). Only its rows can be clicked. */
    private void drawMenu(GuiGraphics g, int mx, int my) {
        hits.clear();
        Menu m = menu;
        int h = m.names().size() * MENU_ROW + 2;
        int y = Math.min(m.y() + 19, height - h);
        Ore.box(g, m.x(), y, MENU_W, h, Ore.PICK);
        g.renderOutline(m.x(), y, MENU_W, h, Ore.LIGHT_LOW);
        int cy = y + 1;
        for (int i = 0; i < m.names().size(); i++) {
            int index = i;
            boolean over = Ore.inside(mx, my, m.x(), cy, MENU_W, MENU_ROW);
            if (i == m.selected()) g.fill(m.x() + 1, cy, m.x() + MENU_W - 1, cy + MENU_ROW, Ore.GREEN);
            else if (over) g.fill(m.x() + 1, cy, m.x() + MENU_W - 1, cy + MENU_ROW, Ore.DARK);
            g.drawString(font, m.names().get(i), m.x() + 6, cy + 4, Ore.WHITE, false);
            hits.add(new Hit(m.x(), cy, MENU_W, MENU_ROW, () -> m.pick().accept(index)));
            cy += MENU_ROW;
        }
    }

    /** A setting picked from a list: label on the left, its box on the right. */
    private void dropdown(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, List<Component> names,
                          int selected, boolean enabled, IntConsumer pick) {
        g.drawString(font, Ore.fit(font, label.getString(), w - MENU_W - 4), x, y + 6, Ore.WHITE, false);
        int bx = x + w - MENU_W;
        Ore.box(g, bx, y, MENU_W, 20, Ore.BLACK);
        boolean isOpen = menu != null && menu.x() == bx && menu.y() == y;
        if (enabled && (isOpen || Ore.inside(mx, my, bx, y, MENU_W, 20))) g.renderOutline(bx, y, MENU_W, 20, Ore.LIGHT_LOW);
        g.drawString(font, Ore.fit(font, names.get(selected).getString(), MENU_W - 24), bx + 6, y + 6, enabled ? Ore.WHITE : Ore.MUTED, false);
        if (!enabled) return;
        for (int i = 0; i < 4; i++) { // a small down arrow
            g.fill(bx + MENU_W - 14 + i, y + 8 + i, bx + MENU_W - 7 - i, y + 9 + i, Ore.MUTED);
        }
        hits.add(new Hit(bx, y, MENU_W, 20, () -> menu = new Menu(bx, y, names, selected, pick)));
    }

    /** An on/off setting; the whole row can be clicked. */
    private void checkRow(GuiGraphics g, int x, int y, int w, Component label, boolean on, Runnable toggle) {
        Ore.checkbox(g, font, x, y + 4, on);
        g.drawString(font, Ore.fit(font, label.getString(), w - 18), x + 16, y + 6, Ore.WHITE, false);
        hits.add(new Hit(x, y, w, 20, toggle));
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
        search.setVisible(Social.get().ready());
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
        List<FriendView.Friend> list = new ArrayList<>();
        Map<Integer, Component> headings = new LinkedHashMap<>(); // by the row they go above
        for (FriendView.PickGroup group : FriendView.pickGroups(Social.get().friends(), Social.get().otherFriends(), search.getValue())) {
            headings.put(list.size(), Component.translatable("chainlink.open.group." + (group.chainLink() ? "chainlink_" : "discord_")
                    + (group.online() ? "online" : "offline")));
            list.addAll(group.friends());
        }
        int contentH = list.size() * ROW + headings.size() * HEADING;
        if (list.isEmpty()) {
            g.drawString(font, Ore.fit(font, Component.translatable("chainlink.open.no_match").getString(), w), x, top + 4, Ore.MUTED, false);
        }
        int cy = top - friends.begin(g, hits, x, top, w, bottom - top, contentH);
        int over = friends.mouseY(mx, my);
        for (int i = 0; i < list.size(); i++) {
            FriendView.Friend f = list.get(i);
            if (headings.containsKey(i)) {
                g.drawString(font, Ore.fit(font, headings.get(i).getString(), w), x, cy + 3, Ore.MUTED, false);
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
                if (f.minecraftName().isPresent()) {
                    if (FriendView.isNickname(f.displayName(), f.minecraftName())) {
                        String n = f.minecraftName().get();
                        g.drawString(font, n, x + w - 6 - font.width(n), cy + 7, Ore.MUTED, false);
                    }
                    hits.add(new Hit(x, cy, w, ROW - 2, () -> toggle(f.discordId())));
                } else {
                    button(g, mx, over, x + w - 66, cy + 2, 62, 18, Component.translatable("chainlink.friends.add_name"), Ore.Style.LIGHT, true,
                            () -> minecraft.setScreen(new NamePromptScreen(this, f.discordId(), f.displayName())));
                }
            }
            cy += ROW;
        }
        friends.end(g, hits, x + w + 2, mx, my);
    }

    /**
     * The right-hand panel: anything unsafe, LAN settings (before the world is open), world rules, the join link and the channel
     * post. It scrolls when it doesn't fit.
     */
    private void drawSide(GuiGraphics g, int mx, int my, int x, int y, int w, int h, IntegratedServer server) {
        sideX = x - BOX_PAD;
        int top = y - side.begin(g, hits, x, y, w, h, sideContentH);
        sideContentH = drawSideContent(g, mx, side.mouseY(mx, my), x, top, w, server) - top;
        side.end(g, hits, x + w + 2, mx, my);
    }

    private int sideContentH;

    private int drawSideContent(GuiGraphics g, int mx, int my, int x, int y, int w, IntegratedServer server) {
        int cy = y;
        boolean open = server != null && server.isPublished();
        // Nothing is shown while all is well. Before opening, Chain Link itself turns the whitelist on.
        if (server != null) {
            SafetyCheck.State state = HostSafety.state(server);
            int first = cy;
            if (open && !state.whitelistOn()) {
                cy = warning(g, mx, my, x, cy, w, "chainlink.check.whitelist_off", HostSafety::turnWhitelistOn);
            }
            if (!state.accountChecksOn()) cy = warning(g, mx, my, x, cy, w, "chainlink.check.accounts_off", null);
            if (open && state.commandsForEveryone()) {
                cy = warning(g, mx, my, x, cy, w, "chainlink.check.commands_all", HostSafety::restrictCommandsToHost);
            }
            if (cy > first) cy += 4;
        }
        if (!open && lan != null) {
            g.drawString(font, Component.translatable("lanServer.otherPlayers"), x, cy, Ore.MUTED, false);
            cy += 12;
            setting(g, x, cy, w);
            dropdown(g, mx, my, x + INSET, cy + 3, w - 2 * INSET, Component.translatable("selectWorld.gameMode"),
                    MODES.stream().map(GameType::getShortDisplayName).toList(), Math.max(0, MODES.indexOf(lan.gameMode)), true,
                    i -> lan.gameMode = MODES.get(i));
            cy += NEXT;
            setting(g, x, cy, w);
            checkRow(g, x + INSET, cy + 3, w - 2 * INSET, Component.translatable("selectWorld.allowCommands"), lan.allowCommands,
                    () -> lan.allowCommands = !lan.allowCommands);
            cy += NEXT;
            // Right under its checkbox, which also turns it off again.
            if (lan.allowCommands) cy = warning(g, mx, my, x, cy, w, "chainlink.check.commands_all", null);
            setting(g, x, cy, w);
            cy += 3;
            g.drawString(font, Component.translatable("lanServer.port"), x + INSET, cy + 6, Ore.WHITE, false);
            int bx = x + w - INSET - 90;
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
            cy += NEXT - 3;
            if (error != null) {
                for (var seq : font.split(error, w)) {
                    g.drawString(font, seq, x, cy, Ore.RED, false);
                    cy += 10;
                }
                cy += 2;
            }
            cy += 6;
        }

        if (server != null && rules != null) {
            g.drawString(font, Component.translatable("chainlink.rules.title"), x, cy, Ore.MUTED, false);
            cy += 12;
            setting(g, x, cy, w);
            dropdown(g, mx, my, x + INSET, cy + 3, w - 2 * INSET, Component.translatable("options.difficulty"),
                    DIFFICULTIES.stream().map(Difficulty::getDisplayName).toList(), DIFFICULTIES.indexOf(rules.difficulty()),
                    WorldRules.canChangeDifficulty(server), i -> setRules(server, rules.withDifficulty(DIFFICULTIES.get(i))));
            cy += NEXT;
            setting(g, x, cy, w);
            checkRow(g, x + INSET, cy + 3, w - 2 * INSET, Component.translatable("chainlink.rules.pvp"), rules.pvp(),
                    () -> setRules(server, rules.withPvp(!rules.pvp())));
            cy += NEXT;
            setting(g, x, cy, w);
            checkRow(g, x + INSET, cy + 3, w - 2 * INSET, Component.translatable("gamerule.keepInventory"), rules.keepInventory(),
                    () -> setRules(server, rules.withKeepInventory(!rules.keepInventory())));
            cy += NEXT;
            setting(g, x, cy, w);
            checkRow(g, x + INSET, cy + 3, w - 2 * INSET, Component.translatable("chainlink.rules.one_sleeper"), rules.oneSleeper(),
                    () -> setRules(server, rules.withOneSleeper(!rules.oneSleeper())));
            cy += NEXT + 6;
        }

        g.drawString(font, Component.translatable("chainlink.open.without"), x, cy, Ore.MUTED, false);
        cy += 12;
        String addr = ChainLinkClient.LINK.address().map(JoinAddress::serverAddress).orElse("—");
        setting(g, x, cy, w);
        cy += 3;
        Ore.box(g, x + INSET, cy, w - 58 - 2 * INSET, 20, Ore.BLACK);
        g.drawString(font, Ore.fit(font, addr, w - 66 - 2 * INSET), x + INSET + 4, cy + 6, 0xFFD4D6D9, false);
        boolean canCopy = ChainLinkClient.LINK.current().isOpen() && HostSafety.sharingAllowed();
        button(g, mx, my, x + w - INSET - 54, cy, 54, 20, Component.translatable("chainlink.button.copy_short"), Ore.Style.LIGHT, canCopy, () -> {
            ChainLinkClient.CopyResult r = ChainLinkClient.copyLink();
            status = Component.translatable("chainlink.copy." + r.name().toLowerCase(Locale.ROOT));
        });
        cy += NEXT - 3;

        // Optional channel post.
        if (dev.chainlink.share.ChannelPost.supported()) {
            var hook = dev.chainlink.share.ChannelPost.webhook();
            setting(g, x, cy, w);
            cy += 5;
            if (hook.isPresent()) {
                Ore.checkbox(g, font, x + INSET, cy + 2, postToChannel);
                g.drawString(font, Ore.fit(font, Component.translatable("chainlink.channel.also_post").getString(), w - 18 - 2 * INSET),
                        x + INSET + 16, cy + 4, Ore.WHITE, false);
                hits.add(new Hit(x + INSET, cy, w - 2 * INSET, 16, () -> postToChannel = !postToChannel));
            } else {
                button(g, mx, my, x + INSET, cy, w - 2 * INSET, 16, Component.translatable("chainlink.channel.set_up_long"), Ore.Style.DARK,
                        true, () -> minecraft.setScreen(new ChannelScreen(this)));
            }
            cy += NEXT - 5;
        }
        return cy;
    }

    /** The box behind one setting, like a friend's row on the left. */
    private static void setting(GuiGraphics g, int x, int y, int w) {
        Ore.box(g, x, y, w, NEXT - 2, Ore.PICK);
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

    /** Something unsafe, in as many lines as it needs, with a Fix button when Chain Link can fix it. */
    private int warning(GuiGraphics g, int mx, int my, int x, int y, int w, String key, Runnable fix) {
        var lines = font.split(Component.translatable(key), w - 26 - (fix != null ? 50 : 0));
        int h = Math.max(20, lines.size() * 10 + 10);
        Ore.box(g, x, y, w, h, Ore.WARN_BG);
        Ore.box(g, x + 4, y + 4, 12, 12, Ore.AMBER);
        g.drawString(font, "!", x + 9, y + 6, Ore.BLACK, false);
        for (int i = 0; i < lines.size(); i++) g.drawString(font, lines.get(i), x + 20, y + 6 + i * 10, Ore.WHITE, false);
        if (fix != null) button(g, mx, my, x + w - 50, y + 2, 46, 16, Component.translatable("chainlink.check.fix"), Ore.Style.LIGHT, true, fix);
        return y + h + 4;
    }

    private void setRules(IntegratedServer server, WorldRules next) {
        if (openToFriends(server)) next.apply(server, rules);
        rules = next;
    }

    private static boolean openToFriends(IntegratedServer server) {
        return server.isPublished() && !closedToFriends();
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
        boolean wasOpen = openToFriends(server);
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
            if (!HostSafety.publish(server, mode, commands, port)) {
                status = Component.translatable("commands.publish.failed");
                return;
            }
        }
        if (!wasOpen && rules != null) rules.apply(server, rulesBefore); // once open, they were applied when clicked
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
        boolean closing = menu != null;
        menu = null; // any click closes the dropdown: on a row it also picks that one
        if (button == 0) {
            if (!closing && (friends.click(mx, my) || side.click(mx, my))) return true;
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
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        return friends.drag(my) || side.drag(my) || super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        friends.release();
        side.release();
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        menu = null;
        (x >= sideX ? side : friends).wheel(dy);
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
        if (menu != null && key == InputConstants.KEY_ESCAPE) { // Esc closes the dropdown first
            menu = null;
            return true;
        }
        if (portFocused && lan != null) {
            if (key == InputConstants.KEY_BACKSPACE && !lan.port.isEmpty()) lan.port = lan.port.substring(0, lan.port.length() - 1); // Backspace
            if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER
                    || key == InputConstants.KEY_TAB) portFocused = false; // Esc, Enter, Tab: done typing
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
