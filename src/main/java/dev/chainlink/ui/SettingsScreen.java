package dev.chainlink.ui;

import dev.chainlink.core.settings.Settings;
import dev.chainlink.discord.Social;
import dev.chainlink.settings.ChainLinkSettings;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Chain Link's settings page: whether Chain Link shows in your Discord status, and whether a pop-up
 * shows when a friend opens a world you can join. Changes apply at once and are saved to {@code config/chainlink.properties}.
 */
public final class SettingsScreen extends Screen {
    private static final int ROW_PAD = 8, CHECK_W = Ore.CHECK;
    private final Screen parent;
    private final List<Hit> hits = new ArrayList<>();

    private record Hit(int x, int y, int w, int h, Runnable action) {}

    public SettingsScreen(Screen parent) {
        super(Component.translatable("chainlink.settings.title"));
        this.parent = parent;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        hits.clear();
        Ore.background(g, width, height);
        ChainLinkNav.draw(g, font, width, mx, my, ChainLinkNav.Tab.SETTINGS, parent,
                (x, y, w, h, action) -> hits.add(new Hit(x, y, w, h, action)), this::onClose);

        Settings s = ChainLinkSettings.get();
        int w = Math.min(width - 16, 420), x = (width - w) / 2;
        int y = ChainLinkNav.HEIGHT + 12;
        g.drawString(font, title.copy().withStyle(net.minecraft.ChatFormatting.UNDERLINE), x, y, Ore.WHITE, false);
        Component copies = Component.translatable("chainlink.copies.button");
        int cw = font.width(copies) + 14, cx = x + w - cw;
        Ore.button(g, font, cx, y - 7, cw, 18, copies, Ore.Style.DARK, Ore.inside(mx, my, cx, y - 7, cw, 18), true);
        hits.add(new Hit(cx, y - 7, cw, 18, () -> minecraft.setScreen(new CopiesScreen(this))));
        if (dev.chainlink.sync.GoogleAccount.available()) {
            Component sync = Component.translatable("chainlink.sync.button");
            int sw = font.width(sync) + 14, sx = cx - sw - 4;
            Ore.button(g, font, sx, y - 7, sw, 18, sync, Ore.Style.DARK, Ore.inside(mx, my, sx, y - 7, sw, 18), true);
            hits.add(new Hit(sx, y - 7, sw, 18, () -> minecraft.setScreen(new SyncScreen(this))));
            cx = sx;
        }
        if (UpgradeScreen.available()) {
            Component old = Component.translatable("chainlink.upgrade.button");
            int ow = font.width(old) + 14, ox = cx - ow - 4;
            Ore.button(g, font, ox, y - 7, ow, 18, old, Ore.Style.DARK, Ore.inside(mx, my, ox, y - 7, ow, 18), true);
            hits.add(new Hit(ox, y - 7, ow, 18, () -> UpgradeScreen.open(this)));
        }
        y += 16;
        y = row(g, mx, my, x, y, w, "chainlink.settings.status", s.discordStatus(), old -> old.withDiscordStatus(!old.discordStatus()));
        y = row(g, mx, my, x, y + 6, w, "chainlink.settings.popups", s.hostingPopups(),
                old -> old.withHostingPopups(!old.hostingPopups()));
        y = row(g, mx, my, x, y + 6, w, "chainlink.settings.discord_invites", s.discordInvites(),
                old -> old.withDiscordInvites(!old.discordInvites()));
        super.render(g, mx, my, pt);
    }

    /** One setting: name, explanation, and a checkbox on the right. Returns the y below it. */
    private int row(GuiGraphics g, int mx, int my, int x, int y, int w, String key, boolean on, UnaryOperator<Settings> flip) {
        int textW = w - CHECK_W - ROW_PAD * 3;
        var lines = font.split(Component.translatable(key + ".body"), textW);
        int h = ROW_PAD * 2 + 12 + lines.size() * 10;
        Ore.panel(g, x, y, w, h);
        g.drawString(font, Component.translatable(key), x + ROW_PAD, y + ROW_PAD, Ore.WHITE, false);
        int ty = y + ROW_PAD + 12;
        for (var line : lines) {
            g.drawString(font, line, x + ROW_PAD, ty, Ore.MUTED, false);
            ty += 10;
        }
        int sx = x + w - CHECK_W - ROW_PAD, sy = y + ROW_PAD;
        Ore.checkbox(g, font, sx, sy + 2, on);
        // The whole row toggles, so it's an easy target.
        hits.add(new Hit(x, y, w, h, () -> {
            ChainLinkSettings.set(flip.apply(ChainLinkSettings.get()));
            Social.get().settingsChanged();
        }));
        return y + h;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // drawn in render()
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
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
