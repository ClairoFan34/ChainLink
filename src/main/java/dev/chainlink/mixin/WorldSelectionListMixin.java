package dev.chainlink.mixin;

import dev.chainlink.ui.SharedWorldEntries;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Without any worlds, Singleplayer goes straight to creating one. Not when a friend's shared world can be in the list. */
@Mixin(WorldSelectionList.class)
public abstract class WorldSelectionListMixin {
    @Redirect(method = "loadLevels", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/gui/screens/worldselection/CreateWorldScreen;openFresh(Lnet/minecraft/client/Minecraft;Lnet/minecraft/client/gui/screens/Screen;)V"))
    private void chainlink$orSharedWorlds(Minecraft mc, Screen last) {
        SharedWorldEntries.withoutWorlds(() -> CreateWorldScreen.openFresh(mc, last));
    }
}
