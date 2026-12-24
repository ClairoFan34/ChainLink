package dev.chainlink.compat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A screen that is called the way 1.21.1 does it, so Chain Link's screens can be the same in both versions. */
public abstract class NewScreen extends Screen {
    protected NewScreen(Component title) {
        super(title);
    }

    /** In 1.21.1 the background is part of drawing the screen. Here each screen has to ask for it. */
    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        super.render(g, mouseX, mouseY, partialTick);
    }

    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
    }

    /** @param dx sideways scrolling, which 1.20.1 doesn't report */
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        return super.mouseScrolled(x, y, dy);
    }

    @Override
    public final boolean mouseScrolled(double x, double y, double dy) {
        return mouseScrolled(x, y, 0, dy);
    }
}
