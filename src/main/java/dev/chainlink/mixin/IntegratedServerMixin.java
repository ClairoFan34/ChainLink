package dev.chainlink.mixin;

import dev.chainlink.host.HostSafety;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Turns the whitelist on at the very start of "Open to LAN", before the network listener starts.
 * e4mc opens its public tunnel when that listener starts, so nobody can reach the world before the whitelist is on.
 */
@Mixin(IntegratedServer.class)
public abstract class IntegratedServerMixin {
    @Inject(method = "publishServer", at = @At("HEAD"))
    private void chainlink$whitelistFirst(CallbackInfoReturnable<Boolean> cir) {
        HostSafety.beforePublish((IntegratedServer) (Object) this);
    }
}
