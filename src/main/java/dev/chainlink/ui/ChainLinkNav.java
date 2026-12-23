package dev.chainlink.ui;

import dev.chainlink.discord.DiscordSession;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;

/**
 * The bar across the top of every Chain Link page: chain icon, underlined title, the Friends, Your world and Settings tabs,
 * the Discord name and a close button. Switching tabs swaps the page under the same bar and keeps the screen the
 * menu was opened from, so closing always goes back there.
 */
public final class ChainLinkNav {
    public static final int HEIGHT = 22;

    public enum Tab { FRIENDS, WORLD, SETTINGS }

    /** Where a page registers a clickable area. */
    public interface Hits {
        void add(int x, int y, int w, int h, Runnable action);
    }

    private ChainLinkNav() {}

    /** The page for a tab. Your world shows the hosting panel once the world is open, otherwise the open page. */
    public static Screen page(Tab tab, Screen root) {
        if (tab == Tab.FRIENDS) return new FriendsScreen(root);
        if (tab == Tab.SETTINGS) return new SettingsScreen(root);
        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        return server != null && server.isPublished() ? new HostingScreen(root) : new OpenToFriendsScreen(root);
    }

    /** Whether a screen is one of the menu's tabs. */
    public static boolean isPage(Screen screen) {
        return screen instanceof FriendsScreen || screen instanceof HostingScreen
                || screen instanceof OpenToFriendsScreen || screen instanceof SettingsScreen;
    }

    public static void draw(GuiGraphics g, Font font, int width, int mx, int my, Tab selected, Screen root, Hits hits,
                            Runnable close) {
        Minecraft mc = Minecraft.getInstance();
        g.fill(0, 0, width, HEIGHT, Ore.NAV_BG);
        g.fill(0, HEIGHT - 1, width, HEIGHT, Ore.BLACK);
        Ore.chainIcon(g, 6, 2);
        Component title = Component.literal("Chain Link").withStyle(ChatFormatting.UNDERLINE);
        g.drawString(font, title, 30, 7, Ore.WHITE, false);
        int x = 30 + font.width(title) + 10;
        g.fill(x, 4, x + 1, HEIGHT - 4, 0xFF5A5B5C);
        x += 8;
        x = tab(g, font, mx, my, x, Component.translatable("chainlink.tab.friends"), selected == Tab.FRIENDS, true,
                () -> mc.setScreen(page(Tab.FRIENDS, root)), hits);
        x = tab(g, font, mx, my, x + 4, Component.translatable("chainlink.tab.world"), selected == Tab.WORLD,
                mc.getSingleplayerServer() != null, () -> mc.setScreen(page(Tab.WORLD, root)), hits);
        tab(g, font, mx, my, x + 4, Component.translatable("chainlink.tab.settings"), selected == Tab.SETTINGS, true,
                () -> mc.setScreen(page(Tab.SETTINGS, root)), hits);

        String me = DiscordSession.get().selfName();
        int closeX = width - 22;
        if (me != null && !me.isEmpty()) {
            String label = "Discord: " + me;
            g.drawString(font, label, closeX - 8 - font.width(label), 7, Ore.MUTED, false);
        }
        boolean over = Ore.inside(mx, my, closeX, 3, 18, 16);
        Ore.button(g, font, closeX, 3, 18, 16, Component.literal("x"), Ore.Style.LIGHT, over, true);
        hits.add(closeX, 3, 18, 16, close);
    }

    private static int tab(GuiGraphics g, Font font, int mx, int my, int x, Component label, boolean selected,
                           boolean enabled, Runnable action, Hits hits) {
        int w = font.width(label) + 16, y = 3, h = HEIGHT - 6;
        boolean hover = enabled && !selected && Ore.inside(mx, my, x, y, w, h);
        Ore.box(g, x, y, w, h, selected ? Ore.PANEL : hover ? 0xFF4A4B4D : 0xFF2E2F30);
        if (selected) g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, Ore.GREEN);
        g.drawString(font, label, x + 8, y + (h - 8) / 2, enabled ? (selected ? Ore.WHITE : Ore.MUTED) : 0xFF6D6E6F, false);
        if (enabled && !selected) hits.add(x, y, w, h, action);
        return x + w;
    }
}
