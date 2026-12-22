package dev.chainlink.ui;

import com.sun.jna.Memory;
import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.core.social.FriendView;
import dev.chainlink.core.social.InviteBook;
import dev.chainlink.core.social.Presence;
import dev.chainlink.discord.DiscordSession;
import dev.chainlink.discord.Social;
import dev.chainlink.host.HostSafety;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The friends list: Discord friends grouped into Playing, In Minecraft, Online and Offline, with Join buttons
 * for open invites and Invite buttons while you host. A toggle at the top switches between friends who have
 * Chain Link and the rest of your Discord friends. Drawn in the Ore UI style. All data is in memory.
 */
public final class FriendsScreen extends Screen {
    private static final int NAV = 22, ROW = 28, HEADER = 14, PAD = 8;
    /** Friends invited while this game runs, so rows can say "Invited". Memory only. */
    static final Set<Long> INVITED = new HashSet<>();

    /** The world closed to friends: everyone can be invited again once it reopens. */
    public static void forgetInvited() {
        INVITED.clear();
    }
    /** Whether the list shows friends without Chain Link. Kept while the game runs so reopening keeps the choice. */
    private static boolean showOthers;

    private final Screen parent;
    private EditBox search;
    private int scroll;
    private Component status = Component.empty();
    private final List<Hit> hits = new ArrayList<>();
    /** Names on the whitelist this frame, compared case-insensitively. */
    private final Set<String> allowedNow = new HashSet<>();

    private record Hit(int x, int y, int w, int h, Runnable action) {}

