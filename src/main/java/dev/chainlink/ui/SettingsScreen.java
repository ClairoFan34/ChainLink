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
 * Chain Link's settings page: whether Chain Link shows in your Discord status, and whether invites are sent as
 * Discord messages. Changes apply at once and are saved to {@code config/chainlink.properties}.
 */
public final class SettingsScreen extends Screen {
    private static final int ROW_PAD = 8, SWITCH_W = 44;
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
        y += 16;
        y = row(g, mx, my, x, y, w, "chainlink.settings.status", s.discordStatus(), old -> old.withDiscordStatus(!old.discordStatus()));
        y = row(g, mx, my, x, y + 6, w, "chainlink.settings.invites", s.messageInvites(),
                old -> old.withMessageInvites(!old.messageInvites()));
        if (s.messageInvites() && !s.discordStatus()) {
            y += 4;
            for (var line : font.split(Component.translatable("chainlink.settings.invites_need_status"), w)) {
                g.drawString(font, line, x, y, Ore.AMBER, false);
                y += 10;
            }
        }
        super.render(g, mx, my, pt);
    }

    /** One setting: name, explanation, and an On/Off switch on the right. Returns the y below it. */
    private int row(GuiGraphics g, int mx, int my, int x, int y, int w, String key, boolean on, UnaryOperator<Settings> flip) {
        int textW = w - SWITCH_W - ROW_PAD * 3;
        var lines = font.split(Component.translatable(key + ".body"), textW);
        int h = ROW_PAD * 2 + 12 + lines.size() * 10;
        Ore.panel(g, x, y, w, h);
        g.drawString(font, Component.translatable(key), x + ROW_PAD, y + ROW_PAD, Ore.WHITE, false);
        int ty = y + ROW_PAD + 12;
        for (var line : lines) {
            g.drawString(font, line, x + ROW_PAD, ty, Ore.MUTED, false);
            ty += 10;
        }
        int sx = x + w - SWITCH_W - ROW_PAD, sy = y + ROW_PAD;
        Component label = Component.translatable(on ? "options.on" : "options.off");
        Ore.button(g, font, sx, sy, SWITCH_W, 18, label, on ? Ore.Style.GREEN : Ore.Style.DARK,
                Ore.inside(mx, my, sx, sy, SWITCH_W, 18), true);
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
