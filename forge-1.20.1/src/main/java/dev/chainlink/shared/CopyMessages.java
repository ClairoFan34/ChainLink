package dev.chainlink.shared;

import dev.chainlink.ChainLinkMod;
import dev.chainlink.core.world.WorldStore;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * What two Chain Links say to each other, over the Minecraft connection the friend already has, to copy a shared
 * world. All of it is optional, so players without Chain Link join as before.
 */
public final class CopyMessages {
    private static final int CHECKSUM = 64, NAME = 64, VERSION = 20_000, FILE = 200, ADDRESS = 254;
    private static final String PROTOCOL = "1";
    private static SimpleChannel channel;
    /** For {@link InWorld} and what comes after it. Apart, because alpha 11 only has the messages in {@link #channel}. */
    private static SimpleChannel hosting;
    /** For {@link InDrive} and what comes after it, for the same reason. */
    private static SimpleChannel drive;

    private CopyMessages() {}

    /** Host to member: this is my newest copy. Sizes and names are checked by the receiver. */
    public record Offer(String world, String version, String listId, long listSize, long bytes) {
        void write(FriendlyByteBuf b) {
            b.writeUtf(world, NAME).writeUtf(version, VERSION).writeUtf(listId, CHECKSUM).writeVarLong(listSize).writeVarLong(bytes);
        }

        static Offer read(FriendlyByteBuf b) {
            return new Offer(b.readUtf(NAME), b.readUtf(VERSION), b.readUtf(CHECKSUM), b.readVarLong(), b.readVarLong());
        }
    }

    /** Member to host: send me the piece of this file that starts here. */
    public record Ask(String sha256, long offset) {
        void write(FriendlyByteBuf b) {
            b.writeUtf(sha256, CHECKSUM).writeVarLong(offset);
        }

        static Ask read(FriendlyByteBuf b) {
            return new Ask(b.readUtf(CHECKSUM), b.readVarLong());
        }
    }

    /** Host to member: that piece. */
    public record Piece(String sha256, long offset, byte[] bytes) {
        void write(FriendlyByteBuf b) {
            b.writeUtf(sha256, CHECKSUM).writeVarLong(offset).writeByteArray(bytes);
        }

        static Piece read(FriendlyByteBuf b) {
            return new Piece(b.readUtf(CHECKSUM), b.readVarLong(), b.readByteArray(WorldStore.PIECE));
        }
    }

    public enum State { ASKED, DECLINED, COPYING, DONE, FAILED }

    /** Member to host: how far my copy is, to show on the host's screen. */
    public record Progress(State state, int percent) {
        void write(FriendlyByteBuf b) {
            b.writeVarInt(state.ordinal()).writeVarInt(percent);
        }

        static Progress read(FriendlyByteBuf b) {
            State state = State.values()[Math.floorMod(b.readVarInt(), State.values().length)];
            return new Progress(state, Math.max(0, Math.min(100, b.readVarInt())));
        }
    }

    /**
     * Host to everyone: this is a shared world.
     *
     * @param mayHost this player may keep a copy and host it. False as well once the world isn't shared any more
     */
    public record InWorld(UUID world, String name, String host, boolean mayHost) {
        void write(FriendlyByteBuf b) {
            b.writeUUID(world).writeUtf(name, NAME).writeUtf(host, NAME).writeBoolean(mayHost);
        }

        static InWorld read(FriendlyByteBuf b) {
            return new InWorld(b.readUUID(), b.readUtf(NAME), b.readUtf(NAME), b.readBoolean());
        }
    }

    /** Host to member: do you want to host now? */
    public record HostAsk(UUID world) {
        void write(FriendlyByteBuf b) {
            b.writeUUID(world);
        }

        static HostAsk read(FriendlyByteBuf b) {
            return new HostAsk(b.readUUID());
        }
    }

    /** Member to host: the answer. */
    public record HostAnswer(boolean yes) {
        void write(FriendlyByteBuf b) {
            b.writeBoolean(yes);
        }

        static HostAnswer read(FriendlyByteBuf b) {
            return new HostAnswer(b.readBoolean());
        }
    }

    /**
     * Host to everyone: the world is moving to another member's computer.
     *
     * @param to  the new host's name
     * @param you this player is the new host, and has the newest copy
     */
    public record Moving(UUID world, String to, boolean you) {
        void write(FriendlyByteBuf b) {
            b.writeUUID(world).writeUtf(to, NAME).writeBoolean(you);
        }

        static Moving read(FriendlyByteBuf b) {
            return new Moving(b.readUUID(), b.readUtf(NAME), b.readBoolean());
        }
    }

    /**
     * Host to member: this world is in a friend's Google Drive too.
     *
     * @param file   its id there, which is no use to anyone it isn't shared with
     * @param keeper Minecraft name of the friend whose Drive it is
     */
    public record InDrive(UUID world, String file, String keeper) {
        void write(FriendlyByteBuf b) {
            b.writeUUID(world).writeUtf(file, FILE).writeUtf(keeper, NAME);
        }

