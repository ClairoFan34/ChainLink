package dev.chainlink.mods;

import dev.chainlink.core.mods.ModCheck;
import dev.chainlink.core.mods.ModSet.Mod;
import dev.chainlink.ui.Hit;
import dev.chainlink.ui.Ore;
import dev.chainlink.ui.Scroller;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.fml.loading.FMLPaths;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** "Checking mods…", then, only when they don't match, which mods to install, update or remove before joining. */
final class ModCheckScreen extends Screen {
    private static final int ROW = 24, PAD = 8;

    private record Row(Mod mod, Component tag, boolean blocks, Component detail) {}

    private final Screen parent;
    private final String world;
    private final Consumer<ModCheck.Result> join;
    private final Runnable cancel;
    private final List<Row> rows = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();
    private ModCheck.Result result;
    private boolean copied;
    private final Scroller list = new Scroller();

    ModCheckScreen(Screen parent, String world, Consumer<ModCheck.Result> join, Runnable cancel) {
        super(Component.translatable("chainlink.mods.checking", world));
        this.parent = parent;
        this.world = world;
        this.join = join;
        this.cancel = cancel;
    }

    void show(ModCheck.Result result) {
        this.result = result;
        for (Mod m : result.missing()) rows.add(new Row(m, Component.translatable("chainlink.mods.missing"), true,
                Component.translatable("chainlink.mods.missing.detail", m.version())));
        for (Mod m : result.extra()) rows.add(new Row(m, Component.translatable("chainlink.mods.extra"), true,
                Component.translatable("chainlink.mods.extra.detail")));
        for (ModCheck.Different d : result.different()) rows.add(new Row(d.theirs(),
                Component.translatable("chainlink.mods.different"), false,
                Component.translatable("chainlink.mods.different.detail", d.mine().version(), d.theirs().version())));
        for (Mod m : result.maybe()) rows.add(new Row(m, Component.translatable("chainlink.mods.maybe"), false,
                Component.translatable("chainlink.mods.maybe.detail", m.version())));
        minecraft.getNarrator().sayNow(Component.translatable("chainlink.mods.title", world));
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        hits.clear();
        Ore.background(g, width, height);
        if (result == null) {
            g.drawCenteredString(font, Ore.fit(font, title.getString(), width - 20), width / 2, height / 2 - 20, Ore.WHITE);
            button(g, mx, my, width / 2 - 50, height / 2, 100, 20, Component.translatable("gui.cancel"), Ore.Style.LIGHT,
                    this::onClose);
            return;
        }
        int w = Math.min(380, width - 20), x = (width - w) / 2, y = 10, h = height - 20;
        Ore.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - PAD * 2, cy = y + PAD;

        Ore.chainIcon(g, ix, cy);
        String head = Component.translatable("chainlink.mods.title", world).getString();
        g.drawString(font, Component.literal(Ore.fit(font, head, iw - 24)).withStyle(ChatFormatting.UNDERLINE),
                ix + 24, cy + 5, Ore.WHITE, false);
        cy += 24;
        var note = font.split(Component.translatable(result.blocks() ? "chainlink.mods.blocks" : "chainlink.mods.may_work"),
                iw - 12);
        int noteH = note.size() * 10 + 8;
        Ore.box(g, ix, cy, iw, noteH, result.blocks() ? Ore.BAD_BG : Ore.WARN_BG);
        for (int i = 0; i < note.size(); i++) g.drawString(font, note.get(i), ix + 6, cy + 5 + i * 10, Ore.WHITE, false);
        cy += noteH + 4;

        // The four buttons share one line when there's room, else two.
        boolean wide = iw >= 340;
        int footer = wide ? 28 : 50;
        int listH = y + h - footer - cy;
        Ore.box(g, ix, cy, iw, listH, Ore.ROW_LINE);
        int top = cy + 2, view = listH - 4, content = rows.size() * ROW;
        int rw = content > view ? iw - Scroller.ROOM : iw;
        int ry = top - list.begin(g, hits, ix, top, rw, view, content);
        for (int i = 0; i < rows.size(); i++, ry += ROW) {
            if (ry + ROW <= top || ry >= top + view) continue;
            Row r = rows.get(i);
            int tagW = font.width(r.tag()) + 8;
            Ore.tag(g, font, ix + rw - 8 - tagW, ry + 6, r.tag(), r.blocks() ? Ore.BAD_BG : Ore.WARN_BG,
                    r.blocks() ? Ore.RED : Ore.AMBER);
            int textW = rw - 24 - tagW;
            g.drawString(font, Ore.fit(font, r.mod().name(), textW), ix + 6, ry + 3, Ore.WHITE, false);
            g.drawString(font, Ore.fit(font, r.detail().getString(), textW), ix + 6, ry + 13, Ore.MUTED, false);
            if (i < rows.size() - 1) g.fill(ix + 2, ry + ROW - 1, ix + rw - 4, ry + ROW, Ore.PANEL);
        }
        list.end(g, hits, ix + iw - 4, mx, my);

        int fy = y + h - footer + 4, gap = 4;
        int bw = wide ? (iw - gap * 3) / 4 : (iw - gap) / 2;
        int second = wide ? fy : fy + 22, sx = wide ? ix + (bw + gap) * 2 : ix;
        button(g, mx, my, ix, fy, bw, 18, Component.translatable(copied ? "chainlink.mods.copied" : "chainlink.mods.copy"),
                Ore.Style.LIGHT, this::copy);
        button(g, mx, my, ix + bw + gap, fy, bw, 18, Component.translatable("chainlink.mods.folder"), Ore.Style.LIGHT,
                () -> Util.getPlatform().openPath(FMLPaths.MODSDIR.get()));
        button(g, mx, my, sx, second, bw, 18, Component.translatable("chainlink.mods.join"), Ore.Style.DARK,
                () -> join.accept(result));
        button(g, mx, my, sx + bw + gap, second, bw, 18, Component.translatable("gui.back"), Ore.Style.GREEN, this::onClose);
    }

    /** Plain text, to look the mods up or send to the host. */
    private void copy() {
        StringBuilder sb = new StringBuilder(Component.translatable("chainlink.mods.title", world).getString());
        for (Row r : rows) {
            sb.append("\n- ").append(r.mod().name()).append(" (").append(r.tag().getString()).append("): ")
                    .append(r.detail().getString());
        }
        minecraft.keyboardHandler.setClipboard(sb.toString());
        copied = true;
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, int h, Component label, Ore.Style style,
                        Runnable action) {
        Ore.button(g, font, x, y, w, h, label, style, Ore.inside(mx, my, x, y, w, h), true);
        hits.add(new Hit(x, y, w, h, action));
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
        cancel.run();
        minecraft.setScreen(parent);
    }
}
