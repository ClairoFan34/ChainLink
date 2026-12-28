package dev.chainlink.ui;

import dev.chainlink.sync.WorldSync;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** After leaving a synced world: shows it going to Google Drive. It continues in the background when closed. */
public final class SyncUploadScreen extends Screen {
    private final Screen parent;
    private WorldSync.Job job;
    private Button again, leave;

    public SyncUploadScreen(Screen parent, WorldSync.Job job) {
        super(Component.translatable("chainlink.sync.uploading"));
        this.parent = parent;
        this.job = job;
    }

    @Override
    protected void init() {
        int y = height / 2 + 30;
        again = addRenderableWidget(Button.builder(Component.translatable("chainlink.sync.again"), b -> job = job.again())
                .bounds(width / 2 - 154, y, 150, 20).build());
        leave = addRenderableWidget(Button.builder(Component.translatable("chainlink.sync.background"), b -> onClose())
                .bounds(width / 2 + 4, y, 150, 20).build());
        tick();
    }

    @Override
    public void tick() {
        if (job.finished() && job.problem() == null) {
            onClose();
            return;
        }
        again.active = job.problem() != null && job.problem() != WorldSync.Problem.CHOOSE && job.problem() != WorldSync.Problem.FRIEND_FIRST;
        again.setMessage(Component.translatable(job.uploadsAgain() ? "chainlink.sync.upload_again" : "chainlink.sync.again"));
        leave.setMessage(Component.translatable(job.problem() != null ? "gui.done" : "chainlink.sync.background"));
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        super.render(g, mx, my, partialTick);
        int w = Math.min(300, width - 20), x = (width - w) / 2, y = height / 2 - 50;
        g.drawCenteredString(font, title.copy().withStyle(ChatFormatting.BOLD), width / 2, y, Ore.WHITE);
        y += 18;
        Component text = job.problem() != null ? job.problem().text() : Component.translatable("chainlink.sync.uploading.about");
        for (var line : font.split(text, w)) {
            g.drawString(font, line, x, y, Ore.WHITE, false);
            y += 10;
        }
        if (job.problem() == null) bar(g, x, y + 8, w, job.percent());
    }

    static void bar(GuiGraphics g, int x, int y, int w, int percent) {
        g.fill(x, y, x + w, y + 4, Ore.ROW_LINE);
        g.fill(x, y, x + w * percent / 100, y + 4, Ore.GREEN);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
