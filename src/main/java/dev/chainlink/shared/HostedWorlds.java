package dev.chainlink.shared;

import dev.chainlink.core.mods.ModCheck;
import dev.chainlink.core.mods.ModSet;
import dev.chainlink.core.safety.WorldAllowList;
import dev.chainlink.core.world.SharedInfo;
import dev.chainlink.core.world.WorldStore;
import dev.chainlink.core.world.WorldSwap;
import dev.chainlink.core.world.WorldVersion;
import dev.chainlink.host.WorldAllowLists;
import dev.chainlink.mods.LocalMods;
import net.minecraft.FileUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Turns a copy of a shared world into the world itself in {@code saves}, so any member can host it. Before a world
 * that's already there is replaced, what's in it becomes a backup.
 */
public final class HostedWorlds {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/shared");

    private HostedWorlds() {}

    public enum Step {
        /** What's in {@code saves} is the newest version on this computer. */
        PLAY,
        /** The copy is newer, or the world isn't in {@code saves} yet. */
        UPDATE,
        /** Both were played separately. */
        CHOOSE,
        /** There's nothing here to open. */
        NOTHING
    }

    /**
     * @param folder    the world in {@code saves}, or null when there is none
     * @param mine      its version, or null
     * @param copy      the newest copy on this computer, or null
     * @param info      what came with the copy, or null when its host had an older Chain Link
     * @param missing   mods the copy needs that aren't installed
     * @param different mods the copy needs that are installed in another version
     */
    public record Check(UUID world, Path folder, WorldVersion mine, WorldStore.Copy copy, SharedInfo info, Step step,
                        List<String> missing, List<String> different) {
        public Instant copyMadeAt() {
            return copy.madeAt();
        }

        /** The versions on this computer that can be opened. */
        public List<WorldVersion> versions() {
            return Stream.of(mine, copy == null ? null : copy.version()).filter(java.util.Objects::nonNull).toList();
        }

        public String lastHost() {
            return info == null ? "?" : info.host().name();
        }
    }

    /** Which shared world this folder is, if it is one. */
    public static Optional<UUID> worldIn(Path folder) {
        try {
            return SharedWorldFile.read(folder).map(f -> f.version().world());
        } catch (IOException e) {
            LOG.warn("Couldn't read which shared world this is: {}", e.toString());
            return Optional.empty();
        }
    }

    /** Makes a copy of a shared world a shared world of its own, with the same friends. */
    public static void separate(Path world) throws IOException {
        Optional<SharedWorldFile> file = SharedWorldFile.read(world);
        if (file.isPresent()) new SharedWorldFile(WorldVersion.first(), file.get().members()).write(world);
    }

    private static Path saves() {
        return Minecraft.getInstance().getLevelSource().getBaseDir();
    }

    /**
     * Compares the world in {@code saves} with the newest copy. Completes on the client thread.
     *
     * @param folder the world's folder, or null to look for it
     */
    public static CompletableFuture<Check> check(UUID world, Path folder) {
        return onWorker(() -> look(world, folder != null ? folder : find(world)));
    }

    private static Check look(UUID world, Path folder) throws IOException {
        WorldVersion mine = folder == null ? null : SharedWorldFile.read(folder).orElseThrow().version();
        WorldStore.Copy copy = WorldCopies.store(world).latest().orElse(null);
        if (copy == null) return new Check(world, folder, mine, null, null, mine == null ? Step.NOTHING : Step.PLAY, List.of(), List.of());
        Step step = mine == null ? Step.UPDATE : switch (copy.version().relationTo(mine)) {
            case NEWER -> Step.UPDATE;
            case SPLIT -> Step.CHOOSE;
            case SAME, OLDER, OTHER_WORLD -> Step.PLAY;
        };
        SharedInfo info = info(world, copy).orElse(null);
        List<String> missing = List.of(), different = List.of();
        Optional<ModSet> mods = step == Step.PLAY || info == null ? Optional.empty() : ModSet.decode(info.mods());
        if (mods.isPresent()) {
            ModCheck.Result r = ModCheck.compare(mods.get(), LocalMods.get());
            missing = r.missing().stream().map(ModSet.Mod::name).toList();
            different = r.different().stream().map(d -> d.theirs().name() + " " + d.theirs().version()).toList();
        }
        return new Check(world, folder, mine, copy, info, step, missing, different);
    }

