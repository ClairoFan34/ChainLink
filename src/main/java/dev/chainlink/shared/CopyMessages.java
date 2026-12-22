package dev.chainlink.shared;

import dev.chainlink.ChainLinkMod;
import dev.chainlink.core.world.WorldStore;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * What two Chain Links say to each other, over the Minecraft connection the friend already has, to copy a shared
 * world. All of it is optional, so players without Chain Link join as before.
 */
public final class CopyMessages {
    private static final int CHECKSUM = 64, NAME = 64, VERSION = 20_000;

    private CopyMessages() {}

    /** Host to member: this is my newest copy. Sizes and names are checked by the receiver. */
    public record Offer(String world, String version, String listId, long listSize, long bytes) implements CustomPacketPayload {
        public static final Type<Offer> TYPE = named("copy_offer");
        static final StreamCodec<RegistryFriendlyByteBuf, Offer> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(NAME), Offer::world, ByteBufCodecs.stringUtf8(VERSION), Offer::version,
                ByteBufCodecs.stringUtf8(CHECKSUM), Offer::listId, ByteBufCodecs.VAR_LONG, Offer::listSize,
                ByteBufCodecs.VAR_LONG, Offer::bytes, Offer::new);

        @Override
        public Type<Offer> type() {
            return TYPE;
        }
    }

    /** Member to host: send me the piece of this file that starts here. */
    public record Ask(String sha256, long offset) implements CustomPacketPayload {
        public static final Type<Ask> TYPE = named("copy_ask");
        static final StreamCodec<RegistryFriendlyByteBuf, Ask> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(CHECKSUM), Ask::sha256, ByteBufCodecs.VAR_LONG, Ask::offset, Ask::new);

        @Override
        public Type<Ask> type() {
            return TYPE;
        }
    }

    /** Host to member: that piece. */
    public record Piece(String sha256, long offset, byte[] bytes) implements CustomPacketPayload {
        public static final Type<Piece> TYPE = named("copy_piece");
        static final StreamCodec<RegistryFriendlyByteBuf, Piece> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(CHECKSUM), Piece::sha256, ByteBufCodecs.VAR_LONG, Piece::offset,
                ByteBufCodecs.byteArray(WorldStore.PIECE), Piece::bytes, Piece::new);

        @Override
        public Type<Piece> type() {
            return TYPE;
        }
    }

    public enum State { ASKED, DECLINED, COPYING, DONE, FAILED }

    /** Member to host: how far my copy is, to show on the host's screen. */
    public record Progress(State state, int percent) implements CustomPacketPayload {
        public static final Type<Progress> TYPE = named("copy_progress");
        static final StreamCodec<RegistryFriendlyByteBuf, Progress> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, p -> p.state().ordinal(), ByteBufCodecs.VAR_INT, Progress::percent,
                (state, percent) -> new Progress(State.values()[Math.floorMod(state, State.values().length)],
                        Math.clamp(percent, 0, 100)));

        @Override
        public Type<Progress> type() {
            return TYPE;
        }
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> named(String name) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ChainLinkMod.MOD_ID, name));
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1").optional();
        r.playToClient(Offer.TYPE, Offer.CODEC, (m, ctx) -> WorldCopies.onOffer(m));
        r.playToClient(Piece.TYPE, Piece.CODEC, (m, ctx) -> WorldCopies.onPiece(m));
        r.playToServer(Ask.TYPE, Ask.CODEC, (m, ctx) -> SharedWorld.onAsk((ServerPlayer) ctx.player(), m));
        r.playToServer(Progress.TYPE, Progress.CODEC, (m, ctx) -> SharedWorld.onProgress((ServerPlayer) ctx.player(), m));
    }
}
