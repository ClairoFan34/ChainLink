package dev.chainlink.core.social;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Friends' Minecraft names, by Discord id, remembered from their Discord status so their head can still be drawn
 * while they're offline. Kept in a small text file on this computer only ({@code config/chainlink-heads.properties});
 * a Minecraft name is public, and nothing else about the friend is stored. Names the host typed for friends without
 * Chain Link are kept the same way, in a file of their own. Not thread safe: use from one thread.
 */
public final class KnownNames {
    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private final Map<Long, String> names = new TreeMap<>(Long::compareUnsigned);

    /** Reads the file. A missing or unreadable file, or a bad line, is skipped. */
    public static KnownNames load(Path file) {
        KnownNames out = new KnownNames();
        if (file == null || !Files.isRegularFile(file)) return out;
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            return out;
        }
        for (String key : p.stringPropertyNames()) {
            try {
                long id = Long.parseUnsignedLong(key.strip());
                String name = p.getProperty(key).strip();
                if (id != 0 && VALID_NAME.matcher(name).matches()) out.names.put(id, name);
            } catch (NumberFormatException skip) {
                // not a Discord id
            }
        }
        return out;
    }

    /** Everyone with a remembered name. */
    public java.util.Set<Long> ids() {
        return java.util.Set.copyOf(names.keySet());
    }

    public Optional<String> get(long discordId) {
        return Optional.ofNullable(names.get(discordId));
    }

    /** Remembers a friend's Minecraft name. True when this changed what is remembered (so it should be saved). */
    public boolean remember(long discordId, String minecraftName) {
        if (discordId == 0 || minecraftName == null || !VALID_NAME.matcher(minecraftName).matches()) return false;
        return !minecraftName.equals(names.put(discordId, minecraftName));
    }

    /** Forgets a friend's name. True when there was one (so it should be saved). */
    public boolean forget(long discordId) {
        return names.remove(discordId) != null;
    }

    public void save(Path file) throws IOException {
        save(file, "Chain Link: friends' Minecraft names by Discord id, for their heads while they're offline.");
    }

    /** Writes the file through a temporary copy, so a crash mid-write can't leave it half written. */
    public void save(Path file, String comment) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Properties p = new Properties();
        names.forEach((id, name) -> p.setProperty(Long.toUnsignedString(id), name));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer out = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            p.store(out, comment);
        }
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
