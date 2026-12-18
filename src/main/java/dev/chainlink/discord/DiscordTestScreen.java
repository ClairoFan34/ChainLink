package dev.chainlink.discord;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Shows the stage 2 test result. Friend names are drawn on screen only, never written to chat or logs. */
public final class DiscordTestScreen extends Screen {
    private static final int ROWS = 18;
    private int scroll;

    public DiscordTestScreen() {
        super(Component.literal("Chain Link: Discord test"));
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.literal("Sign in / refresh"), b -> DiscordSession.get().start())
                .bounds(width / 2 - 154, height - 28, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                .bounds(width / 2 + 4, height - 28, 150, 20).build());
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        int max = Math.max(0, DiscordSession.get().friends().size() - ROWS);
        scroll = Math.max(0, Math.min(max, scroll - (int) Math.signum(dy)));
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        DiscordSession s = DiscordSession.get();
        g.drawCenteredString(font, title, width / 2, 10, 0xFFFFFF);
        g.drawCenteredString(font, s.phase().name() + ": " + s.detail(), width / 2, 24, 0xAAAAAA);
        if (!s.selfName().isEmpty()) g.drawCenteredString(font, "You: " + s.selfName(), width / 2, 36, 0x55FFFF);

        List<DiscordSession.Friend> friends = s.friends();
        int y = 52;
        for (int i = scroll; i < Math.min(friends.size(), scroll + ROWS) && y < height - 52; i++, y += 11) {
            DiscordSession.Friend f = friends.get(i);
            int color = f.online() ? 0x55FF55 : 0x777777;
            String label = (f.online() ? "● " : "○ ") + f.name() + (f.name().equals(f.username()) ? "" : "  (" + f.username() + ")");
            g.drawString(font, label, width / 2 - 140, y, color);
        }
        if (friends.size() > ROWS) {
            g.drawString(font, (scroll + 1) + "-" + Math.min(friends.size(), scroll + ROWS) + " of " + friends.size()
                    + " (scroll)", width / 2 - 140, height - 40, 0xAAAAAA);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        dev.chainlink.ui.Ore.background(g, width, height);
    }
}
