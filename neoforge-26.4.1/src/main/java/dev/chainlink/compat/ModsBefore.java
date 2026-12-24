package dev.chainlink.compat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.neoforged.fml.ModList;

import java.util.Map;

/** Which mods an old world was played with, for worlds that only have their names and not all of their blocks and items. */
public final class ModsBefore {
    private ModsBefore() {}

    /** Counts each mod that isn't here as one thing that's missing. */
    public static void missing(CompoundTag levelDat, Map<String, Integer> all, Map<String, Integer> missing) {
        CompoundTag fml = levelDat.getCompoundOrEmpty("fml");
        if (fml.contains("Registries")) return;
        ListTag mods = fml.getListOrEmpty("LoadingModList");
        for (int i = 0; i < mods.size(); i++) {
            String id = mods.getCompoundOrEmpty(i).getStringOr("ModId", "");
            if (id.isEmpty() || ModList.get().isLoaded(id)) continue;
            all.put(id, 1);
            missing.put(id, 1);
        }
    }
}
