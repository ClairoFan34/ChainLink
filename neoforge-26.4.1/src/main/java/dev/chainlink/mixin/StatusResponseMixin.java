package dev.chainlink.mixin;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.chainlink.mods.LocalMods;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Adds the mods friends need to the answer an open world gives to the server list, so a friend's Chain Link can
 * compare them before joining. If this fails to apply, friends join without the check.
 */
@Mixin(ClientboundStatusResponsePacket.class)
public abstract class StatusResponseMixin {
    @ModifyExpressionValue(method = "<clinit>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/codec/ByteBufCodecs;lenientJson(I)Lnet/minecraft/network/codec/StreamCodec;"))
    private static StreamCodec<ByteBuf, JsonElement> chainlink$addMods(StreamCodec<ByteBuf, JsonElement> codec) {
        return StreamCodec.of((buf, status) -> codec.encode(buf, chainlink$withMods(status)), codec);
    }

    @Unique
    private static JsonElement chainlink$withMods(JsonElement status) {
        String text = new GsonBuilder().disableHtmlEscaping().create().toJson(status), with = LocalMods.addTo(null, text);
        return with == null || with.equals(text) ? status : JsonParser.parseString(with);
    }
}
