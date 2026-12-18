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
 * for open invites and Invite buttons while you host. Drawn in the Ore UI style. All data is in memory.
 */
public final class FriendsScreen extends Screen {
    private static final int NAV = 22, ROW = 28, HEADER = 14, SIDE = 150, PAD = 8;
    /** Friends invited while this game runs, so rows can say "Invited". Memory only. */
    static final Set<Long> INVITED = new HashSet<>();

    private final Screen parent;
    private EditBox search;
    private int scroll;
    private Component status = Component.empty();
    private final List<Hit> hits = new ArrayList<>();

    private record Hit(int x, int y, int w, int h, Runnable action) {}

    public FriendsScreen(Screen parent) {
        super(Component.translatable("chainlink.friends.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        String typed = search == null ? "" : search.getValue();
        search = new EditBox(font, PAD + 4, NAV + PAD + 4, listWidth() - 8, 16, Component.translatable("chainlink.friends.search"));
        search.setHint(Component.translatable("chainlink.friends.search"));
        search.setValue(typed);
        search.setResponder(s -> scroll = 0);
        addRenderableWidget(search);
    }

    private int listWidth() {
        return width - SIDE - PAD * 3;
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
        g.fill(0, 0, width, NAV, Ore.NAV_BG);
        g.fill(0, NAV - 1, width, NAV, Ore.BLACK);
        // Icon and underlined title
        Ore.chainIcon(g, 8, 7);
        Component title = Component.literal("Chain Link").withStyle(net.minecraft.ChatFormatting.UNDERLINE);
        g.drawString(font, title, 30, 7, Ore.WHITE, false);
        int x = 30 + font.width(title) + 10;
        g.fill(x, 4, x + 1, NAV - 4, 0xFF5A5B5C); // divider between the title and the tabs
        x += 8;
        // Tabs, each in its own box
        x = tab(g, mx, my, x, Component.translatable("chainlink.tab.friends"), true, true, () -> {});
        boolean canHost = minecraft.getSingleplayerServer() != null;
        tab(g, mx, my, x + 4, Component.translatable("chainlink.tab.world"), false, canHost,
                () -> minecraft.setScreen(new OpenToFriendsScreen(this)));

        String me = DiscordSession.get().selfName();
        int closeX = width - 22;
        if (!me.isEmpty()) {
            String label = "Discord: " + me;
            g.drawString(font, label, closeX - 8 - font.width(label), 7, Ore.MUTED, false);
        }
        button(g, mx, my, closeX, 3, 18, 16, Component.literal("x"), Ore.Style.LIGHT, true, this::onClose);
    }

    /** Draws one tab as a separate box and returns its right edge. */
    private int tab(GuiGraphics g, int mx, int my, int x, Component label, boolean selected, boolean enabled, Runnable action) {
        int w = font.width(label) + 16, y = 3, h = NAV - 6;
        boolean hover = enabled && !selected && Ore.inside(mx, my, x, y, w, h);
        Ore.box(g, x, y, w, h, selected ? Ore.PANEL : hover ? 0xFF4A4B4D : 0xFF2E2F30);
        if (selected) g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, Ore.GREEN);
        g.drawString(font, label, x + 8, y + (h - 8) / 2, enabled ? (selected ? Ore.WHITE : Ore.MUTED) : 0xFF6D6E6F, false);
        if (enabled && !selected) hits.add(new Hit(x, y, w, h, action));
        return x + w;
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
        button(g, mx, my, x + 12, cy + 8, 140, 20, Component.translatable("chainlink.friends.signin"), Ore.Style.GREEN,
                !busy, () -> DiscordSession.get().start());
    }

    private void drawList(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        Social social = Social.get();
        boolean hosting = ChainLinkClient.LINK.current().isOpen() && HostSafety.sharingAllowed();
        List<FriendView.Group> groups = FriendView.group(social.friends(), search.getValue());

        int total = 0;
        for (FriendView.Group grp : groups) total += HEADER + grp.friends().size() * ROW;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, total - h)));

        g.enableScissor(x + 1, y, x + w - 1, y + h);
        int cy = y - scroll;
        if (groups.isEmpty()) {
            int ty = cy + 8;
            for (var seq : font.split(Component.translatable("chainlink.friends.empty"), w - 20)) {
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
        Ore.avatar(g, font, x + 8, y + 5, 18, f.displayName(), dim);
        int tx = x + 32;
        int buttonsW = 64;
        String name = Ore.fit(font, f.displayName(), w - 32 - buttonsW - 90 - 90);
        g.drawString(font, name, tx, y + 5, dim ? Ore.MUTED : Ore.WHITE, false);
        int tagX = tx + font.width(name) + 6;
        boolean needName = hosting && f.minecraftName().isEmpty();
        if (f.section() == FriendView.Section.PLAYING) {
            Ore.tag(g, font, tagX, y + 3, Component.translatable("chainlink.tag.playing"), Ore.GREEN, Ore.WHITE);
        } else if (f.section() == FriendView.Section.IN_MINECRAFT) {
            Ore.tag(g, font, tagX, y + 3, Component.translatable("chainlink.tag.in_minecraft"), Ore.BLUE, Ore.WHITE);
        } else if (needName) {
            Ore.tag(g, font, tagX, y + 3, Component.translatable("chainlink.tag.name_needed"), Ore.AMBER, Ore.BLACK);
        }
        g.drawString(font, Ore.fit(font, subtitle(f), w - 32 - buttonsW - 16 - 90), tx, y + 16, Ore.MUTED, false);

        int bx = x + w - buttonsW - 8, by = y + 5, bw = buttonsW, bh = 18;
        boolean visible = by >= clipTop && by + bh <= clipTop + clipH;
        if (!visible) return;
        // Chain Link friendship (kept by Discord): offer it to friends seen running Chain Link.
        int lx = bx - 4 - 86;
        switch (f.link()) {
            case REQUEST_RECEIVED -> button(g, mx, my, lx, by, 86, bh, Component.translatable("chainlink.link.accept"),
                    Ore.Style.GREEN, true, () -> link(f, true));
            case REQUEST_SENT -> button(g, mx, my, lx, by, 86, bh, Component.translatable("chainlink.link.sent"),
                    Ore.Style.DARK, false, () -> {});
            case NONE -> {
                if (f.hasChainLink()) button(g, mx, my, lx, by, 86, bh, Component.translatable("chainlink.link.add"),
                        Ore.Style.LIGHT, true, () -> link(f, false));
            }
            case FRIEND -> { }
        }
        if (f.hasInvite()) {
            button(g, mx, my, bx, by, bw, bh, Component.translatable("chainlink.friends.join"), Ore.Style.GREEN, true,
                    () -> Social.get().accept(f.discordId()));
        } else if (hosting && INVITED.contains(f.discordId())) {
            button(g, mx, my, bx, by, bw, bh, Component.translatable("chainlink.friends.invited"), Ore.Style.DARK, false, () -> {});
        } else if (hosting && f.minecraftName().isPresent()) {
            button(g, mx, my, bx, by, bw, bh, Component.translatable("chainlink.friends.invite"), Ore.Style.LIGHT, true,
                    () -> invite(f));
        } else if (needName) {
            button(g, mx, my, bx, by, bw, bh, Component.translatable("chainlink.friends.add_name"), Ore.Style.LIGHT, true,
                    () -> minecraft.setScreen(new NamePromptScreen(this, f.discordId(), f.displayName())));
        }
    }

    private void drawSide(GuiGraphics g, int mx, int my, int x, int y) {
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        int h = 92;
        Ore.panel(g, x, y, SIDE, h);
        int cy = y + 8;
        if (server == null) {
            g.drawString(font, Component.translatable("chainlink.world.none.title"), x + 8, cy, Ore.WHITE, false);
            cy += 14;
            for (var seq : font.split(Component.translatable("chainlink.world.none.body"), SIDE - 16)) {
                g.drawString(font, seq, x + 8, cy, Ore.MUTED, false);
                cy += 10;
            }
        } else {
            String world = server.getWorldData().getLevelName();
            g.drawString(font, Ore.fit(font, world, SIDE - 16), x + 8, cy, Ore.WHITE, false);
            cy += 14;
            boolean open = ChainLinkClient.LINK.current().isOpen();
            List<SafetyCheck.Warning> warnings = HostSafety.warnings();
            Component line = !server.isPublished() ? Component.translatable("chainlink.world.closed")
                    : !open ? Component.translatable("chainlink.world.waiting")
                    : warnings.isEmpty() ? Component.translatable("chainlink.world.open", server.getPlayerCount())
                    : Component.translatable("chainlink.short." + warnings.get(0).name().toLowerCase(Locale.ROOT));
            for (var seq : font.split(line, SIDE - 16)) {
                g.drawString(font, seq, x + 8, cy, warnings.isEmpty() ? Ore.MUTED : Ore.RED, false);
                cy += 10;
            }
            int by = y + h - 26;
            if (!server.isPublished()) {
                button(g, mx, my, x + 8, by, SIDE - 16, 20, Component.translatable("chainlink.world.open_button"), Ore.Style.GREEN,
                        true, () -> minecraft.setScreen(new OpenToFriendsScreen(this)));
            } else {
                int half = (SIDE - 20) / 2;
                button(g, mx, my, x + 8, by, half, 20, Component.translatable("chainlink.friends.invite"), Ore.Style.GREEN,
                        open, () -> minecraft.setScreen(new OpenToFriendsScreen(this)));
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
        Ore.panel(g, x, iy, SIDE, ih);
        // Header strip, styled like the top bar: grey background, underlined title
        g.fill(x + 1, iy + 1, x + SIDE - 1, iy + 17, Ore.NAV_BG);
        g.fill(x + 1, iy + 17, x + SIDE - 1, iy + 18, Ore.BLACK);
        g.drawString(font, Component.translatable("chainlink.friends.invites").withStyle(net.minecraft.ChatFormatting.UNDERLINE),
                x + 8, iy + 5, Ore.WHITE, false);
        int ry = iy + 24;
        if (invites.isEmpty()) {
            g.drawString(font, Component.translatable("chainlink.friends.no_invites"), x + 8, ry + 4, 0xFF8A8C90, false);
        }
        for (InviteBook.Invite<Memory> inv : invites) {
            String from = Social.get().displayName(inv.senderId()).orElse("Friend");
            Ore.avatar(g, font, x + 8, ry, 18, from, false);
            g.drawString(font, Ore.fit(font, from, SIDE - 32 - 50), x + 30, ry + 5, Ore.WHITE, false);
            button(g, mx, my, x + SIDE - 50, ry, 42, 18, Component.translatable("chainlink.friends.join"), Ore.Style.GREEN,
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
        return Component.translatable("chainlink.section." + s.name().toLowerCase(Locale.ROOT)).getString();
    }

    private static String subtitle(FriendView.Friend f) {
        String mc = f.minecraftName().map(n -> " · " + n).orElse("");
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
            case ONLINE -> "Closed Minecraft" + mc;
            case OFFLINE -> "Offline" + mc;
        };
    }

    // ---- actions ----

    private void invite(FriendView.Friend f) {
        status = Component.translatable("chainlink.friends.inviting", f.displayName());
        Social.get().invite(f.discordId(), result -> {
            if (result == Social.InviteResult.SENT) INVITED.add(f.discordId());
            status = Component.translatable("chainlink.invite.result." + result.name().toLowerCase(Locale.ROOT), f.displayName());
        });
    }

    private void link(FriendView.Friend f, boolean accept) {
        Social.get().linkFriend(f.discordId(), accept, ok -> status = Component.translatable(
                ok ? (accept ? "chainlink.link.accepted" : "chainlink.link.requested") : "chainlink.link.failed", f.displayName()));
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
