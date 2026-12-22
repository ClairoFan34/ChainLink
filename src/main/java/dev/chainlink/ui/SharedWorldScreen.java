package dev.chainlink.ui;

import dev.chainlink.host.HostSafety;
import dev.chainlink.shared.CopyMessages.Progress;
import dev.chainlink.shared.SharedWorld;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** For the host: share this world, and pick which allowed friends get a copy of it on their computer. */
public final class SharedWorldScreen extends Screen {
    private static final int ROW = 24, PAD = 8;
    private final Screen parent;
    private final List<Hit> hits = new ArrayList<>();
    private int scroll;

    private record Hit(int x, int y, int w, int h, Runnable action) {}

    public SharedWorldScreen(Screen parent) {
        super(Component.translatable("chainlink.shared.title"));
        this.parent = parent;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        hits.clear();
        Ore.background(g, width, height);
        int w = Math.min(380, width - 20), x = (width - w) / 2, y = 10, h = height - 20;
        Ore.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - PAD * 2, cy = y + PAD;
        Ore.chainIcon(g, ix, cy);
        g.drawString(font, title.copy().withStyle(ChatFormatting.UNDERLINE), ix + 24, cy + 5, Ore.WHITE, false);
        cy += 24;

        boolean on = SharedWorld.isShared();
        var about = font.split(Component.translatable("chainlink.shared.about"), iw - Ore.CHECK - 24);
        int boxH = Math.max(24, about.size() * 10 + 10);
        Ore.box(g, ix, cy, iw, boxH, Ore.PICK);
        for (int i = 0; i < about.size(); i++) g.drawString(font, about.get(i), ix + 6, cy + 6 + i * 10, Ore.WHITE, false);
        Ore.checkbox(g, font, ix + iw - Ore.CHECK - 8, cy + 6, on);
        hits.add(new Hit(ix, cy, iw, boxH, on ? SharedWorld::turnOff : SharedWorld::turnOn));
        cy += boxH + 6;

        int footer = 30;
        if (on) {
            var trust = font.split(Component.translatable("chainlink.shared.trust"), iw);
            for (var line : trust) {
                g.drawString(font, line, ix, cy, Ore.AMBER, false);
                cy += 10;
            }
            cy += 4;
            friends(g, mx, my, ix, cy, iw, y + h - footer - cy);
        }
        button(g, mx, my, ix + iw - 80, y + h - footer + 6, 80, Component.translatable("gui.done"), this::onClose);
    }

    private void friends(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        UUID host = minecraft.getGameProfile().getId();
        List<HostSafety.Allowed> friends = HostSafety.allowed().stream().filter(a -> !a.id().equals(host)).toList();
        Ore.box(g, x, y, w, h, Ore.ROW_LINE);
        int fit = Math.max(1, (h - 4) / ROW);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, friends.size() - fit)));
        if (friends.isEmpty()) {
            g.drawString(font, Ore.fit(font, Component.translatable("chainlink.shared.nobody").getString(), w - 12),
                    x + 6, y + 8, Ore.MUTED, false);
        }
        int ry = y + 2;
        for (int i = scroll; i < Math.min(friends.size(), scroll + fit); i++, ry += ROW) {
            HostSafety.Allowed a = friends.get(i);
            boolean member = SharedWorld.isMember(a.id());
            Component state = Component.translatable("chainlink.shared.state.none");
            if (member) {
                Progress p = SharedWorld.progress(a.id());
                state = p == null ? Component.translatable("chainlink.shared.state.waiting")
                        : Component.translatable("chainlink.shared.state." + p.state().name().toLowerCase(java.util.Locale.ROOT),
                                p.percent());
            }
            Ore.avatar(g, font, x + 4, ry + 2, 18, a.name(), a.id(), !member);
            int stateW = font.width(state);
            g.drawString(font, Ore.fit(font, a.name(), w - Ore.CHECK - stateW - 56), x + 28, ry + 7, Ore.WHITE, false);
            g.drawString(font, state, x + w - Ore.CHECK - 16 - stateW, ry + 7, Ore.MUTED, false);
            Ore.checkbox(g, font, x + w - Ore.CHECK - 8, ry + 5, member);
            hits.add(new Hit(x, ry, w, ROW, () -> SharedWorld.setMember(a.id(), a.name(), !member)));
        }
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, Runnable action) {
        Ore.button(g, font, x, y, w, 18, label, Ore.Style.LIGHT, Ore.inside(mx, my, x, y, w, 18), true);
        hits.add(new Hit(x, y, w, 18, action));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            for (Hit hit : List.copyOf(hits)) {
                if (!Ore.inside(mx, my, hit.x(), hit.y(), hit.w(), hit.h())) continue;
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                hit.action().run();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        scroll = Math.max(0, scroll - (int) Math.signum(dy));
        return true;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // drawn in render()
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
