package dev.chainlink.mixin;

import net.minecraftforge.network.NetworkInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.function.Predicate;

/** Which versions of a channel each side accepts from the other. See {@link NetworkRegistryAccessor}. */
@Mixin(value = NetworkInstance.class, remap = false)
public interface NetworkInstanceAccessor {
    @Accessor("clientAcceptedVersions")
    Predicate<String> chainlink$clientAccepts();

    @Accessor("serverAcceptedVersions")
    Predicate<String> chainlink$serverAccepts();
}
