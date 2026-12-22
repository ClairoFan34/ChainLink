package dev.chainlink.mixin;

import dev.chainlink.mods.LocalMods;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.network.protocol.status.ServerboundStatusRequestPacket;
import net.minecraft.server.network.ServerStatusPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds the mods friends need to the answer an open world gives to the server list, so a friend's Chain Link can
 * compare them before joining. If this fails to apply, friends join without the check.
 */
@Mixin(ServerStatusPacketListenerImpl.class)
public abstract class ServerStatusPacketListenerImplMixin {
    @Shadow @Final private ServerStatus status;
    /** NeoForge sends this text instead of {@link #status} when it's set. */
    @Shadow(remap = false) @Final @Mutable private String statusCache;

    @Inject(method = "handleStatusRequest", at = @At("HEAD"))
    private void chainlink$addMods(ServerboundStatusRequestPacket packet, CallbackInfo ci) {
        statusCache = LocalMods.addTo(status, statusCache);
    }
}
