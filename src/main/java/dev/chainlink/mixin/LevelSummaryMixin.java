package dev.chainlink.mixin;

import dev.chainlink.ui.LastPlayedText;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Shared worlds in the Singleplayer list say who played them last, and when. */
@Mixin(LevelSummary.class)
public abstract class LevelSummaryMixin {
    @Inject(method = "getInfo", at = @At("RETURN"), cancellable = true)
    private void chainlink$lastPlayedBy(CallbackInfoReturnable<Component> cir) {
        LastPlayedText.inList(((LevelSummary) (Object) this).getLevelId()).ifPresent(cir::setReturnValue);
    }
}
