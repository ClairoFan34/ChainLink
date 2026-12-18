package dev.chainlink.ui;

import dev.chainlink.discord.Social;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Asks the host for a friend's Minecraft name when the friend doesn't have Chain Link. Kept in memory only. */
public final class NamePromptScreen extends Screen {
    private final Screen parent;
    private final long discordId;
    private final String friendName;
    private EditBox box;
    private Component error = Component.empty();

    public NamePromptScreen(Screen parent, long discordId, String friendName) {
        super(Component.translatable("chainlink.name.title", friendName));
        this.parent = parent;
        this.discordId = discordId;
        this.friendName = friendName;
    }

    @Override
    protected void init() {
        int cx = width / 2;
        box = new EditBox(font, cx - 100, height / 2 - 10, 200, 20, Component.translatable("chainlink.allow.name"));
        box.setMaxLength(16);
        box.setHint(Component.translatable("chainlink.allow.hint"));
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.translatable("chainlink.name.save"), b -> save())
                .bounds(cx - 100, height / 2 + 16, 98, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(cx + 2, height / 2 + 16, 98, 20).build());
        setInitialFocus(box);
    }

    private void save() {
        if (Social.get().setTypedName(discordId, box.getValue()).isPresent()) onClose();
        else error = Component.translatable("chainlink.allow.result.invalid_name", box.getValue());
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == 257 || key == 335) {
            save();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, height / 2 - 52, 0xFFFFFF);
        g.drawCenteredString(font, Component.translatable("chainlink.name.why", friendName), width / 2, height / 2 - 36, 0xAAAAAA);
        g.drawCenteredString(font, error, width / 2, height / 2 + 44, 0xFF5555);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        dev.chainlink.ui.Ore.background(g, width, height);
    }
}
