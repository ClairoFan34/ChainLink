package dev.chainlink.upgrade;

import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Upgrades the items and fluids that Minecraft leaves behind. Loading something from before 1.20.5, Minecraft only
 * upgrades items where it knows to look, which isn't inside most modded blocks. The mod then reads the old form as one
 * plain item: a stack of 64 becomes 1, and enchantments and names are gone. So after Minecraft and the mods had their
 * turn, whatever is still in the old form is upgraded the way Minecraft does it for a chest.
 */
public final class OldItems {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/upgrade");
    private static final int MOST = 99; // more than this in one stack can't be read any more
    private static boolean warned;

    private OldItems() {}

    /** After Minecraft upgraded something it loaded. Never throws. */
    public static void afterUpgrade(DataFixTypes type, Object data, int from, int to) {
        if (from >= OldWorld.NEW_ITEMS || to < OldWorld.NEW_ITEMS || !(data instanceof CompoundTag tag)) return;
        try {
            switch (type) {
                // The parts themselves are blocks and mobs, so only what's in them can be an item.
                case CHUNK -> insideEach(tag.getList("block_entities", Tag.TAG_COMPOUND), from, to);
                case ENTITY_CHUNK -> insideEach(tag.getList("Entities", Tag.TAG_COMPOUND), from, to);
                case PLAYER -> {
                    attachments(tag);
                    inside(tag, from, to);
                }
                default -> {}
            }
        } catch (Throwable t) {
            warn(t);
        }
    }

    /** Data of a mod's own, which Minecraft doesn't upgrade at all. Never throws. */
    public static void modData(CompoundTag file) {
        try {
            int from = file.getInt("DataVersion");
            if (from > 0 && from < OldWorld.NEW_ITEMS) inside(file, from, SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        } catch (Throwable t) {
            warn(t);
        }
    }

    private static void insideEach(ListTag things, int from, int to) {
        for (int i = 0; i < things.size(); i++) {
            attachments(things.getCompound(i));
            inside(things.getCompound(i), from, to);
        }
    }

    /** What mods add to players, mobs and blocks has a new place. Only for mods that still use the same name for it. */
    private static void attachments(CompoundTag thing) {
        CompoundTag before = thing.getCompound("ForgeCaps");
        if (before.isEmpty() || thing.contains("neoforge:attachments")) return;
        CompoundTag now = new CompoundTag();
        for (String key : before.getAllKeys()) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id != null && NeoForgeRegistries.ATTACHMENT_TYPES.containsKey(id)) now.put(key, before.get(key));
        }
        thing.remove("ForgeCaps");
        if (!now.isEmpty()) thing.put("neoforge:attachments", now);
    }

    private static void inside(Tag tag, int from, int to) {
        if (tag instanceof CompoundTag c) {
            for (String key : List.copyOf(c.getAllKeys())) {
                Tag child = c.get(key);
                if (child instanceof CompoundTag item && isOldItem(item)) c.put(key, child = item(item, from, to));
                if (child instanceof CompoundTag fluid) fluid(fluid);
                inside(child, from, to);
            }
        } else if (tag instanceof ListTag list && list.getElementType() != Tag.TAG_STRING) {
            for (int i = 0; i < list.size(); i++) {
                Tag child = list.get(i);
                if (child instanceof CompoundTag item && isOldItem(item)) list.set(i, child = item(item, from, to));
                if (child instanceof CompoundTag fluid) fluid(fluid);
                inside(child, from, to);
            }
        }
    }

    private static boolean isOldItem(CompoundTag t) {
        return t.contains("id", Tag.TAG_STRING) && t.contains("Count", Tag.TAG_ANY_NUMERIC) && !t.contains("count")
                && t.getInt("Count") > 0 && !t.getString("id").equals("minecraft:air");
    }

    /** The item in the new form, or as it was when this game doesn't have it. */
    static CompoundTag item(CompoundTag old, int from, int to) {
        try {
            Tag now = DataFixers.getDataFixer().update(References.ITEM_STACK, new Dynamic<Tag>(NbtOps.INSTANCE, old), from, to)
                    .getValue();
            if (!(now instanceof CompoundTag c) || !c.contains("count", Tag.TAG_ANY_NUMERIC)) return old;
            ResourceLocation id = ResourceLocation.tryParse(c.getString("id"));
            if (id == null || BuiltInRegistries.ITEM.getHolder(id).isEmpty()) return old;
            if (c.getInt("count") > MOST) c.putInt("count", MOST);
            return c;
        } catch (RuntimeException e) {
            warn(e);
            return old;
        }
    }

    /** Tanks keep the fluid under its own name now, and fluids have other names for the same two values. */
    private static void fluid(CompoundTag t) {
        if (!t.contains("FluidName", Tag.TAG_STRING) || !t.contains("Amount", Tag.TAG_ANY_NUMERIC) || t.contains("Fluid")) return;
        ResourceLocation id = ResourceLocation.tryParse(t.getString("FluidName"));
        int amount = t.getInt("Amount");
        if (id == null || amount <= 0 || id.getPath().equals("empty") || BuiltInRegistries.FLUID.getHolder(id).isEmpty()) return;
        CompoundTag fluid = new CompoundTag();
        fluid.putString("id", id.toString());
        fluid.putInt("amount", amount);
        if (!t.contains("id") && !t.contains("amount")) t.merge(fluid);
        t.put("Fluid", fluid);
    }

    static void warn(Throwable t) {
        if (warned) LOG.debug("Couldn't upgrade something from an old world", t);
        else LOG.warn("Couldn't upgrade something from an old world. Only the first time is logged", t);
        warned = true;
    }
}
