package dev.chainlink.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.chainlink.compat.GuestAccess;
import dev.chainlink.host.HostSafety;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Turns the whitelist on at the very start of opening the world, before the network listener starts.
 * e4mc opens its public tunnel when that listener starts, so nobody can reach the world before the whitelist is on.
 * Also keeps the game mode and commands picked for guests. See {@link GuestAccess}.
 */
@Mixin(IntegratedServer.class)
public abstract class IntegratedServerMixin {
    /** Every way to open the world ends up here: Open to friends, the world options and /publish. */
    @Inject(method = "publishServer(Lnet/minecraft/server/MinecraftServer$MultiplayerScope;I)Z", at = @At("HEAD"))
    private void chainlink$whitelistFirst(CallbackInfoReturnable<Boolean> cir) {
        HostSafety.beforePublish((IntegratedServer) (Object) this);
    }

    @Inject(method = "getProfilePermissions", at = @At("HEAD"), cancellable = true)
    private void chainlink$commands(NameAndId player, CallbackInfoReturnable<LevelBasedPermissionSet> cir) {
        IntegratedServer server = (IntegratedServer) (Object) this;
        if (!GuestAccess.commandsAllowed(server)) return;
        cir.setReturnValue(GuestAccess.isHost(server, player) ? LevelBasedPermissionSet.OWNER : LevelBasedPermissionSet.GAMEMASTER);
    }

    @WrapOperation(method = "updateGameModeBasedOnPermission", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;setGameMode(Lnet/minecraft/world/level/GameType;)Z"))
    private boolean chainlink$guestMode(ServerPlayer player, GameType world, Operation<Boolean> set) {
        IntegratedServer server = (IntegratedServer) (Object) this;
        GameType guests = GuestAccess.mode(server);
        if (guests == null) return set.call(player, world);
        return !GuestAccess.isHost(server, player.nameAndId()) && set.call(player, guests);
    }
}
