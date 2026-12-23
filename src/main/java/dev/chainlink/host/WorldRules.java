package dev.chainlink.host;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;

/**
 * The world rules on the Open to friends screen. Keep inventory, sleeping and difficulty are Minecraft's own and are
 * saved with the world. PvP isn't: Minecraft turns it back on each time a singleplayer world loads.
 */
public record WorldRules(boolean pvp, boolean keepInventory, int sleepPercent, Difficulty difficulty) {
    /** The share of players who have to sleep. Minecraft always needs at least one, so 1% means one player. */
    private static final int ONE_PLAYER = 1, EVERYONE = 100;

    public static WorldRules of(MinecraftServer server) {
        GameRules rules = server.getGameRules();
        return new WorldRules(server.isPvpAllowed(), rules.getBoolean(GameRules.RULE_KEEPINVENTORY),
                rules.getInt(GameRules.RULE_PLAYERS_SLEEPING_PERCENTAGE), server.getWorldData().getDifficulty());
    }

    /** False in hardcore worlds, and in worlds whose difficulty was locked. */
    public static boolean canChangeDifficulty(MinecraftServer server) {
        return !server.getWorldData().isHardcore() && !server.getWorldData().isDifficultyLocked();
    }

    /** Whether one sleeping player is enough to skip the night. */
    public boolean oneSleeper() {
        return sleepPercent <= ONE_PLAYER;
    }

    public WorldRules withPvp(boolean on) {
        return new WorldRules(on, keepInventory, sleepPercent, difficulty);
    }

    public WorldRules withKeepInventory(boolean on) {
        return new WorldRules(pvp, on, sleepPercent, difficulty);
    }

    public WorldRules withOneSleeper(boolean on) {
        return new WorldRules(pvp, keepInventory, on ? ONE_PLAYER : EVERYONE, difficulty);
    }

    public WorldRules withDifficulty(Difficulty d) {
        return new WorldRules(pvp, keepInventory, sleepPercent, d);
    }

    /** Sets the rules that differ from {@code before}, on the server thread. Rules the host didn't touch stay as they are. */
    public void apply(MinecraftServer server, WorldRules before) {
        if (equals(before)) return;
        server.execute(() -> {
            GameRules rules = server.getGameRules();
            if (pvp != before.pvp) server.setPvpAllowed(pvp);
            if (keepInventory != before.keepInventory) rules.getRule(GameRules.RULE_KEEPINVENTORY).set(keepInventory, server);
            if (sleepPercent != before.sleepPercent) rules.getRule(GameRules.RULE_PLAYERS_SLEEPING_PERCENTAGE).set(sleepPercent, server);
            if (difficulty != before.difficulty) server.setDifficulty(difficulty, false); // false: respect a locked difficulty
        });
    }
}
