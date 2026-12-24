package dev.chainlink.ui;

import net.minecraft.client.gui.GuiGraphics;

/**
 * Minecraft's own chain block, drawn by the game in 3D, lying along the depth (Z) axis and seen from above at an angle,
 * so it runs diagonally into the screen. In its own file because every Minecraft version draws blocks another way.
 */
final class ChainIcon {
    private ChainIcon() {}

    private static final net.minecraft.world.item.ItemStack CHAIN =
            new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CHAIN);
    private static boolean chain3dBroken;

    static void draw(GuiGraphics g, int x, int y) {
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
}
