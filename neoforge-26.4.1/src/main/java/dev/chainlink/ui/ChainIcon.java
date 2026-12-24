package dev.chainlink.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Minecraft's own chain block, drawn by the game in 3D. Minecraft only draws blocks in menus as items now, so the angle
 * is in an item model of Chain Link's: {@code models/item/chain_icon.json}.
 */
final class ChainIcon {
    private static ItemStack chain;

    private ChainIcon() {}

    static void draw(GuiGraphicsExtractor g, int x, int y) {
        try {
            if (chain == null) {
                ItemStack made = new ItemStack(Items.IRON_CHAIN);
                made.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("chainlink", "chain_icon"));
                chain = made;
            }
            g.item(chain, x + 1, y + 1);
        } catch (Throwable ignored) {
            // the grey square alone is fine
        }
    }
}