    /** What the copy's host wrote for the next one. */
    static Optional<SharedInfo> info(UUID world, WorldStore.Copy copy) {
        try {
            return WorldCopies.store(world).read(copy, SharedInfo.FILE, SharedInfo.MAX_BYTES)
                    .map(b -> SharedInfo.decode(new String(b, StandardCharsets.UTF_8)));
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("Couldn't read who shares this world: {}", e.toString());
            return Optional.empty();
        }
    }

    /** The world in {@code saves}, or null. */
    private static Path find(UUID world) throws IOException {
        return folders().get(world);
    }

    /** Every shared world in {@code saves}. When a folder was duplicated, the one that was played on. */
    static Map<UUID, Path> folders() throws IOException {
        Map<UUID, Path> found = new LinkedHashMap<>();
        Map<UUID, WorldVersion> best = new LinkedHashMap<>();
        if (!Files.isDirectory(saves())) return found;
        try (Stream<Path> folders = Files.list(saves())) {
            for (Path p : folders.toList()) {
                if (p.getFileName().toString().startsWith(".chainlink-")) continue;
                try {
                    var file = SharedWorldFile.read(p);
                    if (file.isEmpty()) continue;
                    WorldVersion v = file.get().version(), other = best.get(v.world());
                    if (other != null && v.relationTo(other) != WorldVersion.Relation.NEWER) continue;
                    best.put(v.world(), v);
                    found.put(v.world(), p);
                } catch (IOException damaged) {
                    LOG.debug("Skipping {}", p.getFileName());
                }
            }
        }
        return found;
    }

    /** Puts the newest copy in {@code saves}. Completes with the world's folder. */
    public static CompletableFuture<Path> useCopy(Check check) {
        return onWorker(() -> {
            WorldVersion copied = check.copy().version();
            return install(check, check.step() == Step.CHOOSE ? copied.after(check.mine()) : copied);
        });
    }

    /** Both were played separately, and the player continues with the one in {@code saves}. The copy is set aside. */
    public static CompletableFuture<Path> keepMine(Check check) {
        return onWorker(() -> {
            SharedWorldFile file = SharedWorldFile.read(check.folder()).orElseThrow();
            WorldCopies.store(check.world()).setAside(check.copy());
            new SharedWorldFile(check.mine().after(check.copy().version()), file.members()).write(check.folder());
            return check.folder();
        });
    }

    private static Path install(Check check, WorldVersion version) throws IOException {
        Files.createDirectories(saves());
        WorldStore store = WorldCopies.store(check.world());
        Path fresh = WorldSwap.fresh(saves());
        try {
            store.restore(check.copy(), fresh);
            NewerWorld.refuse(fresh);
            String name = prepare(fresh);
            Path folder = check.folder();
            if (folder != null) {
                backUp(store, folder, check.mine());
                keepOurs(folder, fresh);
            } else {
                folder = saves().resolve(FileUtil.findAvailableName(saves(), name, ""));
            }
            members(check, version).write(fresh);
            if (check.info() != null) WorldAllowLists.prepare(fresh, allowed(check.info()));
            WorldSwap.replace(folder, fresh);
            LOG.info("The shared world is ready to host (version {})", version.number());
            return folder;
        } finally {
            WorldSwap.delete(fresh);
        }
    }

    /** Usually there's a copy from when the world was last closed here. After a crash there isn't. */
    private static void backUp(WorldStore store, Path folder, WorldVersion mine) throws IOException {
        Instant played = Files.getLastModifiedTime(folder.resolve("level.dat")).toInstant();
        for (WorldStore.Copy c : store.copies()) {
            if (c.version().id().equals(mine.id()) && !c.madeAt().isBefore(played)) return;
        }
        store.captureAside(folder, mine);
    }

