package dev.chainlink.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.Util;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Players by name and id, which Minecraft no longer keeps as whole profiles. */
public final class Profiles {
    private Profiles() {}

    /** The player at this computer. */
    public static NameAndId me() {
        return new NameAndId(Minecraft.getInstance().getGameProfile());
    }

    /** Looks a name up with Mojang, off the game's threads. */
    public static CompletableFuture<Optional<NameAndId>> find(IntegratedServer server, String name) {
        return CompletableFuture.supplyAsync(() -> server.services().nameToIdCache().get(name), Util.ioPool());
    }
}
