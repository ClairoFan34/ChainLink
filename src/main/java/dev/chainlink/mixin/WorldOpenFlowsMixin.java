package dev.chainlink.mixin;

import dev.chainlink.ui.SharedGateScreen;
import dev.chainlink.ui.SyncGateScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Before a world that is kept in Google Drive or shared with friends opens, checks for a newer version. */
@Mixin(WorldOpenFlows.class)
public abstract class WorldOpenFlowsMixin {
    @Inject(method = "openWorld", at = @At("HEAD"), cancellable = true)
    private void chainlink$newestVersionFirst(String folder, Runnable onCancel, CallbackInfo ci) {
        Runnable open = () -> ((WorldOpenFlows) (Object) this).openWorld(folder, onCancel);
        if (SharedGateScreen.passing()) return;
        if (SyncGateScreen.stop(folder, onCancel, open) || SharedGateScreen.stop(folder, onCancel, open)) ci.cancel();
    }
}
