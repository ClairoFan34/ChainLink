package dev.chainlink.shared;

import dev.chainlink.core.world.SharedInfo;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.core.world.WorldVersion;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * The version of each shared world that would open on this computer now, who played it last and when. Read in the
 * background now and then, so lists and friends' games can be told right away.
 */
public final class LastPlayed {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/shared");
    private static final long EVERY_MS = TimeUnit.SECONDS.toMillis(30);
    private static final long MAX_LEVEL_DAT = 64L << 20;

    /**
     * @param folder  the world's folder in {@code saves}, or null when there's only a copy
     * @param version the version that opens
     * @param player  who played it last, or null when that was on this computer
     * @param members everyone who shares the world, with their Minecraft names
     */
    public record World(String folder, String name, WorldVersion version, String player, Instant at, Map<UUID, String> members) {}

    /** What {@code level.dat} says. */
    private record Level(String name, Instant at) {}

    private record CopyFacts(Level level, Optional<SharedInfo> info) {}

    private static volatile List<World> worlds = List.of();
    private static long readAt;
    /** What was read before. Copies never change, and a level.dat only does with its date. Worker. */
    private static Map<String, Level> levels = new HashMap<>();
    private static Map<String, CopyFacts> copies = new HashMap<>();

    private LastPlayed() {}

    /** Every shared world on this computer, last played first, as of a moment ago. */
    public static List<World> all() {
        return worlds;
    }

    public static Optional<World> of(UUID world) {
        return worlds.stream().filter(w -> w.version().world().equals(world)).findFirst();
    }

    /** The shared world in this folder of {@code saves}. */
    public static Optional<World> in(String folder) {
        return worlds.stream().filter(w -> folder.equals(w.folder())).findFirst();
    }

    /** Every second from the client tick. */
    public static void tick() {
        if (System.currentTimeMillis() - readAt >= EVERY_MS) refresh();
    }

    public static void refresh() {
        readAt = System.currentTimeMillis();
        WorldCopies.WORKER.execute(() -> {
            try {
                worlds = read();
            } catch (Throwable t) {
                LOG.warn("Couldn't read when the shared worlds were played: {}", t.toString());
            }
        });
    }

    private static List<World> read() throws IOException { // worker
        Map<String, Level> levelsNow = new HashMap<>();
        Map<String, CopyFacts> copiesNow = new HashMap<>();
        Map<UUID, Path> folders = HostedWorlds.folders();
        Map<UUID, List<WorldStore.Copy>> stored = new LinkedHashMap<>();
        WorldCopies.read().forEach(w -> stored.put(w.id(), w.copies()));
        folders.keySet().forEach(id -> stored.putIfAbsent(id, List.of()));
        List<World> out = new ArrayList<>();
        stored.forEach((id, copies) -> {
            try {
                world(id, folders.get(id), copies, levelsNow, copiesNow).ifPresent(out::add);
            } catch (IOException | RuntimeException e) {
                LOG.debug("Skipping a shared world: {}", e.toString());
            }
        });
        levels = levelsNow;
        copies = copiesNow;
        out.sort(Comparator.comparing(World::at).reversed());
        return List.copyOf(out);
    }

    private static Optional<World> world(UUID id, Path folder, List<WorldStore.Copy> stored, Map<String, Level> levelsNow,
                                         Map<String, CopyFacts> copiesNow) throws IOException {
        SharedWorldFile file = folder == null ? null : SharedWorldFile.read(folder).orElse(null);
        WorldStore.Copy newest = stored.stream().filter(c -> !c.separate()).findFirst().orElse(null);
        if (file == null && newest == null) return Optional.empty();
        boolean fromCopy = file == null || newest != null
                && newest.version().relationTo(file.version()) == WorldVersion.Relation.NEWER;
        WorldVersion version = fromCopy ? newest.version() : file.version();
        // The copy of what's in the folder says who played it. Without one, it was played here since.
        WorldStore.Copy same = fromCopy ? newest
                : stored.stream().filter(c -> c.version().id().equals(version.id())).findFirst().orElse(null);
        CopyFacts facts = same == null ? null : facts(id, same, copiesNow);
        SharedInfo info = facts == null ? null : facts.info().orElse(null);
        Level level = fromCopy ? facts.level() : level(folder, levelsNow);
        UUID me = Minecraft.getInstance().getUser().getProfileId();
        String player = info != null && !info.host().id().equals(me) ? info.host().name() : fromCopy && info == null ? "?" : null;
        Map<UUID, String> members = new LinkedHashMap<>();
        if (!fromCopy) members.putAll(file.members());
        else if (info != null) info.members().forEach(p -> members.put(p.id(), p.name()));
        return Optional.of(new World(folder == null ? null : folder.getFileName().toString(), level.name(), version,
                player, level.at(), Map.copyOf(members)));
    }

    private static CopyFacts facts(UUID world, WorldStore.Copy copy, Map<String, CopyFacts> now) throws IOException {
        String key = world + "/" + copy.id();
        CopyFacts known = copies.get(key);
        if (known == null) {
            byte[] level = WorldCopies.store(world).read(copy, "level.dat", MAX_LEVEL_DAT)
                    .orElseThrow(() -> new IOException("No level.dat"));
            known = new CopyFacts(level(NbtIo.readCompressed(new ByteArrayInputStream(level), NbtAccounter.unlimitedHeap())),
                    HostedWorlds.info(world, copy));
        }
        now.put(key, known);
        return known;
    }

    private static Level level(Path folder, Map<String, Level> now) throws IOException {
        Path file = folder.resolve("level.dat");
        String key = file + "/" + Files.getLastModifiedTime(file).toMillis();
        Level known = levels.get(key);
        if (known == null) known = level(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()));
        now.put(key, known);
        return known;
    }

    private static Level level(CompoundTag root) {
        CompoundTag data = root.getCompound("Data");
        return new Level(WorldCopies.clean(data.getString("LevelName")), Instant.ofEpochMilli(data.getLong("LastPlayed")));
    }
}
