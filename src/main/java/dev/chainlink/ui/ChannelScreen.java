package dev.chainlink.ui;

import dev.chainlink.core.share.Webhook;
import dev.chainlink.share.ChannelPost;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Sets up posting the join link to a Discord channel. The pasted webhook is hidden and goes to the password store. */
public final class ChannelScreen extends Screen {
    private final Screen parent;
    private final List<Hit> hits = new ArrayList<>();
    private EditBox box;
    private Component status = Component.empty();

    private record Hit(int x, int y, int w, int h, Runnable action) {}

    public ChannelScreen(Screen parent) {
        super(Component.translatable("chainlink.channel.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int w = Math.min(360, width - 20), x = (width - w) / 2;
        box = new EditBox(font, x + 8, height / 2 - 4, w - 16, 18, Component.translatable("chainlink.channel.hint"));
        box.setMaxLength(300);
        box.setHint(Component.translatable("chainlink.channel.hint"));
        // Never show the webhook on screen: it works like a password.
        box.setFormatter((text, start) -> FormattedCharSequence.forward("•".repeat(text.length()), Style.EMPTY));
        addRenderableWidget(box);
        setInitialFocus(box);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        hits.clear();
        Ore.background(g, width, height);
        int w = Math.min(360, width - 20), h = 150, x = (width - w) / 2, y = height / 2 - 80;
        Ore.panel(g, x, y, w, h);
        Ore.chainIcon(g, x + 8, y + 8);
        g.drawString(font, title.copy().withStyle(net.minecraft.ChatFormatting.UNDERLINE), x + 32, y + 13, Ore.WHITE, false);
        int ty = y + 32;
        for (var line : font.split(Component.translatable("chainlink.channel.why"), w - 16)) {
            g.drawString(font, line, x + 8, ty, Ore.MUTED, false);
            ty += 10;
        }
        Optional<Webhook> current = ChannelPost.webhook();
        Component now = current.isPresent()
                ? Component.translatable("chainlink.channel.current", current.get().label())
                : Component.translatable("chainlink.channel.none");
        g.drawString(font, now, x + 8, height / 2 - 16, Ore.WHITE, false);
        super.render(g, mx, my, pt);

        int by = y + h - 26;
        button(g, mx, my, x + w - 78, by, 70, 18, Component.translatable("chainlink.channel.save"), Ore.Style.GREEN,
                !box.getValue().isBlank(), this::save);
        button(g, mx, my, x + w - 78 - 74, by, 70, 18, Component.translatable("gui.done"), Ore.Style.LIGHT, true, this::onClose);
        button(g, mx, my, x + 8, by, 70, 18, Component.translatable("chainlink.channel.remove"), Ore.Style.DARK,
                current.isPresent(), () -> {
                    ChannelPost.forget();
                    status = Component.translatable("chainlink.channel.removed");
                });
        if (!status.getString().isEmpty()) {
            g.drawString(font, Ore.fit(font, status.getString(), w - 16), x + 8, by - 12, Ore.AMBER, false);
        }
    }

    private void save() {
        Optional<Webhook> hook = Webhook.parse(box.getValue());
        if (hook.isEmpty()) {
            status = Component.translatable("chainlink.channel.invalid");
            return;
        }
        boolean ok = ChannelPost.save(hook.get());
        box.setValue("");
        status = Component.translatable(ok ? "chainlink.channel.saved" : "chainlink.channel.save_failed");
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, int h, Component label, Ore.Style style,
                        boolean enabled, Runnable action) {
        Ore.button(g, font, x, y, w, h, label, style, enabled && Ore.inside(mx, my, x, y, w, h), enabled);
        if (enabled) hits.add(new Hit(x, y, w, h, action));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            for (Hit hit : List.copyOf(hits)) {
                if (Ore.inside(mx, my, hit.x(), hit.y(), hit.w(), hit.h())) {
                    minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    hit.action().run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if ((key == 257 || key == 335) && box.isFocused()) {
            save();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // drawn in render()
    }

    @Override
    public void onClose() {
        box.setValue("");
        minecraft.setScreen(parent);
    }
}
