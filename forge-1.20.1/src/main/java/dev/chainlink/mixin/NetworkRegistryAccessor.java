package dev.chainlink.mixin;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkInstance;
import net.minecraftforge.network.NetworkRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** Reads which network channels mods registered, to know which mods refuse to connect when one side lacks them. */
@Mixin(value = NetworkRegistry.class, remap = false)
public interface NetworkRegistryAccessor {
    @Accessor("instances")
    static Map<ResourceLocation, NetworkInstance> chainlink$instances() {
        throw new AssertionError();
    }
}
