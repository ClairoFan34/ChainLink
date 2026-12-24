package dev.chainlink.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/**
 * A picture of Minecraft's own chain block, the same as the mod's logo but smaller. The other versions draw the block
 * itself, but Minecraft can't draw blocks or items in menus any more until a world has been opened.
 */
final class ChainIcon {
    private static final Identifier PICTURE = Identifier.fromNamespaceAndPath("chainlink", "textures/gui/chain.png");

    private ChainIcon() {}

    static void draw(GuiGraphicsExtractor g, int x, int y) {
        g.blit(PICTURE, x, y, x + 18, y + 18, 0, 1, 0, 1);
    }
}
