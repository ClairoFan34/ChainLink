package dev.chainlink.upgrade;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixTypes;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * As {@link OldItems}, for worlds from 1.20.5 and newer, such as 1.21.1. Items have looked nearly the same since, but
 * enchantments and more are written differently now. Minecraft leaves those behind inside most modded blocks too, and
 * the mod then can't read the item at all.
 */
public final class NewerItems {
    private NewerItems() {}

    /**
     * After Minecraft upgraded something it loaded. Never throws.
     *
     * @param before the same thing before that. Items that are still the same are the ones Minecraft may have missed.
     */
    public static void afterUpgrade(DataFixTypes type, Object before, Object data, int from, int to) {
        if (from < OldWorld.NEW_ITEMS || from >= to || !(before instanceof CompoundTag old) || !(data instanceof CompoundTag tag)) return;
        if (type != DataFixTypes.CHUNK && type != DataFixTypes.ENTITY_CHUNK && type != DataFixTypes.PLAYER) return;
        try {
            Set<CompoundTag> missed = new HashSet<>();
            collect(old, missed);
            if (!missed.isEmpty()) inside(tag, missed, from, to);
        } catch (Throwable t) {
            OldItems.warn(t);
        }
    }

    /** Data of a mod's own, which Minecraft doesn't upgrade at all. Never throws. */
    public static void modData(CompoundTag file) {
        int from = file.getIntOr("DataVersion", 0);
        int to = SharedConstants.getCurrentVersion().dataVersion().version();
        if (from < OldWorld.NEW_ITEMS || from >= to) return;
        try {
            Set<CompoundTag> all = new HashSet<>();
            collect(file, all);
            if (!all.isEmpty()) inside(file, all, from, to);
        } catch (Throwable t) {
            OldItems.warn(t);
        }
    }

    private static void collect(Tag tag, Set<CompoundTag> items) {
        if (tag instanceof CompoundTag c) {
            if (isItem(c)) items.add(c.copy()); // the original may change
            for (String key : c.keySet()) collect(c.get(key), items);
        } else if (tag instanceof ListTag list) {
            for (Tag child : list) collect(child, items);
        }
    }

    private static void inside(Tag tag, Set<CompoundTag> missed, int from, int to) {
        if (tag instanceof CompoundTag c) {
            for (String key : List.copyOf(c.keySet())) {
                Tag child = c.get(key);
                // What's in an item is upgraded together with it.
                if (child instanceof CompoundTag item && missed.contains(item)) c.put(key, OldItems.item(item, from, to));
                else inside(child, missed, from, to);
            }
        } else if (tag instanceof ListTag list) {
            for (int i = 0; i < list.size(); i++) {
                Tag child = list.get(i);
                if (child instanceof CompoundTag item && missed.contains(item)) list.set(i, OldItems.item(item, from, to));
                else inside(child, missed, from, to);
            }
        }
    }

    private static boolean isItem(CompoundTag t) {
        return t.get("id") instanceof StringTag && t.get("count") instanceof NumericTag;
    }
}
