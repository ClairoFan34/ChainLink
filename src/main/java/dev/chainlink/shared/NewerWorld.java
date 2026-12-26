package dev.chainlink.shared;

import dev.chainlink.core.world.WorldSwap;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.IOException;
import java.nio.file.Path;

/**
 * A world that was played in a newer Minecraft, such as 1.21.1 when this is 1.20.1. Opening it here would lose blocks,
 * items and more, so it never replaces a world on this computer.
 */
public final class NewerWorld extends IOException {
    private NewerWorld(String version) {
        super("This world was last played in Minecraft " + version);
    }

    /** @throws NewerWorld when the world in this folder is too new for this game */
    public static void refuse(Path world) throws IOException {
        CompoundTag data = NbtIo.readCompressed(world.resolve("level.dat"), NbtAccounter.unlimitedHeap()).getCompound("Data");
        if (data.getInt("DataVersion") <= SharedConstants.getCurrentVersion().getDataVersion().getVersion()) return;
        String name = data.getCompound("Version").getString("Name");
        throw new NewerWorld(name.isEmpty() ? "?" : name);
    }

    /** Whether the last copy that couldn't be restored was too new. */
    private static volatile boolean lastRefused;

    /** As {@link #refuse}, for a folder that was only just made: removes it again. */
    public static void refuseCopy(Path folder) throws IOException {
        lastRefused = false;
        try {
            refuse(folder);
        } catch (NewerWorld e) {
            lastRefused = true;
            WorldSwap.delete(folder);
            throw e;
        }
    }

    /** Why a friend's copy couldn't be opened. */
    public static MutableComponent whyNotOpened(Throwable problem) {
        return Component.translatable(problem instanceof NewerWorld ? "chainlink.copies.newer" : "chainlink.gate.failed");
    }

    /** Why restoring a copy just failed, for the list of copies. */
    public static MutableComponent whyNotRestored() {
        boolean newer = lastRefused;
        lastRefused = false;
        return Component.translatable(newer ? "chainlink.copies.newer" : "chainlink.copies.restore_failed");
    }
}
