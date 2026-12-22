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
    /** Backgrounds for two sections side by side on a panel, so each reads as its own box. */
    public static final int SECTION_DARK = 0xFF222324, SECTION_LIGHT = 0xFF404143;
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

    public static final int ICON_BG = 0xFF8B8D91;

    /** Behind the question mark of a player whose skin isn't known. */
    public static final int UNKNOWN_BG = 0xFF141415;

    /**
     * The chain icon: Minecraft's own chain block, drawn by the game in 3D, lying along the depth (Z) axis and seen
     * from above at an angle, so it runs diagonally into the screen. On an 18x18 grey square.
     */
    private static final net.minecraft.world.item.ItemStack CHAIN =
            new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CHAIN);
    private static boolean chain3dBroken;

    public static void chainIcon(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 18, y + 18, BLACK);
        g.fill(x + 1, y + 1, x + 17, y + 17, ICON_BG);
        if (!chain3dBroken) {
            var pose = g.pose();
            pose.pushPose();
            try {
                pose.translate(x + 9, y + 9, 150);
                pose.scale(19, -19, 19); // block units to pixels; GUI y points down
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(30));
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(45));
                pose.translate(-0.5, -0.5, -0.5);
                var state = net.minecraft.world.level.block.Blocks.CHAIN.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.ChainBlock.AXIS, net.minecraft.core.Direction.Axis.Z);
                net.minecraft.client.Minecraft.getInstance().getBlockRenderer().renderSingleBlock(state, pose,
                        g.bufferSource(), 0xF000F0, net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
                g.flush();
                return;
            } catch (Throwable t) {
                chain3dBroken = true; // fall back to the flat item from now on
            } finally {
                pose.popPose();
            }
        }
        try {
            g.renderItem(CHAIN, x + 1, y + 1);
        } catch (Throwable ignored) {
            // the grey square alone is fine
        }
    }

    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, BLACK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, PANEL);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, PANEL_EDGE);
    }

    public static final int CHECK = 12;

    /** A checkbox for an on/off setting: green with a check mark when on, empty when off. The caller makes it clickable. */
    public static void checkbox(GuiGraphics g, Font font, int x, int y, boolean on) {
        box(g, x, y, CHECK, CHECK, on ? GREEN : BLACK);
        if (on) g.drawString(font, "✔", x + 3, y + 2, WHITE, false);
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

    /**
     * A square avatar: the player's Minecraft head when their skin is known and loaded, else a question mark.
     */
    public static void avatar(GuiGraphics g, Font font, int x, int y, int size, String name,
                              java.util.Optional<String> minecraftName, boolean dim) {
        var skin = minecraftName.flatMap(PlayerHeads::skin);
        if (skin.isPresent()) head(g, x, y, size, skin.get(), dim);
        else unknownHead(g, font, x, y, size);
    }

    /** As above, for a Minecraft account id (players on the allow list). */
    public static void avatar(GuiGraphics g, Font font, int x, int y, int size, String name, java.util.UUID id,
                              boolean dim) {
        var skin = PlayerHeads.skin(id);
        if (skin.isEmpty()) skin = PlayerHeads.skin(name);
        if (skin.isPresent()) head(g, x, y, size, skin.get(), dim);
        else unknownHead(g, font, x, y, size);
    }

    private static void head(GuiGraphics g, int x, int y, int size, net.minecraft.client.resources.PlayerSkin skin,
                             boolean dim) {
        g.fill(x, y, x + size, y + size, BLACK);
        net.minecraft.client.gui.components.PlayerFaceRenderer.draw(g, skin, x + 1, y + 1, size - 2);
        if (dim) g.fill(x + 1, y + 1, x + size - 1, y + size - 1, 0x88000000);
    }

    /**
     * The avatar of a player whose skin isn't known (or hasn't loaded yet): a dark box with a white question mark in
     * its centre. The light edge keeps the box visible on dark rows. Big avatars get a double-size question mark.
     */
    private static void unknownHead(GuiGraphics g, Font font, int x, int y, int size) {
        g.fill(x, y, x + size, y + size, PANEL_EDGE);
        g.fill(x + 1, y + 1, x + size - 1, y + size - 1, UNKNOWN_BG);
        int scale = size >= 24 ? 2 : 1;
        var pose = g.pose();
        pose.pushPose();
        // The glyph itself is 5x7 pixels, without the font's spacing.
        pose.translate(x + (size - 5 * scale) / 2, y + (size - 7 * scale) / 2, 0);
        pose.scale(scale, scale, 1);
        g.drawString(font, "?", 0, 0, WHITE, false);
        pose.popPose();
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
