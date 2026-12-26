package dev.chainlink.ui;

import dev.chainlink.shared.HostSwitch;
import dev.chainlink.shared.HostedWorlds;
import dev.chainlink.shared.WorldCopies;
import dev.chainlink.sync.WorldSync;
import dev.chainlink.upgrade.OldWorld;
import dev.chainlink.upgrade.WorldUpgrade;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** Everything that can go wrong when a world from an older Minecraft is upgraded, then the upgrade of a copy of it. */
public final class UpgradeWorldScreen extends Screen {
    private static final int PAD = 8, MODS_SHOWN = 12, FOOTER = 48;
    private static boolean passing;

    private final OldWorld world;
    private final Runnable cancel;
    /** Opens the original itself, or null when that isn't offered. */
    private final Runnable openOriginal;
    private final List<Hit> hits = new ArrayList<>();
    private final List<Warning> warnings = new ArrayList<>();
    private Component size = Component.empty();
    private boolean understood;
    private final Scroller list = new Scroller();
    /** How tall the warnings were when last drawn. */
    private int textHeight;
    private WorldUpgrade work;
    private WorldUpgrade.Done done;
    private Component problem;

    private record Warning(int color, Component title, Component text) {}

    UpgradeWorldScreen(OldWorld world, Runnable cancel, Runnable openOriginal) {
        super(Component.translatable("chainlink.upgrade.title", SharedConstants.getCurrentVersion().getName()));
        this.world = world;
        this.cancel = cancel;
        this.openOriginal = openOriginal;
        String now = SharedConstants.getCurrentVersion().getName();
        warn(Ore.AMBER, "one_way", world.version(), now);
        if (!world.gone().isEmpty()) warn(Ore.RED, "gone", list(world.gone()));
        if (!world.fewer().isEmpty()) {
            warn(Ore.RED, "fewer", list(world.fewer().entrySet().stream().map(e -> e.getKey() + " (" + e.getValue() + ")").toList()));
        }
        warn(Ore.AMBER, "mod_data");
        if (!world.dataPacks().isEmpty()) warn(Ore.AMBER, "data_packs", list(world.dataPacks()));
        warn(Ore.AMBER, "friends", now, world.version());
        WorldUpgrade.size(world).thenAccept(bytes -> size = Component.translatable("chainlink.upgrade.size", WorldCopies.size(bytes)));
    }

    private void warn(int color, String key, Object... blanks) {
        warnings.add(new Warning(color, Component.translatable("chainlink.upgrade.warn." + key),
                Component.translatable("chainlink.upgrade.warn." + key + ".body", blanks)));
    }

    private static String list(List<String> names) {
        return names.stream().limit(MODS_SHOWN).collect(Collectors.joining(", ")) + (names.size() > MODS_SHOWN ? "…" : "");
    }

    /** True when this screen takes over, for a world that this Minecraft would upgrade where it is. */
    public static boolean stop(String name, Runnable cancel, Runnable play) {
        if (passing) return false;
        Path folder = Minecraft.getInstance().getLevelSource().getBaseDir().resolve(name);
        Optional<OldWorld> old = OldWorld.in(folder);
        if (old.isEmpty()) return false;
        // The original of a shared or synced world has to stay as it is: the others on the older Minecraft need it.
        boolean others = HostedWorlds.worldIn(folder).isPresent() || WorldSync.record(folder).isPresent();
        Minecraft.getInstance().setScreen(new UpgradeWorldScreen(old.get(), cancel, others ? null : () -> pass(play)));
        return true;
    }

    private static void pass(Runnable play) {
        passing = true;
        try {
            play.run();
        } finally {
            passing = false;
        }
    }

    private void start() {
        HostSwitch.dontOpen(); // the copy is another world than the one friends are waiting for
        problem = null;
        WorldUpgrade mine = work = new WorldUpgrade();
        mine.start(world).whenComplete((result, failed) -> {
            if (work != mine) return;
            work = null;
            done = result;
            if (failed != null) {
                problem = Component.translatable(failed instanceof WorldUpgrade.InUse ? "chainlink.upgrade.in_use" : "chainlink.upgrade.failed");
            }
        });
    }

