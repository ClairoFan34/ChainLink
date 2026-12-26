package dev.chainlink.ui;

import dev.chainlink.shared.SharedWorld;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Shown when the host leaves a shared world while friends who keep a copy are in it: brings their copies up to date,
 * then leaves by itself. The host can leave without waiting, or go back to playing.
 */
public final class UpdatingCopiesScreen extends Screen {
    private static final int DONE_TICKS = 20;
    private final Screen parent;
    private final boolean closing;
    private final Runnable leave;
    private int doneFor;
    private boolean left;

    private UpdatingCopiesScreen(Screen parent, boolean closing, Runnable leave) {
        super(Component.translatable("chainlink.leaving.title"));
        this.parent = parent;
        this.closing = closing;
        this.leave = leave;
    }

    /**
     * Runs {@code leave}, after updating friends' copies when there are any to update. Client thread.
     *
     * @param closing the world closes, rather than going on without friends
     */
    public static void beforeLeaving(Screen parent, boolean closing, Runnable leave) {
        if (!SharedWorld.startLeaving()) {
            leave.run();
            return;
        }
        Minecraft.getInstance().setScreen(new UpdatingCopiesScreen(parent, closing, leave));
    }

    @Override
    protected void init() {
        int y = height - 50;
        addRenderableWidget(Button.builder(Component.translatable("chainlink.leaving.now"), b -> leave())
                .bounds(width / 2 - 154, y, 150, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chainlink.leaving.stay"), b -> onClose())
                .bounds(width / 2 + 4, y, 150, 20).build());
    }

    @Override
    public void tick() {
        SharedWorld.Leaving state = SharedWorld.leaving();
        doneFor = state == null || state.done() ? doneFor + 1 : 0;
        if (doneFor >= DONE_TICKS) leave();
    }

    private void leave() {
        if (left) return;
        left = true;
        SharedWorld.stopLeaving(!closing);
        leave.run();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        super.render(g, mx, my, partialTick);
        int w = Math.min(340, width - 20), x = (width - w) / 2, y = 24;
        g.drawCenteredString(font, title.copy().withStyle(ChatFormatting.BOLD), width / 2, y, Ore.WHITE);
        y += 18;
        SharedWorld.Leaving state = SharedWorld.leaving();
        Component about = Component.translatable(state != null && state.failed()
                ? "chainlink.leaving.failed" : "chainlink.leaving.about");
        for (var line : font.split(about, w)) {
            g.drawString(font, line, x, y, Ore.WHITE, false);
            y += 10;
        }
        y += 8;
        if (state == null || state.failed()) return;
        if (state.saving()) {
            g.drawString(font, Component.translatable("chainlink.leaving.saving"), x, y, Ore.WHITE, false);
            return;
        }
        int bottom = height - 60;
        for (SharedWorld.Friend f : state.friends()) {
            if (y + 20 > bottom) break;
            Component percent = f.done() ? Component.translatable("chainlink.shared.state.done")
                    : Component.literal(f.percent() + "%");
            int pw = font.width(percent);
            g.drawString(font, Ore.fit(font, f.name(), w - pw - 8), x, y, Ore.WHITE, false);
            g.drawString(font, percent, x + w - pw, y, Ore.WHITE, false);
            g.fill(x, y + 11, x + w, y + 14, Ore.ROW_LINE);
            g.fill(x, y + 11, x + w * (f.done() ? 100 : f.percent()) / 100, y + 14, Ore.GREEN);
            y += 20;
        }
    }

    /** Back to playing. What was already sent is kept. */
    @Override
    public void onClose() {
        SharedWorld.stopLeaving(true);
        minecraft.setScreen(parent);
    }
}