    public FriendsScreen(Screen parent) {
        super(Component.translatable("chainlink.friends.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        String typed = search == null ? "" : search.getValue();
        search = new EditBox(font, PAD + 4, NAV + PAD + 4, listWidth() - 8 - toggleWidth() - 4, 16,
                Component.translatable("chainlink.friends.search"));
        search.setHint(Component.translatable("chainlink.friends.search"));
        search.setValue(typed);
        search.setResponder(s -> scroll = 0);
        addRenderableWidget(search);
    }

    /** Side cards grow with the window (between 150 and 220 wide) so the list gets most of the extra room. */
    private int side() {
        return Math.max(150, Math.min(220, width / 4));
    }

    private int listWidth() {
        return width - side() - PAD * 3;
    }

    private int segmentWidth(boolean others) {
        return font.width(Component.translatable(others ? "chainlink.friends.filter.others" : "chainlink.friends.filter.chainlink")) + 14;
    }

    private int toggleWidth() {
        return segmentWidth(false) + segmentWidth(true);
    }

    // ---- rendering ----

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        hits.clear();
        Ore.background(g, width, height);
        drawNav(g, mouseX, mouseY);

        int lx = PAD, ly = NAV + PAD, lw = listWidth(), lh = height - ly - PAD;
        Ore.panel(g, lx, ly, lw, lh);
        drawSide(g, mouseX, mouseY, lx + lw + PAD, ly);

        DiscordSession session = DiscordSession.get();
        if (session.phase() != DiscordSession.Phase.READY) {
            drawSignIn(g, mouseX, mouseY, lx, ly + 28, lw, session);
        } else {
            drawToggle(g, mouseX, mouseY, lx + lw - 4 - toggleWidth(), ly + 4);
            drawList(g, mouseX, mouseY, lx, ly + 26, lw, lh - 26);
        }
        super.render(g, mouseX, mouseY, partialTick); // the search box
        if (!status.getString().isEmpty()) {
            var lines = font.split(status, width - 40);
            int w = 0;
            for (var l : lines) w = Math.max(w, font.width(l));
            w += 12;
            int h = lines.size() * 10 + 6;
            int top = height - 6 - h;
            Ore.box(g, (width - w) / 2, top, w, h, Ore.BLACK);
            int sy = top + 4;
            for (var l : lines) {
                g.drawString(font, l, (width - w) / 2 + 6, sy, Ore.WHITE, false);
                sy += 10;
            }
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // drawn in render()
    }

    private void drawNav(GuiGraphics g, int mx, int my) {
        ChainLinkNav.draw(g, font, width, mx, my, ChainLinkNav.Tab.FRIENDS, parent,
                (x, y, w, h, action) -> hits.add(new Hit(x, y, w, h, action)), this::onClose);
    }

    private void drawSignIn(GuiGraphics g, int mx, int my, int x, int y, int w, DiscordSession s) {
        List<Component> lines = new ArrayList<>();
        switch (s.phase()) {
            case NOT_STARTED -> lines.add(Component.translatable("chainlink.friends.signin.why"));
            case FAILED -> lines.add(Component.literal(s.detail()));
            default -> lines.add(Component.literal(s.detail()));
        }
        int cy = y + 20;
        for (Component line : lines) {
            for (var seq : font.split(line, w - 24)) {
                g.drawString(font, seq, x + 12, cy, Ore.MUTED, false);
                cy += 10;
            }
        }
        boolean busy = s.phase() != DiscordSession.Phase.NOT_STARTED && s.phase() != DiscordSession.Phase.FAILED;
        button(g, mx, my, x + 12, cy + 8, 140, 20, Component.translatable(s.phase() == DiscordSession.Phase.FAILED
                        ? "chainlink.host.retry" : "chainlink.friends.signin"), Ore.Style.GREEN,
                !busy, () -> DiscordSession.get().start());
    }

    /** Two buttons side by side; the selected one is green. Clicking switches the list. */
    private void drawToggle(GuiGraphics g, int mx, int my, int x, int y) {
        int w1 = segmentWidth(false), w2 = segmentWidth(true);
        segment(g, mx, my, x, y, w1, Component.translatable("chainlink.friends.filter.chainlink"), !showOthers, false);
        segment(g, mx, my, x + w1, y, w2, Component.translatable("chainlink.friends.filter.others"), showOthers, true);
    }

    private void segment(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, boolean selected, boolean others) {
        boolean hovered = !selected && Ore.inside(mx, my, x, y, w, 16);
        Ore.button(g, font, x, y, w, 16, label, selected ? Ore.Style.GREEN : Ore.Style.LIGHT, hovered, true);
        if (!selected) hits.add(new Hit(x, y, w, 16, () -> {
            showOthers = others;
            scroll = 0;
        }));
    }

    private void drawList(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        Social social = Social.get();
        boolean hosting = ChainLinkClient.LINK.current().isOpen() && HostSafety.sharingAllowed();
        allowedNow.clear();
        if (hosting) for (HostSafety.Allowed a : HostSafety.allowed()) allowedNow.add(SafetyCheck.nameKey(a.name()));
        List<FriendView.Group> groups = FriendView.group(showOthers ? social.otherFriends() : social.friends(), search.getValue());

        int total = 0;
        for (FriendView.Group grp : groups) total += HEADER + grp.friends().size() * ROW;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, total - h)));

