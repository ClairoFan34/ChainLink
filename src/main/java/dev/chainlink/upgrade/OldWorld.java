package dev.chainlink.upgrade;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * A world from before Minecraft 1.20.5, such as 1.20.1, and what this game doesn't have for it. That version changed
 * how items are stored, which is what makes upgrading a world with mods risky.
 *
 * @param gone      mods whose blocks, items and mobs the world could have, and that aren't here at all
 * @param fewer     mods that are here without some of the blocks, items or mobs they had, and how many
 * @param dataPacks the world's own data packs
 */
public record OldWorld(Path folder, String name, String version, long lastPlayed, List<String> gone,
                       Map<String, Integer> fewer, List<String> dataPacks) {
    /** The first data version, from a snapshot of 1.20.5, that stores items the new way. */
    static final int NEW_ITEMS = 3819;
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/upgrade");
    /** In a copy that was made to be upgraded. Until it has been played, it still looks like an old world. */
    static final String MARK = "upgraded.txt";
    private static final List<Registry<?>> CONTENT =
            List.of(BuiltInRegistries.BLOCK, BuiltInRegistries.ITEM, BuiltInRegistries.ENTITY_TYPE);
    private static final Set<String> BUILT_IN = Set.of("minecraft", "forge", "neoforge");

    /** Empty when there's no old world in this folder, or it's a copy that is being upgraded. */
    public static Optional<OldWorld> in(Path folder) {
        Path levelDat = folder.resolve("level.dat");
        if (!Files.isRegularFile(levelDat) || Files.exists(folder.resolve("chainlink").resolve(MARK))) return Optional.empty();
        try {
            CompoundTag root = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap());
            CompoundTag data = root.getCompound("Data");
            int version = data.getInt("DataVersion");
            if (version == 0 || version >= NEW_ITEMS) return Optional.empty();
            Map<String, Integer> missing = new TreeMap<>(), all = new TreeMap<>();
            CompoundTag before = root.getCompound("fml").getCompound("Registries");
            for (Registry<?> registry : CONTENT) {
                ListTag ids = before.getCompound(registry.key().location().toString()).getList("ids", Tag.TAG_COMPOUND);
                for (int i = 0; i < ids.size(); i++) {
                    ResourceLocation id = ResourceLocation.tryParse(ids.getCompound(i).getString("K"));
                    if (id == null || BUILT_IN.contains(id.getNamespace())) continue;
                    all.merge(id.getNamespace(), 1, Integer::sum);
                    // Not containsKey, which doesn't know about things that were renamed.
                    if (registry.getHolder(id).isEmpty()) missing.merge(id.getNamespace(), 1, Integer::sum);
                }
            }
            List<String> gone = missing.keySet().stream().filter(m -> missing.get(m).equals(all.get(m))).toList();
            missing.keySet().removeAll(gone);
            String name = data.getString("LevelName");
            String versionName = data.getCompound("Version").getString("Name");
            return Optional.of(new OldWorld(folder, name.isBlank() ? folder.getFileName().toString() : name,
                    versionName.isEmpty() ? "?" : versionName, data.getLong("LastPlayed"), gone, missing, dataPacks(folder)));
        } catch (IOException | RuntimeException e) {
            LOG.debug("Couldn't read {}: {}", folder.getFileName(), e.toString());
            return Optional.empty();
        }
    }

    private static List<String> dataPacks(Path world) throws IOException {
        Path packs = world.resolve("datapacks");
        if (!Files.isDirectory(packs)) return List.of();
        try (Stream<Path> found = Files.list(packs)) {
            return found.filter(p -> Files.isDirectory(p) || p.getFileName().toString().endsWith(".zip"))
                    .map(p -> p.getFileName().toString()).sorted().toList();
        }
    }
}
