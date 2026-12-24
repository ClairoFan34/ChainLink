package dev.chainlink.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;

/** A toast that is called the way 1.21.1 does it: drawing it also says whether it stays. */
public abstract class NewToast implements Toast {
    private Visibility wanted = Visibility.SHOW;

    /** @param time how long it has been fully visible, in milliseconds */
    public abstract Visibility render(GuiGraphicsExtractor g, ToastManager toasts, long time);

    @Override
    public final Visibility getWantedVisibility() {
        return wanted;
    }

    @Override
    public final void update(ToastManager toasts, long time) {
        // Decided while drawing.
    }

    @Override
    public final void extractRenderState(GuiGraphicsExtractor g, Font font, long time) {
        wanted = render(g, Minecraft.getInstance().gui.toastManager(), time);
    }
}