        g.enableScissor(x + 1, y, x + w - 1, y + h);
        int cy = y - scroll;
        if (groups.isEmpty()) {
            int ty = cy + 8;
            String empty = showOthers ? "chainlink.friends.empty_others" : "chainlink.friends.empty";
            for (var seq : font.split(Component.translatable(empty), w - 20)) {
                g.drawString(font, seq, x + 10, ty, Ore.MUTED, false);
                ty += 10;
            }
        }
        for (FriendView.Group grp : groups) {
            if (cy + HEADER > y && cy < y + h) {
                g.drawString(font, sectionLabel(grp.section()) + " · " + grp.friends().size(), x + 10, cy + 4, Ore.MUTED, false);
            }
            cy += HEADER;
            for (FriendView.Friend f : grp.friends()) {
                if (cy + ROW > y && cy < y + h) drawRow(g, mx, my, x, cy, w, f, hosting, y, h);
                cy += ROW;
            }
        }
        g.disableScissor();
    }

    private void drawRow(GuiGraphics g, int mx, int my, int x, int y, int w, FriendView.Friend f, boolean hosting,
                         int clipTop, int clipH) {
        g.fill(x + 1, y, x + w - 1, y + 1, Ore.ROW_LINE);
        boolean dim = f.section() == FriendView.Section.OFFLINE;
        Ore.avatar(g, font, x + 8, y + 5, 18, f.displayName(), f.minecraftName(), dim);
        int tx = x + 32;
        int buttonsW = 64;
        int bx = x + w - buttonsW - 8, by = y + 5, bw = buttonsW, bh = 18;
        int lx = bx - 4 - 86;
        boolean needName = hosting && f.minecraftName().isEmpty();
        boolean messages = dev.chainlink.settings.ChainLinkSettings.messageInvites();

        // Text gets all the room left of the buttons this row actually shows, so wider windows show more of it.
        boolean hasMain = f.hasInvite() || (hosting && INVITED.contains(f.discordId()))
                || (hosting && f.minecraftName().isPresent()) || needName;
        boolean request = f.link() == FriendView.Link.REQUEST_RECEIVED;
        // A name the host typed can be corrected; one from the friend's own Chain Link is right already.
        boolean canRename = hosting && !request && Social.get().typedName(f.discordId()).isPresent();
        boolean hasLink = request || canRename;
        int textRight = (hasLink ? lx : hasMain ? bx : x + w - 4) - 6;

        Component tag = null;
        int tagBg = 0, tagFg = Ore.WHITE;
        if (f.section() == FriendView.Section.PLAYING) {
            tag = Component.translatable("chainlink.tag.playing");
            tagBg = Ore.GREEN;
        } else if (f.section() == FriendView.Section.IN_MINECRAFT) {
            tag = Component.translatable("chainlink.tag.in_minecraft");
            tagBg = Ore.BLUE;
        }
        int tagW = tag == null ? 0 : font.width(tag) + 8 + 6;
        String name = Ore.fit(font, f.displayName(), Math.max(20, textRight - tx - tagW));
        g.drawString(font, name, tx, y + 5, dim ? Ore.MUTED : Ore.WHITE, false);
        if (tag != null) Ore.tag(g, font, tx + font.width(name) + 6, y + 3, tag, tagBg, tagFg);
        g.drawString(font, Ore.fit(font, subtitle(f), Math.max(20, textRight - tx)), tx, y + 16, Ore.MUTED, false);

        boolean visible = by >= clipTop && by + bh <= clipTop + clipH;
        if (!visible) return;
        // Chain Link friendship (kept by Discord). Everyone on this list is already a Discord friend, and Discord
        // answers "already friends" to a Chain Link request between Discord friends, so there's no "Add friend"
        // here: only a request someone already sent us can be accepted.
        switch (f.link()) {
            case REQUEST_RECEIVED -> button(g, mx, my, lx, by, 86, bh, Component.translatable("chainlink.link.accept"),
                    Ore.Style.GREEN, true, () -> link(f, true));
            // A request we sent before "Add friend" was removed can't be answered either, so it isn't shown.
            case REQUEST_SENT, NONE, FRIEND -> { }
        }
        if (canRename) button(g, mx, my, lx, by, 86, bh, Component.translatable("chainlink.friends.change_name"),
                Ore.Style.LIGHT, true, () -> minecraft.setScreen(new NamePromptScreen(this, f.discordId(), f.displayName())));
        if (f.hasInvite()) {
            button(g, mx, my, bx, by, bw, bh, Component.translatable("chainlink.friends.join"), Ore.Style.GREEN, true,
                    () -> Social.get().accept(f.discordId()));
        } else if (hosting && stillInvited(f)) {
            button(g, mx, my, bx, by, bw, bh, Component.translatable(messages ? "chainlink.friends.invited" : "chainlink.friends.allowed"),
                    Ore.Style.DARK, false, () -> {});
        } else if (hosting && f.minecraftName().isPresent()) {
            button(g, mx, my, bx, by, bw, bh, Component.translatable(messages ? "chainlink.friends.invite" : "chainlink.friends.allow"),
                    Ore.Style.LIGHT, true, () -> invite(f));
        } else if (needName) {
            // Looks like any other Invite; the Minecraft name is only asked for once the host clicks it.
            button(g, mx, my, bx, by, bw, bh, Component.translatable(messages ? "chainlink.friends.invite" : "chainlink.friends.allow"), Ore.Style.LIGHT, true,
                    () -> minecraft.setScreen(new NamePromptScreen(this, f.discordId(), f.displayName(), () -> invite(f))));
        }
    }

    /**
     * "Invited" only while the friend is still allowed on the world. Once the host removes them (or /whitelist
     * removes them), the row offers Invite again, and inviting puts them back on the whitelist.
     */
    private boolean stillInvited(FriendView.Friend f) {
        if (!INVITED.contains(f.discordId())) return false;
        if (f.minecraftName().isPresent() && allowedNow.contains(SafetyCheck.nameKey(f.minecraftName().get()))) return true;
        INVITED.remove(f.discordId());
        return false;
    }

    private void drawSide(GuiGraphics g, int mx, int my, int x, int y) {
        int side = side();
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        int h = 92;
        Ore.panel(g, x, y, side, h);
        int cy = y + 8;
        if (server == null) {
            g.drawString(font, Component.translatable("chainlink.world.none.title").withStyle(net.minecraft.ChatFormatting.UNDERLINE),
                    x + 8, cy, Ore.WHITE, false);
            cy += 14;
            for (var seq : font.split(Component.translatable("chainlink.world.none.body"), side - 16)) {
                g.drawString(font, seq, x + 8, cy, Ore.MUTED, false);
                cy += 10;
            }
        } else {
            String world = server.getWorldData().getLevelName();
            g.drawString(font, Component.literal(Ore.fit(font, world, side - 16)).withStyle(net.minecraft.ChatFormatting.UNDERLINE),
                    x + 8, cy, Ore.WHITE, false);
            cy += 14;
            boolean open = ChainLinkClient.LINK.current().isOpen();
            List<SafetyCheck.Warning> warnings = HostSafety.warnings();
            boolean closed = !server.isPublished() || OpenToFriendsScreen.closedToFriends();
            Component line = closed ? Component.translatable("chainlink.world.closed")
                    : !open ? Component.translatable("chainlink.world.waiting")
                    : warnings.isEmpty() ? Component.translatable("chainlink.world.open", server.getPlayerCount())
                    : Component.translatable("chainlink.short." + warnings.get(0).name().toLowerCase(Locale.ROOT));
            for (var seq : font.split(line, side - 16)) {
                g.drawString(font, seq, x + 8, cy, warnings.isEmpty() ? Ore.MUTED : Ore.RED, false);
                cy += 10;
            }
            int by = y + h - 26;
            if (closed) {
                button(g, mx, my, x + 8, by, side - 16, 20, Component.translatable("chainlink.world.open_button"), Ore.Style.GREEN,
                        true, () -> minecraft.setScreen(new OpenToFriendsScreen(parent)));
            } else {
                int half = (side - 20) / 2;
                button(g, mx, my, x + 8, by, half, 20, Component.translatable("chainlink.friends.invite"), Ore.Style.GREEN,
                        open, () -> minecraft.setScreen(new OpenToFriendsScreen(parent)));
                button(g, mx, my, x + 12 + half, by, half, 20, Component.translatable("chainlink.button.copy_short"), Ore.Style.LIGHT,
                        open && warnings.stream().noneMatch(SafetyCheck.Warning::blocksSharing), () -> {
                            ChainLinkClient.CopyResult r = ChainLinkClient.copyLink();
                            status = Component.translatable("chainlink.copy." + r.name().toLowerCase(Locale.ROOT));
                        });
            }
        }

        // Invites card
        int iy = y + h + PAD;
        List<InviteBook.Invite<Memory>> invites = Social.get().invites();
        int ih = 28 + Math.max(1, invites.size()) * 24;
        Ore.panel(g, x, iy, side, ih);
        // Header strip, styled like the top bar: grey background, underlined title
        g.fill(x + 1, iy + 1, x + side - 1, iy + 17, Ore.NAV_BG);
        g.fill(x + 1, iy + 17, x + side - 1, iy + 18, Ore.BLACK);
        g.drawString(font, Component.translatable("chainlink.friends.invites").withStyle(net.minecraft.ChatFormatting.UNDERLINE),
                x + 8, iy + 5, Ore.WHITE, false);
        int ry = iy + 24;
        if (invites.isEmpty()) {
            g.drawString(font, Component.translatable("chainlink.friends.no_invites"), x + 8, ry + 4, 0xFF8A8C90, false);
        }
        for (InviteBook.Invite<Memory> inv : invites) {
            String from = Social.get().displayName(inv.senderId()).orElseGet(() -> Component.translatable("chainlink.friend.unknown").getString());
            Ore.avatar(g, font, x + 8, ry, 18, from, Social.get().minecraftName(inv.senderId()), false);
            g.drawString(font, Ore.fit(font, from, side - 32 - 50), x + 30, ry + 5, Ore.WHITE, false);
            button(g, mx, my, x + side - 50, ry, 42, 18, Component.translatable("chainlink.friends.join"), Ore.Style.GREEN,
                    true, () -> Social.get().accept(inv.senderId()));
            ry += 24;
        }
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, int h, Component label, Ore.Style style,
                        boolean enabled, Runnable action) {
        boolean hovered = enabled && Ore.inside(mx, my, x, y, w, h);
        Ore.button(g, font, x, y, w, h, label, style, hovered, enabled);
        if (enabled) hits.add(new Hit(x, y, w, h, action));
    }

    // ---- text ----

    private static String sectionLabel(FriendView.Section s) {
        if (showOthers && s == FriendView.Section.ONLINE) return Component.translatable("chainlink.section.online_discord").getString();
        return Component.translatable("chainlink.section." + s.name().toLowerCase(Locale.ROOT)).getString();
    }

    private static String subtitle(FriendView.Friend f) {
        // The Minecraft name only adds something when the Discord name above it is a nickname.
        String mc = FriendView.isNickname(f.displayName(), f.minecraftName()) ? " · " + f.minecraftName().get() : "";
        return switch (f.section()) {
            case PLAYING -> {
                String text = f.where().map(w -> w.text).orElse("Playing");
                if (f.where().orElse(null) == Presence.Where.HOSTING) {
                    int n = Social.get().players(f.discordId());
                    if (n > 0) text += " · " + n + (n == 1 ? " player" : " players");
                    if (f.hasInvite()) text += " · you're invited";
                }
                yield text + mc;
            }
            case IN_MINECRAFT -> Presence.Where.MENUS.text + mc;
            case ONLINE -> (showOthers ? "Online" : "Closed Minecraft") + mc;
            case OFFLINE -> "Offline" + mc;
        };
    }

    // ---- actions ----

    private void invite(FriendView.Friend f) {
        status = Component.translatable("chainlink.friends.inviting", f.displayName());
        Social.get().invite(f.discordId(), result -> {
            boolean whitelistedOnly = result == Social.InviteResult.ALLOWED || result == Social.InviteResult.STATUS_OFF;
            if (result == Social.InviteResult.SENT || whitelistedOnly) INVITED.add(f.discordId());
            // No Discord message went out: hand the host the link to send themselves.
            boolean copied = whitelistedOnly && ChainLinkClient.copyLink() == ChainLinkClient.CopyResult.COPIED;
            // Friends who are offline, or appear offline, still get the invite in Discord; say so.
            String key = result == Social.InviteResult.SENT && f.section() == FriendView.Section.OFFLINE
                    ? "chainlink.invite.result.sent_offline"
                    : "chainlink.invite.result." + result.name().toLowerCase(Locale.ROOT) + (whitelistedOnly && !copied ? "_nocopy" : "");
            status = Component.translatable(key, f.displayName());
        });
    }

    private void link(FriendView.Friend f, boolean accept) {
        Social.get().linkFriend(f.discordId(), accept, result -> status = Component.translatable(switch (result) {
            case DONE -> accept ? "chainlink.link.accepted" : "chainlink.link.requested";
            case ALREADY_FRIENDS -> "chainlink.link.already";
            case FAILED -> "chainlink.link.failed";
        }, f.displayName()));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            for (Hit h : List.copyOf(hits)) {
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
        scroll = Math.max(0, scroll - (int) (dy * 14));
        return true;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
