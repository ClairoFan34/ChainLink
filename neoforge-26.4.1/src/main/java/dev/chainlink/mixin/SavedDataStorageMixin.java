package dev.chainlink.mixin;

import dev.chainlink.upgrade.NewerItems;
import dev.chainlink.upgrade.OldItems;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;

/** Mods' own data files, which have no type and aren't upgraded. */
@Mixin(SavedDataStorage.class)
public abstract class SavedDataStorageMixin {
    @Inject(method = "readTagFromDisk", at = @At("RETURN"))
    private void chainlink$oldItems(Path file, DataFixTypes type, int version, CallbackInfoReturnable<CompoundTag> cir) {
        CompoundTag data = cir.getReturnValue();
        if (type != null || data == null) return;
        OldItems.modData(data);
        NewerItems.modData(data);
    }
}
