package dev.chainlink.shared;

import dev.chainlink.ChainLinkMod;
import dev.chainlink.core.world.WorldStore;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.UUID;

/**
 * What two Chain Links say to each other, over the Minecraft connection the friend already has, to copy a shared
 * world. All of it is optional, so players without Chain Link join as before.
 */
public final class CopyMessages {
    private static final int CHECKSUM = 64, NAME = 64, VERSION = 20_000, FILE = 200, ADDRESS = 254;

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

    /**
     * Host to everyone: this is a shared world.
     *
     * @param mayHost this player may keep a copy and host it. False as well once the world isn't shared any more
     */
    public record InWorld(UUID world, String name, String host, boolean mayHost) implements CustomPacketPayload {
        public static final Type<InWorld> TYPE = named("in_world");
        static final StreamCodec<RegistryFriendlyByteBuf, InWorld> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, InWorld::world, ByteBufCodecs.stringUtf8(NAME), InWorld::name,
                ByteBufCodecs.stringUtf8(NAME), InWorld::host, ByteBufCodecs.BOOL, InWorld::mayHost, InWorld::new);

        @Override
        public Type<InWorld> type() {
            return TYPE;
        }
    }

    /** Host to member: do you want to host now? */
    public record HostAsk(UUID world) implements CustomPacketPayload {
        public static final Type<HostAsk> TYPE = named("host_ask");
        static final StreamCodec<RegistryFriendlyByteBuf, HostAsk> CODEC =
                StreamCodec.composite(UUIDUtil.STREAM_CODEC, HostAsk::world, HostAsk::new);

        @Override
        public Type<HostAsk> type() {
            return TYPE;
        }
    }

    /** Member to host: the answer. */
    public record HostAnswer(boolean yes) implements CustomPacketPayload {
        public static final Type<HostAnswer> TYPE = named("host_answer");
        static final StreamCodec<RegistryFriendlyByteBuf, HostAnswer> CODEC =
                StreamCodec.composite(ByteBufCodecs.BOOL, HostAnswer::yes, HostAnswer::new);

        @Override
        public Type<HostAnswer> type() {
            return TYPE;
        }
    }

    /**
     * Host to everyone: the world is moving to another member's computer.
     *
     * @param to  the new host's name
     * @param you this player is the new host, and has the newest copy
     */
    public record Moving(UUID world, String to, boolean you) implements CustomPacketPayload {
        public static final Type<Moving> TYPE = named("moving");
        static final StreamCodec<RegistryFriendlyByteBuf, Moving> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Moving::world, ByteBufCodecs.stringUtf8(NAME), Moving::to,
                ByteBufCodecs.BOOL, Moving::you, Moving::new);

        @Override
        public Type<Moving> type() {
            return TYPE;
        }
    }

    /**
     * Host to member: this world is in a friend's Google Drive too.
     *
     * @param file   its id there, which is no use to anyone it isn't shared with
     * @param keeper Minecraft name of the friend whose Drive it is
     */
    public record InDrive(UUID world, String file, String keeper) implements CustomPacketPayload {
        public static final Type<InDrive> TYPE = named("in_drive");
        static final StreamCodec<RegistryFriendlyByteBuf, InDrive> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, InDrive::world, ByteBufCodecs.stringUtf8(FILE), InDrive::file,
                ByteBufCodecs.stringUtf8(NAME), InDrive::keeper, InDrive::new);

        @Override
        public Type<InDrive> type() {
            return TYPE;
        }
    }

    /** Member to host: share the file with this Google account. Only sent after the player said yes. */
    public record DriveAsk(UUID world, String address) implements CustomPacketPayload {
        public static final Type<DriveAsk> TYPE = named("drive_ask");
        static final StreamCodec<RegistryFriendlyByteBuf, DriveAsk> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, DriveAsk::world, ByteBufCodecs.stringUtf8(ADDRESS), DriveAsk::address, DriveAsk::new);

        @Override
        public Type<DriveAsk> type() {
            return TYPE;
        }
    }

    /** Host to member: whether that worked. */
    public record DriveAnswer(boolean shared) implements CustomPacketPayload {
        public static final Type<DriveAnswer> TYPE = named("drive_answer");
        static final StreamCodec<RegistryFriendlyByteBuf, DriveAnswer> CODEC =
                StreamCodec.composite(ByteBufCodecs.BOOL, DriveAnswer::shared, DriveAnswer::new);

        @Override
        public Type<DriveAnswer> type() {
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
        r.playToClient(InWorld.TYPE, InWorld.CODEC, (m, ctx) -> HostSwitch.onInWorld(m));
        r.playToClient(HostAsk.TYPE, HostAsk.CODEC, (m, ctx) -> HostSwitch.onHostAsk(m));
        r.playToClient(Moving.TYPE, Moving.CODEC, (m, ctx) -> HostSwitch.onMoving(m));
        r.playToClient(InDrive.TYPE, InDrive.CODEC, (m, ctx) -> DriveInvite.onInDrive(m));
        r.playToClient(DriveAnswer.TYPE, DriveAnswer.CODEC, (m, ctx) -> DriveInvite.onAnswer(m));
        r.playToServer(DriveAsk.TYPE, DriveAsk.CODEC, (m, ctx) -> SharedWorld.onDriveAsk((ServerPlayer) ctx.player(), m));
        r.playToServer(HostAnswer.TYPE, HostAnswer.CODEC, (m, ctx) -> SharedWorld.onHostAnswer((ServerPlayer) ctx.player(), m));
        r.playToServer(Ask.TYPE, Ask.CODEC, (m, ctx) -> SharedWorld.onAsk((ServerPlayer) ctx.player(), m));
        r.playToServer(Progress.TYPE, Progress.CODEC, (m, ctx) -> SharedWorld.onProgress((ServerPlayer) ctx.player(), m));
    }
}
