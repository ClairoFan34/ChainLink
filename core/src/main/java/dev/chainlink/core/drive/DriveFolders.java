package dev.chainlink.core.drive;

import dev.chainlink.core.drive.DriveClient.DriveFile;
import dev.chainlink.core.drive.DriveClient.DriveFileId;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Sorts the worlds in Drive into {@code Chain Link/<version or modpack>}. Folders are known by their notes, so the
 * player can rename or move them. Worlds are found by their own notes wherever they are, so this only affects what the
 * player sees in Drive. One thread at a time.
 */
public final class DriveFolders {
    static final String TOP = "Chain Link";
    /** Note on a folder: which one it is. */
    static final String FOLDER = "chainlinkFolder";
    private static final String FOLDER_KIND = "folder";
    /** Note on a world's file: the loader and Minecraft version it was sorted by, or {@link #BY_PLAYER}. */
    static final String SORTED = "sorted";
    static final String BY_PLAYER = "player";

    /** Folders made or found before, since Drive's search can lag behind. */
    private final Map<String, String> known = new HashMap<>();

    /**
     * Moves a world into its folder, once. It moves again only for another loader or Minecraft version, so a world the
     * player put elsewhere stays there, and two computers with different pack names don't move it back and forth.
     *
     * @param resort false to leave a world that was sorted before where it is, whatever its version
     */
    public void sort(DriveClient drive, DriveFile file, String folder, String game, boolean resort) throws IOException {
        String before = file.notes().get(SORTED);
        if (before != null && (!resort || before.equals(game) || before.equals(BY_PLAYER))) return;
        String top = folder(drive, "top", TOP, null);
        String into = folder(drive, hash(folder), folder, top);
        drive.move(new DriveFileId(file.id()), new DriveFileId(into), Map.of(SORTED, game));
    }

    /** The folders for worlds, without the {@code Chain Link} folder that holds them. */
    public List<DriveFile> all(DriveClient drive) throws IOException {
        return drive.list(SyncRecord.KIND, FOLDER_KIND).stream().filter(f -> !"top".equals(f.notes().get(FOLDER)))
                .sorted(Comparator.comparing((DriveFile f) -> f.name().toLowerCase(Locale.ROOT)).thenComparing(DriveFile::id))
                .toList();
    }

    /** Moves a world where the player says, making the folder if there is none by that name. It then stays there. */
    public void move(DriveClient drive, DriveFile file, String name) throws IOException {
        String into = null;
        for (DriveFile f : all(drive)) {
            if (f.name().equalsIgnoreCase(name)) {
                into = f.id();
                break;
            }
        }
        if (into == null) {
            String key = hash(name);
            // A folder that was renamed still answers to its old name's key.
            if (!drive.list(FOLDER, key).isEmpty()) key = UUID.randomUUID().toString();
            into = create(drive, key, name, folder(drive, "top", TOP, null));
        }
        drive.move(new DriveFileId(file.id()), new DriveFileId(into), Map.of(SORTED, BY_PLAYER));
    }

    private String create(DriveClient drive, String key, String name, String parent) throws IOException {
        String id = drive.createFolder(name, parent == null ? null : new DriveFileId(parent),
                Map.of(SyncRecord.KIND, FOLDER_KIND, FOLDER, key)).id();
        known.put(key, id);
        return id;
    }

    private String folder(DriveClient drive, String key, String name, String parent) throws IOException {
        String id = known.get(key);
        if (id != null) {
            try {
                drive.get(new DriveFileId(id));
                return id;
            } catch (DriveException e) {
                if (e.kind() != DriveException.Kind.MISSING) throw e;
            }
        }
        List<DriveFile> found = drive.list(FOLDER, key);
        if (found.isEmpty()) {
            // One the player renamed to this name, instead of a second one that looks the same.
            if (parent != null) {
                for (DriveFile f : all(drive)) if (f.name().equalsIgnoreCase(name)) return f.id();
            }
            return create(drive, key, name, parent);
        }
        // Two computers can make one at the same moment. Both then use the same one of the two.
        id = found.stream().map(DriveFile::id).min(Comparator.naturalOrder()).get();
        known.put(key, id);
        return id;
    }

    /** Short enough for a note, whatever the pack is called. */
    private static String hash(String name) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(name.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
