package dev.chainlink.mixin;

import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.Dynamic;
import dev.chainlink.upgrade.OldItems;
import net.minecraft.util.datafix.DataFixTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Everything Minecraft upgrades from an older version comes through here. */
@Mixin(DataFixTypes.class)
public abstract class DataFixTypesMixin {
    @Inject(method = "update(Lcom/mojang/datafixers/DataFixer;Lcom/mojang/serialization/Dynamic;II)Lcom/mojang/serialization/Dynamic;",
            at = @At("RETURN"))
    private <T> void chainlink$oldItems(DataFixer fixer, Dynamic<T> data, int from, int to, CallbackInfoReturnable<Dynamic<T>> cir) {
        OldItems.afterUpgrade((DataFixTypes) (Object) this, cir.getReturnValue().getValue(), from, to);
    }
}
