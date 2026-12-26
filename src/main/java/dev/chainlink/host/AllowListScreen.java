package dev.chainlink.host;

import com.mojang.blaze3d.platform.InputConstants;
import dev.chainlink.ui.Hit;
import dev.chainlink.ui.Ore;
import dev.chainlink.ui.Scroller;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** "Who can join": the whitelist of the world you're hosting (each world keeps its own, see WorldAllowLists). Add by Minecraft name, remove with one click. */
public final class AllowListScreen extends Screen {
    private static final int ROW = 22;
    private final Screen parent;
    private EditBox nameBox;
    private Component status = Component.empty();
    private final Scroller list = new Scroller();
    private final List<Hit> hits = new ArrayList<>();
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
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        return list.drag(my) || super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        list.release();
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        list.wheel(dy);
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (list.click(mx, my)) return true;
            for (Hit hit : List.copyOf(hits)) {
                if (!Ore.inside(mx, my, hit.x(), hit.y(), hit.w(), hit.h())) continue;
                minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                        net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                hit.action().run();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 10, 0xFFFFFFFF);
        String world = HostSafety.server().map(srv -> srv.getWorldData().getLevelName()).orElseGet(() -> Component.translatable("chainlink.host.your_world").getString());
        g.drawCenteredString(font, Component.translatable("chainlink.allow.subtitle", world), width / 2, 22, 0xFFAAAAAA);
        List<HostSafety.Allowed> rows = HostSafety.allowed();
        int left = width / 2 - 150, top = 64, view = Math.max(ROW, height - top - 52);
        hits.clear();
        if (rows.isEmpty()) g.drawString(font, Component.translatable("chainlink.allow.empty"), left, top + 6, 0xFF888888);
        int y = top - list.begin(g, hits, left, top, 300, view, rows.size() * ROW);
        int over = list.mouseY(mouseX, mouseY);
        var hostProfile = Minecraft.getInstance().getGameProfile();
        for (HostSafety.Allowed a : rows) {
            if (y + ROW > top && y < top + view) {
                boolean isHost = hostProfile != null && a.id().equals(hostProfile.getId());
                g.drawString(font, a.name(), left + 4, y + 6, 0xFFFFFFFF);
                Ore.button(g, font, left + 200, y, 100, 20, Component.translatable(isHost ? "chainlink.allow.you" : "chainlink.allow.remove"),
                        Ore.Style.DARK, !isHost && Ore.inside(mouseX, over, left + 200, y, 100, 20), !isHost);
                if (!isHost) hits.add(new Hit(left + 200, y, 100, 20, () -> {
                    HostSafety.remove(a.id());
                    status = Component.translatable("chainlink.allow.removed", a.name());
                }));
            }
            y += ROW;
        }
        list.end(g, hits, left + 303, mouseX, mouseY);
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
