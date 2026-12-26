package dev.chainlink.ui;

import dev.chainlink.core.settings.Settings;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.NewerWorld;
import dev.chainlink.shared.WorldCopies;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;

/** Every shared world copied to this computer, with its backups: restore one as a new world, or delete them. */
public final class CopiesScreen extends Screen {
    private static final int ROW = 24, PAD = 8;
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault());
    private final Screen parent;
    private final List<Hit> hits = new ArrayList<>();
    private List<WorldCopies.World> worlds;
    private Component status = Component.empty();
    private boolean busy;
    private final Scroller list = new Scroller();

    /** A world's heading when {@code copy} is null, else one of its copies. */
    private record Row(WorldCopies.World world, WorldStore.Copy copy, boolean newest) {}

    /** A date and time in the system's style. Minecraft's font lacks the narrow space that some have before AM. */
    static String when(java.time.Instant at) {
        return WHEN.format(at).replace('\u202f', ' ');
    }

    public CopiesScreen(Screen parent) {
        super(Component.translatable("chainlink.copies.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        if (worlds == null) reload();
    }

    private void reload() {
        WorldCopies.list().thenAccept(found -> worlds = found);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        hits.clear();
        Ore.background(g, width, height);
        int w = Math.min(380, width - 20), x = (width - w) / 2, y = 10, h = height - 20;
        Ore.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - PAD * 2, cy = y + PAD;
        Ore.chainIcon(g, ix, cy);
        g.drawString(font, title.copy().withStyle(ChatFormatting.UNDERLINE), ix + 24, cy + 5, Ore.WHITE, false);
        cy += 24;

        int keep = ChainLinkSettings.get().worldBackups();
        g.drawString(font, Ore.fit(font, Component.translatable("chainlink.copies.keep").getString(), iw - 70), ix, cy + 5,
                Ore.WHITE, false);
        button(g, mx, my, ix + iw - 62, cy, 18, Component.literal("-"), Ore.Style.LIGHT, keep > Settings.MIN_BACKUPS,
                () -> keep(keep - 1));
        g.drawCenteredString(font, Integer.toString(keep), ix + iw - 31, cy + 5, Ore.WHITE);
        button(g, mx, my, ix + iw - 18, cy, 18, Component.literal("+"), Ore.Style.LIGHT, keep < Settings.MAX_BACKUPS,
                () -> keep(keep + 1));
        cy += 24;

        int footer = 30, listH = y + h - footer - cy;
        Ore.box(g, ix, cy, iw, listH, Ore.ROW_LINE);
        List<Row> rows = rows();
        if (rows.isEmpty()) {
            var lines = font.split(Component.translatable(worlds == null ? "chainlink.copies.loading" : "chainlink.copies.none"),
                    iw - 12);
            for (int i = 0; i < lines.size(); i++) g.drawString(font, lines.get(i), ix + 6, cy + 8 + i * 10, Ore.MUTED, false);
        }
        int top = cy + 2, view = listH - 4, content = rows.size() * ROW;
        int rw = content > view ? iw - Scroller.ROOM : iw;
        int ry = top - list.begin(g, hits, ix, top, rw, view, content);
        int over = list.mouseY(mx, my);
        for (int i = 0; i < rows.size(); i++, ry += ROW) {
            if (ry + ROW > top && ry < top + view) row(g, mx, over, rows.get(i), ix, ry, rw);
        }
        list.end(g, hits, ix + iw - 4, mx, my);

        int fy = y + h - footer + 6;
        g.drawString(font, Ore.fit(font, status.getString(), iw - 90), ix, fy + 5, Ore.AMBER, false);
        button(g, mx, my, ix + iw - 80, fy, 80, Component.translatable("gui.done"), Ore.Style.LIGHT, true, this::onClose);
    }

    private List<Row> rows() {
        List<Row> out = new ArrayList<>();
        if (worlds == null) return out;
        for (WorldCopies.World world : worlds) {
            out.add(new Row(world, null, false));
            boolean newest = true;
            for (WorldStore.Copy c : world.copies()) {
                out.add(new Row(world, c, newest && !c.separate()));
                if (!c.separate()) newest = false;
            }
        }
        return out;
    }

    private void row(GuiGraphics g, int mx, int my, Row r, int x, int y, int w) {
        boolean heading = r.copy() == null;
        Component label = Component.translatable(heading ? "chainlink.copies.delete" : "chainlink.copies.restore");
        int bw = Math.max(64, font.width(label) + 12), bx = x + w - bw - 4;
        if (heading) {
            g.fill(x + 1, y, x + w - 1, y + ROW - 1, Ore.PANEL);
            Component open = Component.translatable("chainlink.offered.host");
            int ow = font.width(open) + 12, ox = bx - ow - 4;
            g.drawString(font, Ore.fit(font, r.world().name(), ox - x - 12), x + 6, y + 8, Ore.WHITE, false);
            // Minecraft skips the Singleplayer list when there are no worlds in it, so shared ones open from here too.
            button(g, mx, my, ox, y + 2, ow, open, Ore.Style.GREEN, !busy && minecraft.level == null,
                    () -> SharedGateScreen.open(r.world().id(), this));
            button(g, mx, my, bx, y + 2, bw, label, Ore.Style.DARK, !busy, () -> confirmDelete(r.world()));
            return;
        }
        WorldStore.Copy c = r.copy();
        String kind = Component.translatable(c.separate() ? "chainlink.copies.separate" : r.newest()
                ? "chainlink.copies.newest" : "chainlink.copies.backup").getString();
        g.drawString(font, Ore.fit(font, when(c.madeAt()), bx - x - 18), x + 12, y + 3, Ore.WHITE, false);
        g.drawString(font, Ore.fit(font, kind + ", " + WorldCopies.size(c.bytes()), bx - x - 18), x + 12, y + 13, Ore.MUTED, false);
        button(g, mx, my, bx, y + 2, bw, label, Ore.Style.LIGHT, !busy, () -> restore(r.world(), c));
    }

    private void keep(int count) {
        ChainLinkSettings.set(ChainLinkSettings.get().withWorldBackups(count));
    }

    private void restore(WorldCopies.World world, WorldStore.Copy copy) {
        busy = true;
        status = Component.translatable("chainlink.copies.restoring");
        WorldCopies.restore(world, copy).thenAccept(name -> {
            busy = false;
            status = name.map(n -> Component.translatable("chainlink.copies.restored", n))
                    .orElseGet(() -> NewerWorld.whyNotRestored());
        });
    }

    private void confirmDelete(WorldCopies.World world) {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            minecraft.setScreen(this);
            if (!yes) return;
            busy = true;
            WorldCopies.delete(world.id()).thenAccept(ok -> {
                busy = false;
                status = Component.translatable(ok ? "chainlink.copies.deleted" : "chainlink.copies.delete_failed", world.name());
                reload();
            });
        }, Component.translatable("chainlink.copies.delete.title", world.name()),
                Component.translatable("chainlink.copies.delete.body")));
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, Ore.Style style, boolean enabled,
                        Runnable action) {
        Ore.button(g, font, x, y, w, 18, label, style, enabled && Ore.inside(mx, my, x, y, w, 18), enabled);
        if (enabled) hits.add(new Hit(x, y, w, 18, action));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (list.click(mx, my)) return true;
            for (Hit hit : List.copyOf(hits)) {
                if (!Ore.inside(mx, my, hit.x(), hit.y(), hit.w(), hit.h())) continue;
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                hit.action().run();
                return true;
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
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
