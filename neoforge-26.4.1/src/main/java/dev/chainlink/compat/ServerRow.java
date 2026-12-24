package dev.chainlink.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** A row in the server list that is called the way 1.21.1 does it. */
public abstract class ServerRow extends ServerSelectionList.Entry implements Rows.RowAccess {
    public abstract void render(GuiGraphicsExtractor g, int index, int top, int left, int width, int height, int mouseX, int mouseY,
                                boolean hovering, float partialTick);

    @Override
    public final void extractContent(GuiGraphicsExtractor g, boolean hovered) {
        render(g, 0, getContentY(), getContentX(), getContentWidth(), getContentHeight(), g.mouseX(), g.mouseY(), hovered, g.partialTicks());
    }

    public abstract boolean mouseClicked(double x, double y, int button);

    @Override
    public final boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return mouseClicked(event.x(), event.y(), event.button());
    }

    /** Enter or Space on the selected row. */
    public abstract void join();

    @Override
    public final boolean keyPressed(KeyEvent event) {
        if (!event.isSelection()) return super.keyPressed(event);
        join();
        return true;
    }

    @Override
    protected final boolean matches(ServerSelectionList.Entry other) {
        return other == this;
    }

    @Override
    public final void chainlink$setHeight(int height) {
        setHeight(height);
    }
}
