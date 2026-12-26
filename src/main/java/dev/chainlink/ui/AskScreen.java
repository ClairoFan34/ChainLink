package dev.chainlink.ui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** A title, some text and a row of buttons that change as something goes on. The last button always closes the screen. */
abstract class AskScreen extends Screen {
    protected record Choice(Component label, Runnable action) {}

    private Component text = Component.empty();
    private List<Choice> choices = List.of();
    private boolean working;

    protected AskScreen(Component title) {
        super(title);
    }

    /** Something is going on. */
    protected final void show(Component text, Choice... choices) {
        ask(text, choices);
        working = true;
    }

    protected final void ask(Component text, Choice... choices) {
        this.text = text;
        this.choices = List.of(choices);
        working = false;
        if (minecraft != null) rebuildWidgets(); // else they're made when the screen opens
    }

    /** 0 to 100, or -1 when it isn't known. Only drawn while something is going on. */
    protected int percent() {
        return -1;
    }

    protected Component closeLabel() {
        return Component.translatable("gui.cancel");
    }

    @Override
    protected void init() {
        List<Choice> all = new ArrayList<>(choices);
        all.add(new Choice(closeLabel(), this::onClose));
        int w = Math.min(150, (width - 20) / all.size() - 4), x = (width - all.size() * (w + 4) + 4) / 2;
        for (Choice c : all) {
            addRenderableWidget(Button.builder(c.label(), b -> c.action().run()).bounds(x, height / 2 + 40, w, 20).build());
            x += w + 4;
        }
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        super.render(g, mx, my, partialTick);
        int w = Math.min(340, width - 20), x = (width - w) / 2, y = height / 2 - 60;
        g.drawCenteredString(font, title.copy().withStyle(ChatFormatting.BOLD), width / 2, y, Ore.WHITE);
        y += 18;
        for (var line : font.split(text, w)) {
            g.drawString(font, line, x, y, Ore.WHITE, false);
            y += 10;
        }
        if (!working) return;
        int percent = percent();
        SyncUploadScreen.bar(g, x, y + 8, w, percent >= 0 ? percent : (int) (System.currentTimeMillis() / 30 % 100));
    }
}
