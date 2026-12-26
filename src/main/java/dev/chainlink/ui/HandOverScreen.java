package dev.chainlink.ui;

import dev.chainlink.shared.HostSwitch;
import dev.chainlink.shared.SharedWorld;
import dev.chainlink.shared.SharedWorld.HandOver;
import dev.chainlink.shared.SharedWorld.Phase;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/** For the host, while the shared world goes to a friend's computer. Leaves the world once the friend has everything. */
public final class HandOverScreen extends AskScreen {
    private final Screen parent;
    private String shown = "";

    public HandOverScreen(Screen parent, String name) {
        super(Component.translatable("chainlink.handover.title", name));
        this.parent = parent;
    }

    @Override
    public void tick() {
        HandOver h = SharedWorld.handOver();
        if (h == null) {
            minecraft.setScreen(parent);
            return;
        }
        if (h.phase() == Phase.DONE) {
            HostSwitch.letGo(h.name());
            return;
        }
        String key = h.problem() != null ? "chainlink.handover.problem." + h.problem().name().toLowerCase(Locale.ROOT)
                : "chainlink.handover." + h.phase().name().toLowerCase(Locale.ROOT);
        if (key.equals(shown)) return;
        shown = key;
        Component text = Component.translatable(key, h.name());
        if (h.problem() != null) ask(text);
        else show(text);
    }

    @Override
    protected int percent() {
        HandOver h = SharedWorld.handOver();
        return h == null || h.phase() == Phase.ASKING || h.percent() == 0 ? -1 : h.percent();
    }

    @Override
    protected Component closeLabel() {
        return Component.translatable("chainlink.leaving.stay");
    }

    @Override
    public void onClose() {
        SharedWorld.stopHandOver();
        minecraft.setScreen(parent);
    }
}
