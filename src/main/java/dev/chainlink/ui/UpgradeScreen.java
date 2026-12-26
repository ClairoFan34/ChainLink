package dev.chainlink.ui;

import dev.chainlink.upgrade.OldWorld;
import dev.chainlink.upgrade.WorldUpgrade;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Worlds from an older Minecraft on this computer, to upgrade. Others can be dropped onto the window. */
public final class UpgradeScreen extends Screen {
    private static final int ROW = 24, PAD = 8;
    private final Screen parent;
    private final List<Hit> hits = new ArrayList<>();
    private final Set<Path> dropped = new LinkedHashSet<>();
    private List<OldWorld> worlds;
    private Component status = Component.empty();
    private final Scroller list = new Scroller();

    private UpgradeScreen(Screen parent) {
        super(Component.translatable("chainlink.upgrade.list.title"));
        this.parent = parent;
    }

    /** The Forge 1.20.1 version has no older one to upgrade from. */
    public static boolean available() {
        return true;
    }

    public static void open(Screen parent) {
        Minecraft.getInstance().setScreen(new UpgradeScreen(parent));
    }

    @Override
    protected void init() {
        if (worlds == null) look(false);
    }

    private void look(boolean forDropped) {
        int before = worlds == null ? 0 : worlds.size();
        WorldUpgrade.find(dropped).thenAccept(found -> {
            worlds = found;
            status = Component.translatable(forDropped && found.size() == before ? "chainlink.upgrade.list.not_one" : "chainlink.upgrade.list.drop");
        });
    }

    @Override
    public void onFilesDrop(List<Path> files) {
        dropped.addAll(files);
        look(true);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        hits.clear();
        Ore.background(g, width, height);
        int w = Math.min(400, width - 20), x = (width - w) / 2, y = 10, h = height - 20;
        Ore.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - PAD * 2, cy = y + PAD;
        Ore.chainIcon(g, ix, cy);
        g.drawString(font, title.copy().withStyle(ChatFormatting.UNDERLINE), ix + 24, cy + 5, Ore.WHITE, false);
        cy += 24;
        int footer = 34, listH = y + h - footer - cy;
        Ore.box(g, ix, cy, iw, listH, Ore.ROW_LINE);
        int count = worlds == null ? 0 : worlds.size();
        if (count == 0) {
            var lines = font.split(Component.translatable(worlds == null ? "chainlink.copies.loading" : "chainlink.upgrade.list.none"), iw - 12);
            for (int i = 0; i < lines.size(); i++) g.drawString(font, lines.get(i), ix + 6, cy + 8 + i * 10, Ore.MUTED, false);
        }
        int top = cy + 2, view = listH - 4, content = count * ROW;
        int rw = content > view ? iw - Scroller.ROOM : iw;
        int ry = top - list.begin(g, hits, ix, top, rw, view, content);
        int over = list.mouseY(mx, my);
        for (int i = 0; i < count; i++, ry += ROW) {
            if (ry + ROW > top && ry < top + view) row(g, mx, over, worlds.get(i), ix, ry, rw);
        }
        list.end(g, hits, ix + iw - 4, mx, my);

        int fy = y + h - footer + 8;
        var lines = font.split(status, iw - 90);
        for (int i = 0; i < Math.min(2, lines.size()); i++) g.drawString(font, lines.get(i), ix, fy + i * 10, Ore.MUTED, false);
        button(g, mx, my, ix + iw - 80, fy, 80, Component.translatable("gui.done"), Ore.Style.LIGHT, this::onClose);
    }

    private void row(GuiGraphics g, int mx, int my, OldWorld world, int x, int y, int w) {
        Component label = Component.translatable("chainlink.upgrade.list.button");
        int bw = Math.max(64, font.width(label) + 12), bx = x + w - bw - 4, textW = bx - x - 12;
        g.drawString(font, Ore.fit(font, world.name(), textW), x + 6, y + 3, Ore.WHITE, false);
        String about = world.version() + ", " + CopiesScreen.when(Instant.ofEpochMilli(world.lastPlayed())) + ", " + place(world.folder());
        g.drawString(font, Ore.fit(font, about, textW), x + 6, y + 13, Ore.MUTED, false);
        button(g, mx, my, bx, y + 2, bw, label, Ore.Style.GREEN,
                () -> minecraft.setScreen(new UpgradeWorldScreen(world, () -> Minecraft.getInstance().setScreen(this), null)));
    }

    /** The game folder a world is in, as launchers name it. */
    private static String place(Path world) {
        Path in = world.getParent();
        if (in != null && in.endsWith("saves")) in = in.getParent();
        if (in != null && in.getParent() != null && in.getParent().getFileName() != null
                && (in.endsWith("minecraft") || in.endsWith(".minecraft"))) in = in.getParent();
        return in == null || in.getFileName() == null ? "" : in.getFileName().toString();
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, Ore.Style style, Runnable action) {
        Ore.button(g, font, x, y, w, 18, label, style, Ore.inside(mx, my, x, y, w, 18), true);
        hits.add(new Hit(x, y, w, 18, action));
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
