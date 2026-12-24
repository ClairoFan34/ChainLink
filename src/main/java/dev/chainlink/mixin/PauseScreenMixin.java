package dev.chainlink.mixin;

import dev.chainlink.ui.UpdatingCopiesScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Save and Quit first updates friends' copies of a shared world, if friends who keep one are playing. */
@Mixin(PauseScreen.class)
public abstract class PauseScreenMixin {
    @Unique
    private boolean chainlink$leaving;

    @Shadow
    private void onDisconnect() {}

    @Inject(method = "onDisconnect", at = @At("HEAD"), cancellable = true)
    private void chainlink$updateCopiesFirst(CallbackInfo ci) {
        if (chainlink$leaving) return;
        ci.cancel();
        UpdatingCopiesScreen.beforeLeaving((Screen) (Object) this, true, () -> {
            chainlink$leaving = true;
            onDisconnect();
        });
    }
}
