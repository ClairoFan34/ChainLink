package dev.chainlink.mixin;

import dev.chainlink.upgrade.OldItems;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Mods' own data files, which have no type and aren't upgraded. */
@Mixin(DimensionDataStorage.class)
public abstract class DimensionDataStorageMixin {
    @Inject(method = "readTagFromDisk", at = @At("RETURN"))
    private void chainlink$oldItems(String name, DataFixTypes type, int version, CallbackInfoReturnable<CompoundTag> cir) {
        if (type == null) OldItems.modData(cir.getReturnValue());
    }
}
