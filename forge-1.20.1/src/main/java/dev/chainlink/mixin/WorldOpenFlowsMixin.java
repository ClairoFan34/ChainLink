package dev.chainlink.mixin;

import dev.chainlink.ui.SyncGateScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Before a world that is kept in Google Drive opens, checks for a newer version there. */
@Mixin(WorldOpenFlows.class)
public abstract class WorldOpenFlowsMixin {
    @Inject(method = "loadLevel", at = @At("HEAD"), cancellable = true)
    private void chainlink$newestVersionFirst(Screen last, String folder, CallbackInfo ci) {
        if (SyncGateScreen.stop(folder, () -> Minecraft.getInstance().setScreen(last),
                () -> ((WorldOpenFlows) (Object) this).loadLevel(last, folder))) ci.cancel();
    }
}
