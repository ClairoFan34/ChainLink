package dev.chainlink.compat;

import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.GameType;

/**
 * The game mode and commands that friends get while the world is open. Minecraft now keeps both as settings of the world
 * itself. As in older versions, what's picked in Open to friends only lasts until the world closes, and leaves the
 * host's own game mode alone.
 */
public final class GuestAccess {
    private static volatile MinecraftServer open;
    private static volatile GameType mode;
    private static volatile boolean commands;

    private GuestAccess() {}

    public static boolean publish(IntegratedServer server, GameType guestMode, boolean guestCommands, int port) {
        mode = guestMode;
        commands = guestCommands;
        open = server;
        if (server.publishServer(MinecraftServer.MultiplayerScope.LAN, guestCommands, port)) return true;
        open = null;
        return false;
    }

    /** The game mode picked for guests, or null when Chain Link didn't open this world. */
    public static GameType mode(MinecraftServer server) {
        return server == open && server.isPublished() && !server.isHardcore() ? mode : null;
    }

    /** Whether everyone in the world may use commands because the host allowed it in Open to friends. */
    public static boolean commandsAllowed(MinecraftServer server) {
        return server == open && server.isPublished() && commands;
    }

    /** Whether guests can use commands, however that was turned on. */
    public static boolean guestsHaveCommands(IntegratedServer server) {
        return commandsAllowed(server) || server.getGuestCommandAccess() && server.getWorldData().isAllowCommands();
    }

    public static void takeCommandsAway(IntegratedServer server) {
        commands = false;
        server.setGuestCommandAccess(false); // also tells every player what they may do now
    }

    public static boolean isHost(MinecraftServer server, NameAndId player) {
        return server.isSingleplayerOwner(player);
    }
}
