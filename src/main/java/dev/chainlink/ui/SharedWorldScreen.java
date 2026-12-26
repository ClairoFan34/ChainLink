package dev.chainlink.ui;

import dev.chainlink.core.settings.Settings;
import dev.chainlink.host.HostSafety;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.CopyMessages.Progress;
import dev.chainlink.shared.SharedWorld;
import dev.chainlink.sync.GoogleAccount;
import dev.chainlink.sync.SharedCloud;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** For the host: share this world, and pick which allowed friends get a copy of it on their computer. */
public final class SharedWorldScreen extends Screen {
    private static final int ROW = 24, PAD = 8;
    private final Screen parent;
    private final List<Hit> hits = new ArrayList<>();
    private final Scroller list = new Scroller();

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
            cy = duringPlay(g, mx, my, ix, cy, iw) + 6;
            friends(g, mx, my, ix, cy, iw, y + h - footer - cy);
        }
        Optional<UUID> world = on && GoogleAccount.available() ? SharedWorld.world() : Optional.empty();
        if (world.isPresent()) {
            Component label = Component.translatable(SharedCloud.link(world.get()).isPresent() ? "chainlink.cloud.button.on" : "chainlink.cloud.button");
            button(g, mx, my, ix, y + h - footer + 6, Math.min(iw - 88, font.width(label) + 16), label,
                    () -> minecraft.setScreen(new SharedDriveScreen(this, world.get())));
        }
        button(g, mx, my, ix + iw - 80, y + h - footer + 6, 80, Component.translatable("gui.done"), this::onClose);
    }

    /** Updating friends' copies every few minutes. Returns where it ends. */
    private int duringPlay(GuiGraphics g, int mx, int my, int x, int y, int w) {
        int minutes = ChainLinkSettings.get().copyMinutes();
        Component value = minutes == 0 ? Component.translatable("options.off")
                : Component.translatable("chainlink.shared.during.every", minutes);
        int bw = Math.max(60, font.width(value) + 14), textW = w - bw - 8, ty = y;
        for (var line : font.split(Component.translatable("chainlink.shared.during"), textW)) {
            g.drawString(font, line, x, ty, Ore.WHITE, false);
            ty += 10;
        }
        for (var line : font.split(Component.translatable("chainlink.shared.during.about"), textW)) {
            g.drawString(font, line, x, ty, Ore.MUTED, false);
            ty += 10;
        }
        button(g, mx, my, x + w - bw, y, bw, value, () -> {
            List<Integer> all = Settings.COPY_MINUTES;
            ChainLinkSettings.set(ChainLinkSettings.get().withCopyMinutes(all.get((all.indexOf(minutes) + 1) % all.size())));
        });
        return Math.max(ty, y + 18);
    }

    private void friends(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        UUID host = minecraft.getGameProfile().getId();
        List<HostSafety.Allowed> friends = HostSafety.allowed().stream().filter(a -> !a.id().equals(host)).toList();
        Ore.box(g, x, y, w, h, Ore.ROW_LINE);
        if (friends.isEmpty()) {
            g.drawString(font, Ore.fit(font, Component.translatable("chainlink.shared.nobody").getString(), w - 12),
                    x + 6, y + 8, Ore.MUTED, false);
        }
        int top = y + 2, view = h - 4, content = friends.size() * ROW, barX = x + w - 4;
        if (content > view) w -= Scroller.ROOM;
        int ry = top - list.begin(g, hits, x, top, w, view, content);
        my = list.mouseY(mx, my);
        for (int i = 0; i < friends.size(); i++, ry += ROW) {
            if (ry + ROW <= top || ry >= top + view) continue;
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
            int nameW = w - Ore.CHECK - stateW - 56;
            g.drawString(font, state, x + w - Ore.CHECK - 16 - stateW, ry + 7, Ore.MUTED, false);
            Ore.checkbox(g, font, x + w - Ore.CHECK - 8, ry + 5, member);
            if (SharedWorld.canHandOver(a.id())) {
                Component label = Component.translatable("chainlink.handover.button");
                int bw = font.width(label) + 12;
                button(g, mx, my, x + w - Ore.CHECK - 24 - stateW - bw, ry + 2, bw, label, () -> confirmHandOver(a));
                nameW -= bw + 8;
            }
            hits.add(new Hit(x, ry, w, ROW, () -> SharedWorld.setMember(a.id(), a.name(), !member)));
            g.drawString(font, Ore.fit(font, a.name(), nameW), x + 28, ry + 7, Ore.WHITE, false);
        }
        list.end(g, hits, barX, mx, my);
    }

    private void confirmHandOver(HostSafety.Allowed friend) {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) SharedWorld.startHandOver(friend.id(), friend.name());
            minecraft.setScreen(yes ? new HandOverScreen(this, friend.name()) : this);
        }, Component.translatable("chainlink.handover.confirm.title", friend.name()),
                Component.translatable("chainlink.handover.confirm.body", friend.name())));
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, Runnable action) {
        Ore.button(g, font, x, y, w, 18, label, Ore.Style.LIGHT, Ore.inside(mx, my, x, y, w, 18), true);
        hits.add(new Hit(x, y, w, 18, action));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (list.click(mx, my)) return true;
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
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // drawn in render()
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
