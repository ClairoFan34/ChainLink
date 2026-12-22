package dev.chainlink.core.world;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Past versions of one shared world on this computer, as plain copies of the world folder. They live outside
 * Minecraft's {@code saves} folder, so they don't show up as worlds.
 *
 * <p>A backup is built under a temporary name and only then given its real one, so a crash or a full disk never
 * leaves a half backup that looks complete. Old backups are removed only after the new one is finished.
 */
public final class WorldBackups {
    private static final Pattern NAME = Pattern.compile("(\\d{6,9})-(\\d{8}T\\d{6}Z)");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final String PARTIAL = ".partial-";

    /** One finished backup. */
    public record Backup(Path folder, int order, Instant madeAt) {}

    private final Path regular;
    private final Path separate;
    private final Clock clock;

    public WorldBackups(Path backupsFolder, UUID world, Clock clock) {
        Path home = backupsFolder.resolve(world.toString());
        this.regular = home.resolve("backups");
        this.separate = home.resolve("separate");
        this.clock = clock;
    }

    /** Copies the world, then removes the oldest backups until {@code keep} are left. The world must be closed or saved. */
    public synchronized Backup create(Path world, int keep) throws IOException {
        if (keep < 1) throw new IllegalArgumentException("Keep at least one backup");
        Backup made = copy(world, regular);
        List<Backup> all = list();
        for (Backup old : all.subList(Math.min(keep, all.size()), all.size())) remove(old);
        return made;
    }

    /** Sets aside a version that was played separately and not chosen. Never removed automatically. */
    public synchronized Backup keepSeparate(Path world) throws IOException {
        return copy(world, separate);
    }

    /** Regular backups, newest first. */
    public List<Backup> list() throws IOException {
        return list(regular);
    }

    /** Versions set aside by {@link #keepSeparate}, newest first. */
    public List<Backup> listSeparate() throws IOException {
        return list(separate);
    }

    /** Copies a backup out as a new world folder, which must not exist yet. The backup stays. */
    public synchronized void restore(Backup backup, Path newWorld) throws IOException {
        if (Files.exists(newWorld)) throw new IOException("There is already something at " + newWorld);
        Path parent = newWorld.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path partial = Files.createTempDirectory(parent, PARTIAL);
        try {
            copyFiles(backup.folder(), partial);
            Files.move(partial, newWorld);
        } catch (IOException | RuntimeException e) {
            deleteQuietly(partial);
            throw e;
        }
    }

    private Backup copy(Path world, Path into) throws IOException {
        Files.createDirectories(into);
        removeLeftovers(into);
        List<Backup> before = list(into);
        // Counted, not timed: a computer clock that jumps back must not make the newest backup look oldest.
        int order = before.isEmpty() ? 1 : before.get(0).order() + 1;
        Instant now = clock.instant();
        Path partial = Files.createTempDirectory(into, PARTIAL);
        try {
            copyFiles(world, partial);
            Path done = into.resolve(String.format(java.util.Locale.ROOT, "%06d-%s", order, TIME.format(now)));
            Files.move(partial, done);
            return new Backup(done, order, Instant.ofEpochSecond(now.getEpochSecond()));
        } catch (IOException | RuntimeException e) {
            deleteQuietly(partial);
            throw e;
        }
    }

    private static void copyFiles(Path from, Path to) throws IOException {
        List<String> files = WorldFiles.list(from);
        long need = 0;
        for (String path : files) need += Files.size(from.resolve(path));
        if (Files.getFileStore(to).getUsableSpace() < need) throw new IOException("Not enough free disk space");
        for (String path : files) {
            Path target = to.resolve(path);
            Files.createDirectories(target.getParent());
            Files.copy(from.resolve(path), target, StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    private static List<Backup> list(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        List<Backup> out = new ArrayList<>();
        try (Stream<Path> found = Files.list(folder)) {
            for (Path p : found.toList()) {
                Matcher m = NAME.matcher(p.getFileName().toString());
                if (!m.matches() || !Files.isDirectory(p)) continue;
                try {
                    out.add(new Backup(p, Integer.parseInt(m.group(1)), TIME.parse(m.group(2), Instant::from)));
                } catch (java.time.DateTimeException notOurs) {
                    // a folder someone else made: leave it alone
                }
            }
        }
        out.sort(Comparator.comparingInt(Backup::order).reversed());
        return List.copyOf(out);
    }

    /** Renamed first, so a backup that is only half deleted never looks complete. Retried with the next backup. */
    private static void remove(Backup old) {
        try {
            Path going = old.folder().resolveSibling(PARTIAL + old.folder().getFileName());
            Files.move(old.folder(), going);
            deleteQuietly(going);
        } catch (IOException inUse) {
            // Windows won't move a folder with an open file; the next backup tries again
        }
    }

    private static void removeLeftovers(Path folder) throws IOException {
        try (Stream<Path> found = Files.list(folder)) {
            for (Path p : found.toList()) if (p.getFileName().toString().startsWith(PARTIAL)) deleteQuietly(p);
        }
    }

    private static void deleteQuietly(Path folder) {
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                    if (e != null) throw e;
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException later) {
            // still marked as partial, so removeLeftovers gets it next time
        }
    }
}
