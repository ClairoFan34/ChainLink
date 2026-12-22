package dev.chainlink.core.social;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** A set of Discord ids kept in a small text file, one per line. Not thread safe: use from one thread. */
public final class IdSet {
    private final Set<Long> ids = new TreeSet<>(Long::compareUnsigned);

    /** Reads the file. A missing or unreadable file, or a bad line, is skipped. */
    public static IdSet load(Path file) {
        IdSet out = new IdSet();
        if (file == null || !Files.isRegularFile(file)) return out;
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return out;
        }
        for (String line : lines) {
            try {
                out.add(Long.parseUnsignedLong(line.strip()));
            } catch (NumberFormatException skip) {
                // not an id
            }
        }
        return out;
    }

    public boolean contains(long id) {
        return ids.contains(id);
    }

    /** True when this changed the set (so it should be saved). */
    public boolean add(long id) {
        return id != 0 && ids.add(id);
    }

    /** True when this changed the set (so it should be saved). */
    public boolean remove(long id) {
        return ids.remove(id);
    }

    /** Writes the file through a temporary copy, so a crash mid-write can't leave it half written. */
    public void save(Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        List<String> lines = new ArrayList<>();
        for (long id : ids) lines.add(Long.toUnsignedString(id));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(tmp, lines, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
