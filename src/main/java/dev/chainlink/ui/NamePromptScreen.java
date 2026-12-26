package dev.chainlink.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.chainlink.discord.Social;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Asks the host for a friend's Minecraft name when the friend doesn't have Chain Link. Saved on this computer. */
public final class NamePromptScreen extends Screen {
    private final Screen parent;
    private final long discordId;
    private final String friendName;
    /** Runs after a valid name is saved, e.g. to let the friend in as the host asked. May be null. */
    private final Runnable afterSave;
    /** Offline or set to Invisible: they may well have Chain Link, so the text doesn't say they don't. */
    private final boolean looksOffline;
    private EditBox box;
    private Component error = Component.empty();

    public NamePromptScreen(Screen parent, long discordId, String friendName) {
        this(parent, discordId, friendName, null);
    }

    public NamePromptScreen(Screen parent, long discordId, String friendName, Runnable afterSave) {
        super(Component.translatable("chainlink.name.title", friendName));
        this.parent = parent;
        this.discordId = discordId;
        this.friendName = friendName;
        this.afterSave = afterSave;
        this.looksOffline = Social.get().friend(discordId).map(f -> !f.online() && !f.hasChainLink()).orElse(false);
    }

    @Override
    protected void init() {
        int cx = width / 2;
        box = new EditBox(font, cx - 100, height / 2 - 10, 200, 20, Component.translatable("chainlink.allow.name"));
        box.setMaxLength(16);
        box.setHint(Component.translatable("chainlink.allow.hint"));
        Social.get().typedName(discordId).ifPresent(box::setValue);
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.translatable(afterSave == null ? "chainlink.name.save" : "chainlink.friends.invite"), b -> save())
                .bounds(cx - 100, height / 2 + 16, 98, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(cx + 2, height / 2 + 16, 98, 20).build());
        setInitialFocus(box);
    }

    private void save() {
        if (Social.get().setTypedName(discordId, box.getValue()).isPresent()) {
            onClose();
            if (afterSave != null) afterSave.run();
        } else error = Component.translatable("chainlink.allow.result.invalid_name", box.getValue());
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
            save();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, height / 2 - 52, 0xFFFFFFFF);
        g.drawCenteredString(font, Component.translatable(looksOffline ? "chainlink.name.why_offline" : "chainlink.name.why", friendName), width / 2, height / 2 - 36, 0xFFAAAAAA);
        g.drawCenteredString(font, error, width / 2, height / 2 + 44, 0xFFFF5555);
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
