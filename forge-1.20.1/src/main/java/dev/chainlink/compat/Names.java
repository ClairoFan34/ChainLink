package dev.chainlink.compat;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.players.GameProfileCache;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Looking a player up by name in the background, with the answer as a future, as newer Minecraft versions do. */
public final class Names {
    private Names() {}

    public static CompletableFuture<Optional<GameProfile>> find(GameProfileCache cache, String name) {
        CompletableFuture<Optional<GameProfile>> answer = new CompletableFuture<>();
        cache.getAsync(name, found -> {
            if (found != null) answer.complete(found);
            else answer.completeExceptionally(new IllegalStateException("The lookup failed"));
        });
        return answer;
    }
}
