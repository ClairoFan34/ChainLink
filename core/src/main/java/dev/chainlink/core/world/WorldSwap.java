package dev.chainlink.core.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** Replaces a world folder with a newer one, so that a crash at any moment leaves one of the two complete. */
public final class WorldSwap {
    private static final String NEW = ".chainlink-new-", OLD = ".chainlink-old-";

    private WorldSwap() {}

    /** A name next to the worlds for a folder that is still being written. */
    public static Path fresh(Path saves) {
        return saves.resolve(NEW + UUID.randomUUID());
    }

    /** Puts {@code fresh} in place of {@code world}, which may not exist yet. */
    public static void replace(Path world, Path fresh) throws IOException {
        Path old = world.resolveSibling(OLD + world.getFileName());
        if (Files.exists(old)) WorldStore.deleteTree(old);
        boolean had = Files.exists(world);
        if (had) Files.move(world, old);
        try {
            Files.move(fresh, world);
        } catch (IOException e) {
            if (had) Files.move(old, world);
            throw e;
        }
        if (had) WorldStore.deleteTree(old);
    }

    /** Tidies up after a crash: puts a world back whose replacement never arrived, and removes leftovers. */
    public static void recover(Path saves) throws IOException {
        if (!Files.isDirectory(saves)) return;
        List<Path> all;
        try (Stream<Path> found = Files.list(saves)) {
            all = found.toList();
        }
        for (Path p : all) {
            String name = p.getFileName().toString();
            if (name.startsWith(OLD)) {
                Path world = saves.resolve(name.substring(OLD.length()));
                if (Files.exists(world)) WorldStore.deleteTree(p);
                else Files.move(p, world);
            } else if (name.startsWith(NEW)) {
                WorldStore.deleteTree(p);
            }
        }
    }

    /** Removes a folder that isn't needed any more. */
    public static void delete(Path folder) {
        if (Files.exists(folder)) WorldStore.deleteTree(folder);
    }
}
