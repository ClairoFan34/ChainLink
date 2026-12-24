package dev.chainlink.upgrade;

import dev.chainlink.core.world.SharedInfo;
import dev.chainlink.core.world.WorldCopy;
import dev.chainlink.core.world.WorldSwap;
import dev.chainlink.shared.HostedWorlds;
import net.minecraft.FileUtil;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.DirectoryLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * Moves worlds from an older Minecraft to this one. The original is only read: a copy goes into {@code saves}, and
 * Minecraft upgrades that copy as it's played, with {@link OldItems} for what it misses.
 *
 * <p>The copy is a world of its own. Friends' copies and Google Drive stay with the original, because the computers
 * still on the older Minecraft couldn't open an upgraded version.
 */
public final class WorldUpgrade {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/upgrade");
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Chain Link world upgrade");
        t.setDaemon(true);
        return t;
    });

    private volatile int percent;
    private volatile boolean cancelled;

    /** The world is open in another Minecraft, so a copy of it could be broken. */
    public static final class InUse extends IOException {
        private InUse() {
            super("The world is open");
        }
    }

    /** The finished copy. */
    public record Done(String folder, String name) {}

    // ---- finding them ----

    private static Path saves() {
        return Minecraft.getInstance().getLevelSource().getBaseDir();
    }

    /**
     * Old worlds in this game, and in the other game folders that launchers keep next to it. Last played first.
     * Completes on the client thread.
     *
     * @param more folders the player gave: worlds, or folders with worlds in them
     */
    public static CompletableFuture<List<OldWorld>> find(Collection<Path> more) {
        Path saves = saves(), game = Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
        List<Path> given = List.copyOf(more);
        return CompletableFuture.supplyAsync(() -> {
            Set<Path> places = new LinkedHashSet<>(given);
            for (Path p : given) places.add(p.resolve("saves"));
            places.add(saves);
            places.addAll(otherSaves(game));
            Map<Path, OldWorld> out = new LinkedHashMap<>();
            for (Path place : places) {
                for (Path folder : candidates(place)) {
                    if (folder.getFileName() == null || folder.getFileName().toString().startsWith(".chainlink-")) continue;
                    Path key = folder.toAbsolutePath().normalize();
                    if (!out.containsKey(key)) OldWorld.in(key).ifPresent(w -> out.put(key, w));
                }
            }
            return out.values().stream().sorted(Comparator.comparingLong(OldWorld::lastPlayed).reversed()).toList();
        }, WORKER).thenApplyAsync(l -> l, Minecraft.getInstance());
    }

    private static List<Path> candidates(Path place) {
        List<Path> out = new ArrayList<>();
        out.add(place);
        out.addAll(folders(place));
        return out;
    }

    /**
     * CurseForge, Modrinth and others keep each game in its own folder, all in one place. Prism and MultiMC have one
     * more folder in between. The official launcher has one for everything.
     */
    static List<Path> otherSaves(Path game) {
        List<Path> out = new ArrayList<>();
        Path all = game.getParent();
        if (all != null) for (Path other : folders(all)) out.add(other.resolve("saves"));
        String name = String.valueOf(game.getFileName());
        if (all != null && all.getParent() != null && (name.equals("minecraft") || name.equals(".minecraft"))) {
            for (Path other : folders(all.getParent())) {
                out.add(other.resolve("minecraft").resolve("saves"));
                out.add(other.resolve(".minecraft").resolve("saves"));
            }
        }
        Path home = Path.of(System.getProperty("user.home", "."));
        String appData = System.getenv("APPDATA");
        if (appData != null) out.add(Path.of(appData, ".minecraft", "saves"));
        out.add(home.resolve("Library").resolve("Application Support").resolve("minecraft").resolve("saves"));
        return out;
    }

    private static List<Path> folders(Path in) {
        if (!Files.isDirectory(in)) return List.of();
        try (Stream<Path> found = Files.list(in)) {
            return found.filter(Files::isDirectory).toList();
        } catch (IOException | RuntimeException e) {
            LOG.debug("Can't look in {}", in);
            return List.of();
        }
    }

    // ---- upgrading ----

    /** This computer's list of who may join goes along, and who gets copies. Nothing else of Chain Link's does. */
    private static boolean goesAlong(String path) {
        return !path.startsWith("chainlink/") && !path.equals(SharedInfo.FILE)
                || path.equals("chainlink/allowed.json") || path.equals("chainlink/shared.json");
    }

    /** Completes on the client thread with the size of the copy in bytes. */
    public static CompletableFuture<Long> size(OldWorld world) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return WorldCopy.size(world.folder(), WorldUpgrade::goesAlong);
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, WORKER).thenApplyAsync(s -> s, Minecraft.getInstance());
    }

    /** Makes the copy that Minecraft then upgrades. Completes on the client thread. */
    public CompletableFuture<Done> start(OldWorld world) {
        Path saves = saves();
        CompletableFuture<Done> done = new CompletableFuture<>();
        WORKER.execute(() -> {
            try {
                Done result = copy(world, saves);
                Minecraft.getInstance().execute(() -> done.complete(result));
            } catch (Throwable t) {
                if (!cancelled) LOG.error("Couldn't copy a world to upgrade it", t);
                Minecraft.getInstance().execute(() -> done.completeExceptionally(t));
            }
        });
        return done;
    }

    private Done copy(OldWorld world, Path saves) throws IOException {
        if (Files.exists(world.folder().resolve(DirectoryLock.LOCK_FILE)) && DirectoryLock.isLocked(world.folder())) throw new InUse();
        Files.createDirectories(saves);
        Path fresh = WorldSwap.fresh(saves);
        try {
            long size = Math.max(1, WorldCopy.size(world.folder(), WorldUpgrade::goesAlong));
            WorldCopy.copy(world.folder(), fresh, WorldUpgrade::goesAlong, n -> percent = (int) (n * 100 / size), () -> cancelled);
            String name = world.name() + " (" + SharedConstants.getCurrentVersion().getName() + ")";
            String folder = FileUtil.findAvailableName(saves, name, "");
            if (folder.startsWith(name)) name = folder; // a second copy ends in (1), and its name should too
            Path levelDat = fresh.resolve("level.dat");
            CompoundTag root = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap());
            root.getCompound("Data").putString("LevelName", name);
            NbtIo.writeCompressed(root, levelDat);
            HostedWorlds.separate(fresh);
            Path mark = fresh.resolve("chainlink").resolve(OldWorld.MARK);
            Files.createDirectories(mark.getParent());
            Files.writeString(mark, "Copied from a Minecraft " + world.version() + " world\n", StandardCharsets.UTF_8);
            if (cancelled) throw new IOException("Cancelled");
            WorldSwap.replace(saves.resolve(folder), fresh);
            LOG.info("Copied a Minecraft {} world to upgrade it", world.version());
            return new Done(folder, name);
        } finally {
            WorldSwap.delete(fresh);
        }
    }

    public int percent() {
        return percent;
    }

    /** Stops it, and removes what was copied so far. */
    public void cancel() {
        cancelled = true;
    }
}
