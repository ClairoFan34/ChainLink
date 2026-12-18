package dev.chainlink.mixin;

import dev.chainlink.ChainLinkClient;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes chat lines (never changes or cancels them) so the e4mc bridge can spot e4mc's address. */
@Mixin(ChatComponent.class)
public abstract class ChatComponentMixin {
    @Inject(method = "addMessage(Lnet/minecraft/network/chat/Component;)V", at = @At("HEAD"), require = 0)
    private void chainlink$observe(Component message, CallbackInfo ci) {
        ChainLinkClient.onChatLine(message);
    }
}
