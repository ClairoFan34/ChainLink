package dev.chainlink.mixin;

import dev.chainlink.ui.FriendWorldEntries;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Makes "Join Server" (and Enter) join a selected Friends' world row. Optional: if it fails to apply, the row's own Join button still works. */
@Mixin(JoinMultiplayerScreen.class)
public abstract class JoinMultiplayerScreenMixin {
    @Inject(method = "joinSelectedServer", at = @At("HEAD"), cancellable = true)
    private void chainlink$joinFriendWorld(CallbackInfo ci) {
        try {
            if (FriendWorldEntries.joinSelected((Screen) (Object) this)) ci.cancel();
        } catch (Throwable ignored) {
            // fall through to Minecraft's own handling
        }
    }
}