    private void play() {
        minecraft.createWorldOpenFlows().openWorld(done.folder(), cancel);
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
        int fy = y + h - FOOTER;
        if (work != null || done != null) working(g, mx, my, ix, cy, iw, fy + 22);
        else asking(g, mx, my, ix, cy, iw, fy);
    }

    private void asking(GuiGraphics g, int mx, int my, int x, int y, int w, int fy) {
        int textW = w - 16, bottom = fy - 4;
        int known = textHeight;
        int[] ty = {y + 2 - list.begin(g, hits, x, y, w, bottom - y, known)};
        int top = ty[0];
        text(g, Component.translatable("chainlink.upgrade.about", world.name(), world.version()).append(" ").append(size), x, w - 6, ty, Ore.WHITE);
        ty[0] += 5;
        for (Warning warning : warnings) {
            int from = ty[0];
            text(g, warning.title(), x + 8, textW, ty, warning.color());
            text(g, warning.text(), x + 8, textW, ty, Ore.WHITE);
            g.fill(x, from, x + 2, ty[0] - 1, warning.color());
            ty[0] += 6;
        }
        textHeight = ty[0] - top;
        list.end(g, hits, x + w - 3, mx, my);

        // Only once everything was on the screen.
        boolean read = known > 0 && list.atEnd();
        Component agree = problem != null ? problem : Component.translatable(read || understood ? "chainlink.upgrade.understood" : "chainlink.upgrade.scroll");
        if (problem == null && (read || understood)) {
            Ore.checkbox(g, font, x, fy + 2, understood);
            hits.add(new Hit(x, fy, w, 16, () -> understood = !understood));
            g.drawString(font, Ore.fit(font, agree.getString(), w - 20), x + 18, fy + 4, Ore.WHITE, false);
        } else {
            g.drawString(font, Ore.fit(font, agree.getString(), w), x, fy + 4, problem != null ? Ore.RED : Ore.MUTED, false);
        }
        int n = openOriginal == null ? 2 : 3, bw = (w - (n - 1) * 4) / n, by = fy + 22;
        button(g, mx, my, x, by, bw, Component.translatable("chainlink.upgrade.start"), Ore.Style.GREEN, understood, this::start);
        if (openOriginal != null) {
            button(g, mx, my, x + bw + 4, by, bw, Component.translatable("chainlink.upgrade.no_copy"), Ore.Style.DARK, understood, openOriginal);
        }
        button(g, mx, my, x + w - bw, by, bw, Component.translatable("gui.cancel"), Ore.Style.LIGHT, true, this::onClose);
    }

    private void working(GuiGraphics g, int mx, int my, int x, int y, int w, int by) {
        int[] ty = {y + 10};
        int bw = (w - 4) / 2;
        if (work != null) {
            text(g, Component.translatable("chainlink.upgrade.copying", world.name()), x, w, ty, Ore.WHITE);
            SyncUploadScreen.bar(g, x, ty[0] + 8, w, work.percent());
            button(g, mx, my, x + w - bw, by, bw, Component.translatable("gui.cancel"), Ore.Style.LIGHT, true, () -> {
                work.cancel();
                work = null;
            });
            return;
        }
        text(g, Component.translatable("chainlink.upgrade.done", done.name(), world.version()), x, w, ty, Ore.WHITE);
        ty[0] += 5;
        text(g, Component.translatable("chainlink.upgrade.done.check", world.version()), x, w, ty, Ore.AMBER);
        button(g, mx, my, x, by, bw, Component.translatable("chainlink.upgrade.play"), Ore.Style.GREEN, minecraft.level == null, this::play);
        button(g, mx, my, x + w - bw, by, bw, Component.translatable("gui.done"), Ore.Style.LIGHT, true, this::onClose);
    }

    private void text(GuiGraphics g, Component text, int x, int w, int[] y, int color) {
        for (FormattedCharSequence line : font.split(text, w)) {
            g.drawString(font, line, x, y[0], color, false);
            y[0] += 10;
        }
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
        if (work != null) work.cancel();
        work = null;
        cancel.run();
    }
}
