package dev.chainlink.shared;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.chainlink.core.world.WorldVersion;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What makes a world a shared one: which version it is and who gets copies. Kept in the world's own folder
 * ({@code <world>/chainlink/shared.json}). That folder is never part of the copies friends get.
 *
 * @param members Minecraft accounts that get a copy, with their names
 */
record SharedWorldFile(WorldVersion version, Map<UUID, String> members) {
    SharedWorldFile {
        members = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(members));
    }

    private static Path file(Path world) {
        return world.resolve("chainlink").resolve("shared.json");
    }

    /** Empty when the world isn't shared. A damaged file throws, so it isn't quietly replaced. */
    static Optional<SharedWorldFile> read(Path world) throws IOException {
        Path f = file(world);
        if (!Files.isRegularFile(f)) return Optional.empty();
        try {
            JsonObject o = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            Map<UUID, String> members = new LinkedHashMap<>();
            for (JsonElement e : o.getAsJsonArray("members")) {
                JsonObject m = e.getAsJsonObject();
                members.put(UUID.fromString(m.get("id").getAsString()), m.get("name").getAsString());
            }
            return Optional.of(new SharedWorldFile(WorldVersion.decode(o.get("version").getAsString()), members));
        } catch (RuntimeException bad) {
            throw new IOException("Damaged " + f, bad);
        }
    }

    void write(Path world) throws IOException {
        JsonArray list = new JsonArray();
        members.forEach((id, name) -> {
            JsonObject m = new JsonObject();
            m.addProperty("id", id.toString());
            m.addProperty("name", name);
            list.add(m);
        });
        JsonObject o = new JsonObject();
        o.addProperty("version", version.encode());
        o.add("members", list);
        Path f = file(world);
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling("shared.json.tmp");
        Files.writeString(tmp, o.toString(), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Stops sharing, but remembers which world this is, so turning it on again continues the same copies. */
    void turnOff(Path world) throws IOException {
        Path off = offFile(world);
        Files.createDirectories(off.getParent());
        Files.writeString(off, version.encode(), StandardCharsets.UTF_8);
        Files.deleteIfExists(file(world));
    }

    /** For a world that isn't shared: shared again, or for the first time. Nobody is picked yet. */
    static SharedWorldFile turnOn(Path world) throws IOException {
        Path off = offFile(world);
        WorldVersion version = WorldVersion.first();
        if (Files.isRegularFile(off)) {
            try {
                version = WorldVersion.decode(Files.readString(off, StandardCharsets.UTF_8)).next();
            } catch (IllegalArgumentException damaged) {
                // Start over as a new shared world.
            }
        }
        SharedWorldFile file = new SharedWorldFile(version, Map.of());
        file.write(world);
        return file;
    }

    private static Path offFile(Path world) {
        return world.resolve("chainlink").resolve("shared-off.txt");
    }
}
