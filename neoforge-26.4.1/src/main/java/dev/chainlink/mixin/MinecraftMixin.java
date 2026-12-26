package dev.chainlink.mixin;

import dev.chainlink.ui.UpdatingCopiesScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Save and Quit first updates friends' copies of a shared world, if friends who keep one are playing. */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Unique
    private boolean chainlink$leaving;

    @Inject(method = "disconnectFromWorld", at = @At("HEAD"), cancellable = true)
    private void chainlink$updateCopiesFirst(Component reason, CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        Screen from = mc.gui.screen();
        if (chainlink$leaving || !(from instanceof PauseScreen)) return;
        ci.cancel();
        UpdatingCopiesScreen.beforeLeaving(from, true, () -> {
            chainlink$leaving = true;
            try {
                mc.disconnectFromWorld(reason);
            } finally {
                chainlink$leaving = false;
            }
        });
    }
}
