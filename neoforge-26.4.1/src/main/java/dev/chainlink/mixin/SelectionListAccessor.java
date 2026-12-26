package dev.chainlink.mixin;

import net.minecraft.client.gui.components.AbstractSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** To add rows to Minecraft's lists. See {@code Rows}. */
@Mixin(AbstractSelectionList.class)
public interface SelectionListAccessor {
    @Accessor("children")
    List<Object> chainlink$rows();

    @Accessor("defaultEntryHeight")
    int chainlink$rowHeight();

    @Invoker("repositionEntries")
    void chainlink$reposition();
}
