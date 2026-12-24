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

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * What two Chain Links say to each other, over the Minecraft connection the friend already has, to copy a shared
 * world. All of it is optional, so players without Chain Link join as before.
 */
public final class CopyMessages {
    private static final int CHECKSUM = 64, NAME = 64, VERSION = 20_000;
    private static final String PROTOCOL = "1";
    private static SimpleChannel channel;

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

    public static void register() {
        // Accepting "missing" on both sides is what makes it optional.
        var accepts = NetworkRegistry.acceptMissingOr(PROTOCOL);
        channel = NetworkRegistry.newSimpleChannel(new ResourceLocation(ChainLinkMod.MOD_ID, "copies"), () -> PROTOCOL, accepts, accepts);
        toClient(0, Offer.class, Offer::write, Offer::read, WorldCopies::onOffer);
        toClient(1, Piece.class, Piece::write, Piece::read, WorldCopies::onPiece);
        toServer(2, Ask.class, Ask::write, Ask::read, SharedWorld::onAsk);
        toServer(3, Progress.class, Progress::write, Progress::read, SharedWorld::onProgress);
    }

    private static <T> void toClient(int id, Class<T> type, BiConsumer<T, FriendlyByteBuf> write, Function<FriendlyByteBuf, T> read,
                                     Consumer<T> handle) {
        channel.messageBuilder(type, id, NetworkDirection.PLAY_TO_CLIENT).encoder(write).decoder(read)
                .consumerMainThread((m, ctx) -> handle.accept(m)).add();
    }

    private static <T> void toServer(int id, Class<T> type, BiConsumer<T, FriendlyByteBuf> write, Function<FriendlyByteBuf, T> read,
                                     BiConsumer<ServerPlayer, T> handle) {
        channel.messageBuilder(type, id, NetworkDirection.PLAY_TO_SERVER).encoder(write).decoder(read)
                .consumerMainThread((m, ctx) -> {
                    ServerPlayer player = ctx.get().getSender();
                    if (player != null) handle.accept(player, m);
                }).add();
    }

    /** Whether this player's game has Chain Link. */
    static boolean reaches(ServerPlayer player) {
        return channel.isRemotePresent(player.connection.connection);
    }

    static void toPlayer(ServerPlayer player, Object message) {
        channel.sendTo(message, player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
    }

    /** To the host of the world this player is in, if they have Chain Link. */
    static void toHost(Object message) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && channel.isRemotePresent(connection.getConnection())) channel.sendToServer(message);
    }
}