    /** Chain Link's own files about this world on this computer, which copies never hold. */
    private static void keepOurs(Path from, Path to) throws IOException {
        Path ours = from.resolve("chainlink"), target = Files.createDirectories(to.resolve("chainlink"));
        try (Stream<Path> files = Files.list(ours)) {
            for (Path f : files.filter(Files::isRegularFile).toList()) Files.copy(f, target.resolve(f.getFileName()));
        }
    }

    /** Everyone who may host, the last host included, so they get copies from us. */
    private static SharedWorldFile members(Check check, WorldVersion version) throws IOException {
        Map<UUID, String> members = new LinkedHashMap<>();
        if (check.info() != null) check.info().members().forEach(p -> members.put(p.id(), p.name()));
        else if (check.folder() != null) members.putAll(SharedWorldFile.read(check.folder()).orElseThrow().members());
        return new SharedWorldFile(version, members);
    }

    private static List<WorldAllowList.Player> allowed(SharedInfo info) {
        UUID me = Minecraft.getInstance().getUser().getProfileId();
        return Stream.concat(info.members().stream(), info.allowed().stream()).distinct().filter(p -> !p.id().equals(me))
                .map(p -> new WorldAllowList.Player(p.id(), p.name())).toList();
    }

    /**
     * Minecraft gives the player who opens a world whatever {@code level.dat} says the last host had. Without that
     * entry it uses each player's own file, which it also keeps for the host, so everyone gets their own inventory.
     *
     * @return the world's name
     */
    static String prepare(Path world) throws IOException {
        Path levelDat = world.resolve("level.dat");
        CompoundTag root = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap());
        CompoundTag data = root.getCompound("Data");
        if (data.contains("Player")) {
            CompoundTag host = data.getCompound("Player");
            if (host.hasUUID("UUID")) {
                Path own = world.resolve("playerdata").resolve(host.getUUID("UUID") + ".dat");
                if (!Files.exists(own)) {
                    Files.createDirectories(own.getParent());
                    NbtIo.writeCompressed(host, own);
                }
            }
            data.remove("Player");
            NbtIo.writeCompressed(root, levelDat);
        }
        Files.deleteIfExists(world.resolve("level.dat_old")); // it has the last host's things too
        return data.getString("LevelName");
    }

    // ---- the list in Singleplayer ----

    /** A shared world a friend hosted last, that isn't in {@code saves}. */
    public record Offered(UUID world, String name, String lastHost, Instant at) {}

    /** Completes on the client thread. */
    public static CompletableFuture<List<Offered>> offered() {
        return WorldCopies.list().thenCompose(worlds -> onWorker(() -> {
            UUID me = Minecraft.getInstance().getUser().getProfileId();
            List<Offered> out = new ArrayList<>();
            for (WorldCopies.World w : worlds) {
                Optional<WorldStore.Copy> newest = w.copies().stream().filter(c -> !c.separate()).findFirst();
                if (newest.isEmpty() || find(w.id()) != null) continue;
                Optional<SharedInfo> info = info(w.id(), newest.get());
                if (info.isEmpty() || info.get().host().id().equals(me)) continue;
                out.add(new Offered(w.id(), w.name(), info.get().host().name(), newest.get().madeAt()));
            }
            return out;
        }));
    }

    private interface Work<T> {
        T run() throws Exception;
    }

    private static <T> CompletableFuture<T> onWorker(Work<T> work) {
        CompletableFuture<T> done = new CompletableFuture<>();
        WorldCopies.WORKER.execute(() -> {
            try {
                T result = work.run();
                Minecraft.getInstance().execute(() -> done.complete(result));
            } catch (Throwable t) {
                LOG.error("Couldn't get a shared world ready", t);
                Minecraft.getInstance().execute(() -> done.completeExceptionally(t));
            }
        });
        return done;
    }
}
