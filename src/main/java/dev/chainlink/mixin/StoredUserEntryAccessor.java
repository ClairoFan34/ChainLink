package dev.chainlink.mixin;

import net.minecraft.server.players.StoredUserEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** {@code StoredUserEntry.getUser()} is package-private; the allow list screen needs it to show and remove names. */
@Mixin(StoredUserEntry.class)
public interface StoredUserEntryAccessor {
    @Invoker("getUser")
    Object chainlink$getUser();
}