        static InDrive read(FriendlyByteBuf b) {
            return new InDrive(b.readUUID(), b.readUtf(FILE), b.readUtf(NAME));
        }
    }

    /** Member to host: share the file with this Google account. Only sent after the player said yes. */
    public record DriveAsk(UUID world, String address) {
        void write(FriendlyByteBuf b) {
            b.writeUUID(world).writeUtf(address, ADDRESS);
        }

        static DriveAsk read(FriendlyByteBuf b) {
            return new DriveAsk(b.readUUID(), b.readUtf(ADDRESS));
        }
    }

    /** Host to member: whether that worked. */
    public record DriveAnswer(boolean shared) {
        void write(FriendlyByteBuf b) {
            b.writeBoolean(shared);
        }

        static DriveAnswer read(FriendlyByteBuf b) {
            return new DriveAnswer(b.readBoolean());
        }
    }

    public static void register() {
        // Accepting "missing" on both sides is what makes it optional.
        var accepts = NetworkRegistry.acceptMissingOr(PROTOCOL);
        channel = NetworkRegistry.newSimpleChannel(new ResourceLocation(ChainLinkMod.MOD_ID, "copies"), () -> PROTOCOL, accepts, accepts);
        hosting = NetworkRegistry.newSimpleChannel(new ResourceLocation(ChainLinkMod.MOD_ID, "hosting"), () -> PROTOCOL, accepts, accepts);
        drive = NetworkRegistry.newSimpleChannel(new ResourceLocation(ChainLinkMod.MOD_ID, "drive"), () -> PROTOCOL, accepts, accepts);
        toClient(channel, 0, Offer.class, Offer::write, Offer::read, WorldCopies::onOffer);
        toClient(channel, 1, Piece.class, Piece::write, Piece::read, WorldCopies::onPiece);
        toServer(channel, 2, Ask.class, Ask::write, Ask::read, SharedWorld::onAsk);
        toServer(channel, 3, Progress.class, Progress::write, Progress::read, SharedWorld::onProgress);
        toClient(hosting, 0, InWorld.class, InWorld::write, InWorld::read, HostSwitch::onInWorld);
        toClient(hosting, 1, HostAsk.class, HostAsk::write, HostAsk::read, HostSwitch::onHostAsk);
        toClient(hosting, 2, Moving.class, Moving::write, Moving::read, HostSwitch::onMoving);
        toServer(hosting, 3, HostAnswer.class, HostAnswer::write, HostAnswer::read, SharedWorld::onHostAnswer);
        toClient(drive, 0, InDrive.class, InDrive::write, InDrive::read, DriveInvite::onInDrive);
        toClient(drive, 1, DriveAnswer.class, DriveAnswer::write, DriveAnswer::read, DriveInvite::onAnswer);
        toServer(drive, 2, DriveAsk.class, DriveAsk::write, DriveAsk::read, SharedWorld::onDriveAsk);
    }

    private static <T> void toClient(SimpleChannel channel, int id, Class<T> type, BiConsumer<T, FriendlyByteBuf> write, Function<FriendlyByteBuf, T> read,
                                     Consumer<T> handle) {
        channel.messageBuilder(type, id, NetworkDirection.PLAY_TO_CLIENT).encoder(write).decoder(read)
                .consumerMainThread((m, ctx) -> handle.accept(m)).add();
    }

    private static <T> void toServer(SimpleChannel channel, int id, Class<T> type, BiConsumer<T, FriendlyByteBuf> write, Function<FriendlyByteBuf, T> read,
                                     BiConsumer<ServerPlayer, T> handle) {
        channel.messageBuilder(type, id, NetworkDirection.PLAY_TO_SERVER).encoder(write).decoder(read)
                .consumerMainThread((m, ctx) -> {
                    ServerPlayer player = ctx.get().getSender();
                    if (player != null) handle.accept(player, m);
                }).add();
    }

    /** The channel a message goes through. */
    private static SimpleChannel of(Object message) {
        if (message instanceof InDrive || message instanceof DriveAsk || message instanceof DriveAnswer) return drive;
        boolean about = message instanceof InWorld || message instanceof HostAsk || message instanceof Moving || message instanceof HostAnswer;
        return about ? hosting : channel;
    }

    /** Whether this player's Chain Link knows about changing hosts. */
    static boolean canMove(ServerPlayer player) {
        return hosting.isRemotePresent(player.connection.connection);
    }

    /** Whether this player's Chain Link knows about shared worlds in Google Drive. */
    static boolean canUseDrive(ServerPlayer player) {
        return drive.isRemotePresent(player.connection.connection);
    }

    /** Whether this player's game has Chain Link. */
    static boolean reaches(ServerPlayer player) {
        return channel.isRemotePresent(player.connection.connection);
    }

    static void toPlayer(ServerPlayer player, Object message) {
        of(message).sendTo(message, player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
    }

    /** To the host of the world this player is in, if they have Chain Link. */
    static void toHost(Object message) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && of(message).isRemotePresent(connection.getConnection())) of(message).sendToServer(message);
    }
}
