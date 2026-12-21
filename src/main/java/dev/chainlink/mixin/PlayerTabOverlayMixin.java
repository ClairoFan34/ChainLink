package dev.chainlink.mixin;

import dev.chainlink.ui.Nicknames;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The player list (Tab) shows Discord friends' nicknames, like their nametags. See {@link Nicknames}. */
@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabOverlayMixin {
    @Inject(method = "getNameForDisplay", at = @At("RETURN"), cancellable = true, require = 0)
    private void chainlink$nickname(PlayerInfo info, CallbackInfoReturnable<Component> cir) {
        try {
            Nicknames.replace(cir.getReturnValue(), info.getProfile().getName()).ifPresent(cir::setReturnValue);
        } catch (Throwable ignored) {
            // leave the name as it was
        }
    }
}
