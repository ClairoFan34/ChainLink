package dev.chainlink.compat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/** Reading and writing NBT files by {@link Path}, as newer Minecraft versions do. */
public final class Nbt {
    private Nbt() {}

    public static CompoundTag readCompressed(Path file) throws IOException {
        return NbtIo.readCompressed(file.toFile());
    }

    public static CompoundTag readCompressed(InputStream in) throws IOException {
        return NbtIo.readCompressed(in);
    }

    public static void writeCompressed(CompoundTag tag, Path file) throws IOException {
        NbtIo.writeCompressed(tag, file.toFile());
    }
}
