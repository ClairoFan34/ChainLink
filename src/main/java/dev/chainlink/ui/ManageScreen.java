package dev.chainlink.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** What can be done with a world or folder in Google Drive. */
final class ManageScreen extends AskScreen {
    private final Screen parent;

    ManageScreen(Screen parent, Component title, Component text, Choice... choices) {
        super(title);
        this.parent = parent;
        ask(text, choices);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Ore.background(g, width, height);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
