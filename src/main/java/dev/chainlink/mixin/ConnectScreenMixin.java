package dev.chainlink.mixin;

import dev.chainlink.mods.JoinCheck;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Runs the mod check for friends' worlds joined by address, from Direct Connection or the server list. */
@Mixin(ConnectScreen.class)
public abstract class ConnectScreenMixin {
    @Inject(method = "startConnecting", at = @At("HEAD"), cancellable = true)
    private static void chainlink$checkMods(Screen parent, Minecraft mc, ServerAddress address, ServerData data,
                                            boolean quickPlay, TransferState transfer, CallbackInfo ci) {
        if (quickPlay || transfer != null || mc.screen instanceof ConnectScreen) return;
        if (JoinCheck.beforeConnecting(address, data.name,
                () -> ConnectScreen.startConnecting(parent, mc, address, data, false, null))) {
            ci.cancel();
        }
    }
}
