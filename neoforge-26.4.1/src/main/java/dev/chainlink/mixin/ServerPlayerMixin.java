package dev.chainlink.mixin;

import dev.chainlink.compat.GuestAccess;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Friends who join start in the game mode picked in Open to friends. */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
    @Inject(method = "calculateGameModeForNewPlayer", at = @At("HEAD"), cancellable = true)
    private void chainlink$guestMode(GameType saved, CallbackInfoReturnable<GameType> cir) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        var server = player.level().getServer();
        GameType mode = GuestAccess.mode(server);
        if (mode != null && !GuestAccess.isHost(server, player.nameAndId())) cir.setReturnValue(mode);
    }
}
