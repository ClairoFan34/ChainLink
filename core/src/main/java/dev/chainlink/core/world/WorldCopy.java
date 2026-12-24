package dev.chainlink.core.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.Predicate;

/** Copies a whole world folder, only ever reading the original. */
public final class WorldCopy {
    private WorldCopy() {}

    /** What {@link #copy} would copy, in bytes. */
    public static long size(Path world, Predicate<String> wanted) throws IOException {
        long total = 0;
        for (String path : WorldFiles.list(world)) if (wanted.test(path)) total += Files.size(world.resolve(path));
        return total;
    }

    /**
     * Copies into a new folder, which must not exist yet. When it fails or is cancelled the folder is removed again.
     *
     * @param wanted    which files to copy, by their path in the world with {@code /}
     * @param done      told how many bytes were copied so far, after each file
     * @param cancelled checked before each file
     */
    public static void copy(Path world, Path to, Predicate<String> wanted, LongConsumer done, BooleanSupplier cancelled)
            throws IOException {
        List<String> files = WorldFiles.list(world).stream().filter(wanted).toList();
        Files.createDirectory(to);
        try {
            long room = Files.getFileStore(to).getUsableSpace() - WorldStore.KEEP_FREE;
            if (size(world, wanted) > room) throw new IOException("Not enough free disk space");
            long copied = 0;
            for (String path : files) {
                if (cancelled.getAsBoolean()) throw new IOException("Cancelled");
                Path target = to.resolve(path);
                Files.createDirectories(target.getParent());
                Files.copy(world.resolve(path), target);
                done.accept(copied += Files.size(target));
            }
        } catch (IOException | RuntimeException e) {
            WorldStore.deleteTree(to);
            throw e;
        }
    }
}
