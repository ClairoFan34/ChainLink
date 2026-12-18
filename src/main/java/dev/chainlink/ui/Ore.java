package dev.chainlink.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Drawing helpers for Chain Link's screens, in the flat, bevelled "Ore UI" look of the mockups:
 * dark panels with a light top edge, and chunky buttons with a dark bottom edge.
 */
public final class Ore {
    public static final int BLACK = 0xFF1E1E1F;
    public static final int PANEL = 0xFF313233;
    public static final int PANEL_EDGE = 0xFF5A5B5C;
    public static final int ROW_LINE = 0xFF262728;
    public static final int PICK = 0xFF2A2B2C;
    public static final int MUTED = 0xFFB1B2B5;
    public static final int WHITE = 0xFFFFFFFF;
    public static final int GREEN = 0xFF3F8A2B, GREEN_HI = 0xFF4A9A34, GREEN_TOP = 0xFF6FB455, GREEN_LOW = 0xFF1F4D14;
    public static final int LIGHT = 0xFFE6E8EB, LIGHT_HI = 0xFFF4F5F6, LIGHT_LOW = 0xFF8A8C90;
    public static final int DARK = 0xFF48494A, DARK_TOP = 0xFF6D6E6F, DARK_LOW = 0xFF232425;
    public static final int BLUE = 0xFF2F6FB5;
    public static final int AMBER = 0xFFD9A21B;
    public static final int OK_BG = 0xFF263A20, WARN_BG = 0xFF3D3218, BAD_BG = 0xFF4A2020;
    public static final int RED = 0xFFE05555;

    public enum Style { GREEN, LIGHT, DARK }

    private Ore() {}

    /**
     * Screen background: see-through in a world (a light dim so text stays readable, no blur),
     * solid in the main menus.
     */
    public static void background(GuiGraphics g, int width, int height) {
        boolean inWorld = net.minecraft.client.Minecraft.getInstance().level != null;
        g.fill(0, 0, width, height, inWorld ? 0x66000000 : 0xFF262728);
    }

    public static final int NAV_BG = 0xFF3C3D3F;

    /**
     * A small chain icon, 18x7: a link seen face-on, a link turned along the depth axis (seen edge-on, so it
     * looks like a bar threaded through both), and another face-on link.
     */
    public static void chainIcon(GuiGraphics g, int x, int y) {
        int metal = 0xFFC9CBCE, shade = 0xFF8A8C90, hi = 0xFFF4F5F6;
        // left link, face-on
        ring(g, x, y, metal, shade);
        // middle link, turned 90 degrees: a bar with a light top edge
        g.fill(x + 6, y + 2, x + 12, y + 5, shade);
        g.fill(x + 6, y + 2, x + 12, y + 3, hi);
        // right link, face-on
        ring(g, x + 10, y, metal, shade);
    }

    private static void ring(GuiGraphics g, int x, int y, int c, int dark) {
        g.fill(x + 2, y, x + 6, y + 1, c);          // top
        g.fill(x + 1, y + 1, x + 2, y + 2, c);
        g.fill(x + 6, y + 1, x + 7, y + 2, c);
        g.fill(x, y + 2, x + 1, y + 5, c);          // left side
        g.fill(x + 7, y + 2, x + 8, y + 5, c);      // right side
        g.fill(x + 1, y + 5, x + 2, y + 6, dark);
        g.fill(x + 6, y + 5, x + 7, y + 6, dark);
        g.fill(x + 2, y + 6, x + 6, y + 7, dark);   // bottom, in shade
    }

    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, BLACK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, PANEL);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, PANEL_EDGE);
    }

    public static void box(GuiGraphics g, int x, int y, int w, int h, int fill) {
        g.fill(x, y, x + w, y + h, BLACK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
    }

    /** A chunky button. Returns nothing: hit-testing is done by the caller with {@link #inside}. */
    public static void button(GuiGraphics g, Font font, int x, int y, int w, int h, Component label, Style style,
                              boolean hovered, boolean enabled) {
        int face, top, low, text;
        switch (style) {
            case GREEN -> { face = hovered ? GREEN_HI : GREEN; top = GREEN_TOP; low = GREEN_LOW; text = WHITE; }
            case LIGHT -> { face = hovered ? LIGHT_HI : LIGHT; top = WHITE; low = LIGHT_LOW; text = BLACK; }
            default -> { face = DARK; top = DARK_TOP; low = DARK_LOW; text = WHITE; }
        }
        if (!enabled) { face = DARK; top = DARK_TOP; low = DARK_LOW; text = 0xFF8A8C90; }
        g.fill(x, y, x + w, y + h, BLACK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, face);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, top);
        g.fill(x + 1, y + h - 3, x + w - 1, y + h - 1, low);
        int tw = font.width(label);
        g.drawString(font, label, x + (w - tw) / 2, y + (h - 3 - 8) / 2 + 1, text, false);
    }

    /** A small coloured tag like "Playing". */
    public static int tag(GuiGraphics g, Font font, int x, int y, Component label, int bg, int fg) {
        int w = font.width(label) + 8;
        box(g, x, y, w, 12, bg);
        g.drawString(font, label, x + 4, y + 2, fg, false);
        return w;
    }

    /** A square avatar with initials. */
    public static void avatar(GuiGraphics g, Font font, int x, int y, int size, String name, boolean dim) {
        box(g, x, y, size, size, dim ? LIGHT_LOW : MUTED);
        String initials = initials(name);
        g.drawString(font, initials, x + (size - font.width(initials)) / 2, y + (size - 8) / 2, BLACK, false);
    }

    public static String initials(String name) {
        String letters = name == null ? "" : name.replaceAll("[^\\p{L}\\p{N}]", "");
        if (letters.isEmpty()) return "?";
        return letters.substring(0, Math.min(2, letters.length())).toUpperCase(java.util.Locale.ROOT);
    }

    public static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    /** Trims text to fit, adding an ellipsis. */
    public static String fit(Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        String ell = "…";
        return font.plainSubstrByWidth(text, Math.max(0, width - font.width(ell))) + ell;
    }
}
