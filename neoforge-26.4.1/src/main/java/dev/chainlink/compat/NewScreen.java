package dev.chainlink.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** A screen that is called the way 1.21.1 does it, so Chain Link's screens can be the same in every version. */
public abstract class NewScreen extends Screen {
    /** What Minecraft is reporting right now, for {@code super} calls, which only get the old arguments. */
    private MouseButtonEvent click;
    private boolean doubleClick;
    private KeyEvent key;
    private CharacterEvent typed;

    protected NewScreen(Component title) {
        super(title);
    }

    // ---- drawing ----

    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g);
    }

    @Override
    public final void extractRenderState(GuiGraphicsExtractor g) {
        render(g, g.mouseX(), g.mouseY(), g.partialTicks());
    }

    public void renderBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(g);
    }

    @Override
    public final void extractBackground(GuiGraphicsExtractor g) {
        renderBackground(g, g.mouseX(), g.mouseY(), g.partialTicks());
    }

    // ---- input ----

    public boolean mouseClicked(double x, double y, int button) {
        return super.mouseClicked(click, doubleClick);
    }

    @Override
    public final boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        click = event;
        this.doubleClick = doubleClick;
        return mouseClicked(event.x(), event.y(), event.button());
    }

    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        return super.mouseDragged(click, dx, dy);
    }

    @Override
    public final boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        click = event;
        return mouseDragged(event.x(), event.y(), event.button(), dx, dy);
    }

    public boolean mouseReleased(double x, double y, int button) {
        return super.mouseReleased(click);
    }

    @Override
    public final boolean mouseReleased(MouseButtonEvent event) {
        click = event;
        return mouseReleased(event.x(), event.y(), event.button());
    }

    /** @param key one of the {@code InputConstants.KEY_} constants, which have other values than in 1.21.1 */
    public boolean keyPressed(int key, int scan, int modifiers) {
        return super.keyPressed(this.key);
    }

    @Override
    public final boolean keyPressed(KeyEvent event) {
        key = event;
        return keyPressed(event.key(), event.keycode(), event.modifiers());
    }

    public boolean charTyped(char c, int modifiers) {
        return super.charTyped(typed);
    }

    @Override
    public final boolean charTyped(CharacterEvent event) {
        typed = event;
        return charTyped((char) event.codepoint(), 0);
    }
}
