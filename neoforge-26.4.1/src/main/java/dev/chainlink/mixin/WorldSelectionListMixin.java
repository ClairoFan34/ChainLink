package dev.chainlink.mixin;

import dev.chainlink.ui.SharedWorldEntries;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Without any worlds, Singleplayer goes straight to creating one. Not when a friend's shared world can be in the list. */
@Mixin(WorldSelectionList.class)
public abstract class WorldSelectionListMixin {
    @Shadow
    private List<LevelSummary> currentlyDisplayedLevels;

    @Redirect(method = "handleNewLevels", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/gui/screens/worldselection/CreateWorldScreen;openFresh(Lnet/minecraft/client/Minecraft;Ljava/lang/Runnable;)V"))
    private void chainlink$orSharedWorlds(Minecraft mc, Runnable onClose) {
        SharedWorldEntries.withoutWorlds(() -> CreateWorldScreen.openFresh(mc, onClose));
    }

    /** Minecraft expects to have left the screen by now, and would ask again on every frame. */
    @Inject(method = "handleNewLevels", at = @At("TAIL"))
    private void chainlink$askOnce(List<LevelSummary> levels, CallbackInfo ci) {
        if (levels != null && levels.isEmpty() && currentlyDisplayedLevels != levels) {
            currentlyDisplayedLevels = levels;
            ((WorldSelectionList) (Object) this).clearEntries();
        }
    }
}
