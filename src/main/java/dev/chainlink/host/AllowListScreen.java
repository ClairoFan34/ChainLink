package dev.chainlink.host;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** "Who can join": the whitelist of the world you're hosting (each world keeps its own, see WorldAllowLists). Add by Minecraft name, remove with one click. */
public final class AllowListScreen extends Screen {
    private static final int ROW = 22;
    private final Screen parent;
    private EditBox nameBox;
    private Component status = Component.empty();
    private int scroll;
    private boolean busy;

    public AllowListScreen(Screen parent) {
        super(Component.translatable("chainlink.allow.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        String typed = nameBox == null ? "" : nameBox.getValue();
        int left = width / 2 - 150;
        nameBox = new EditBox(font, left, 34, 196, 20, Component.translatable("chainlink.allow.name"));
        nameBox.setMaxLength(16);
        nameBox.setHint(Component.translatable("chainlink.allow.hint"));
        nameBox.setValue(typed);
        addRenderableWidget(nameBox);
        addRenderableWidget(Button.builder(Component.translatable("chainlink.allow.add"), b -> add())
                .bounds(left + 200, 34, 100, 20).build());

        List<HostSafety.Allowed> rows = HostSafety.allowed();
        int maxRows = Math.max(1, (height - 64 - 70) / ROW);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, rows.size() - maxRows)));
        var hostProfile = Minecraft.getInstance().getGameProfile();
        int y = 64;
        for (int i = scroll; i < Math.min(rows.size(), scroll + maxRows); i++, y += ROW) {
            HostSafety.Allowed a = rows.get(i);
            boolean isHost = hostProfile != null && a.id().equals(hostProfile.getId());
            Button remove = Button.builder(Component.translatable(isHost ? "chainlink.allow.you" : "chainlink.allow.remove"), b -> {
                        HostSafety.remove(a.id());
                        status = Component.translatable("chainlink.allow.removed", a.name());
                        Minecraft.getInstance().tell(this::rebuildWidgets); // after the server thread has run
                    })
                    .bounds(left + 200, y, 100, 20).build();
            remove.active = !isHost;
            addRenderableWidget(remove);
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(width / 2 - 100, height - 28, 200, 20).build());
        setInitialFocus(nameBox);
    }

    private void add() {
        if (busy) return;
        String name = nameBox.getValue();
        busy = true;
        status = Component.translatable("chainlink.allow.looking", name);
        HostSafety.allow(name).thenAccept(result -> Minecraft.getInstance().execute(() -> {
            busy = false;
            status = Component.translatable("chainlink.allow.result." + result.name().toLowerCase(java.util.Locale.ROOT), name);
            if (result == HostSafety.AddResult.ADDED) nameBox.setValue("");
            rebuildWidgets();
        }));
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if ((key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) && nameBox.isFocused()) { // Enter
            add();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        scroll = Math.max(0, scroll - (int) Math.signum(dy));
        rebuildWidgets();
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 10, 0xFFFFFFFF);
        String world = HostSafety.server().map(srv -> srv.getWorldData().getLevelName()).orElseGet(() -> Component.translatable("chainlink.host.your_world").getString());
        g.drawCenteredString(font, Component.translatable("chainlink.allow.subtitle", world), width / 2, 22, 0xFFAAAAAA);
        List<HostSafety.Allowed> rows = HostSafety.allowed();
        int left = width / 2 - 150;
        int maxRows = Math.max(1, (height - 64 - 70) / ROW);
        int y = 64;
        if (rows.isEmpty()) g.drawString(font, Component.translatable("chainlink.allow.empty"), left, y + 6, 0xFF888888);
        for (int i = scroll; i < Math.min(rows.size(), scroll + maxRows); i++, y += ROW) {
            g.drawString(font, rows.get(i).name(), left + 4, y + 6, 0xFFFFFFFF);
        }
        g.drawCenteredString(font, status, width / 2, height - 44, 0xFFFFFF55);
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
