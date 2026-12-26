package dev.chainlink.core.drive;

import dev.chainlink.core.drive.DriveClient.DriveFile;
import dev.chainlink.core.drive.DriveClient.DriveFileId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DriveFoldersTest {
    @TempDir
    Path dir;
    private FakeDrive google;
    private DriveClient drive;
    private final DriveFolders folders = new DriveFolders();

    @BeforeEach
    void start() throws IOException {
        google = new FakeDrive(0);
        drive = new DriveClient(HttpClient.newHttpClient(), google.endpoints(), renew -> google.access, 1);
    }

    @AfterEach
    void stop() {
        google.close();
    }

    private DriveFile world(String name) throws IOException {
        Path f = Files.writeString(dir.resolve(name), name);
        return drive.upload(null, name + ".zip", Map.of("chainlink", "own-world"), f, n -> {}, () -> false);
    }

    private DriveFile now(DriveFile f) throws IOException {
        return drive.get(new DriveFileId(f.id()));
    }

    private String parent(String id) {
        List<String> parents = google.files.get(id).parents;
        assertEquals(1, parents.size());
        return parents.get(0);
    }

    private String path(DriveFile f) {
        String sub = parent(f.id()), top = parent(sub);
        assertEquals("root", parent(top));
        return google.files.get(top).name + "/" + google.files.get(sub).name;
    }

    @Test
    void sortsIntoOneFolderPerPackAndKeepsTheFile() throws IOException {
        DriveFile a = world("A"), b = world("B"), c = world("C");
        folders.sort(drive, a, "NeoForge 1.21.1", "NeoForge 1.21.1", false);
        new DriveFolders().sort(drive, b, "NeoForge 1.21.1", "NeoForge 1.21.1", false); // another computer
        folders.sort(drive, c, "Sky's pack (1.20.1)", "Forge 1.20.1", false);
        assertEquals("Chain Link/NeoForge 1.21.1", path(a));
        assertEquals(parent(a.id()), parent(b.id()));
        assertEquals("Chain Link/Sky's pack (1.20.1)", path(c));
        assertEquals(6, google.files.size()); // 3 worlds, 1 top folder, 2 subfolders
        assertEquals(3, drive.list("chainlink", "own-world").size());
        assertEquals(a.md5(), now(a).md5());
    }

    @Test
    void movesAgainOnlyForAnotherVersion() throws IOException {
        DriveFile a = world("A");
        folders.sort(drive, a, "Pack (1.20.1)", "Forge 1.20.1", true);
        String first = parent(a.id());
        folders.sort(drive, now(a), "Other name (1.20.1)", "Forge 1.20.1", true);
        folders.sort(drive, now(a), "NeoForge 1.21.1", "NeoForge 1.21.1", false);
        assertEquals(first, parent(a.id()));
        folders.sort(drive, now(a), "NeoForge 1.21.1", "NeoForge 1.21.1", true);
        assertEquals("Chain Link/NeoForge 1.21.1", path(a));
    }

    @Test
    void makesAFolderAgainAfterItWasDeleted() throws IOException {
        DriveFile a = world("A"), b = world("B");
        folders.sort(drive, a, "Pack", "Forge 1.20.1", false);
        String old = parent(a.id());
        drive.trash(new DriveFileId(old));
        folders.sort(drive, b, "Pack", "Forge 1.20.1", false);
        assertNotEquals(old, parent(b.id()));
        assertEquals("Chain Link/Pack", path(b));
    }

    @Test
    void thePlayersMoveStays() throws IOException {
        DriveFile a = world("A"), b = world("B");
        folders.sort(drive, a, "Pack", "Forge 1.20.1", true);
        folders.move(drive, now(a), "Old worlds");
        assertEquals("Chain Link/Old worlds", path(a));
        folders.sort(drive, now(a), "NeoForge 1.21.1", "NeoForge 1.21.1", true);
        assertEquals("Chain Link/Old worlds", path(a));
        folders.move(drive, b, "old WORLDS");
        assertEquals(parent(a.id()), parent(b.id()));
        assertEquals(List.of("Old worlds", "Pack"), folders.all(drive).stream().map(DriveFile::name).toList());
        assertEquals(parent(a.id()), now(a).parent());
    }

    @Test
    void aRenamedFolderStillGetsItsWorlds() throws IOException {
        DriveFile a = world("A"), b = world("B"), c = world("C");
        folders.sort(drive, a, "Pack", "Forge 1.20.1", false);
        drive.rename(new DriveFileId(parent(a.id())), "My pack");
        folders.sort(drive, b, "Pack", "Forge 1.20.1", false);
        assertEquals("Chain Link/My pack", path(b));
        folders.move(drive, c, "Pack"); // the old name is free for a new folder
        assertEquals("Chain Link/Pack", path(c));
    }

    @Test
    void usesAFolderRenamedToThePacksName() throws IOException {
        DriveFile a = world("A"), b = world("B");
        folders.move(drive, a, "Mine");
        drive.rename(new DriveFileId(parent(a.id())), "Pack");
        folders.sort(drive, b, "Pack", "Forge 1.20.1", false);
        assertEquals(parent(a.id()), parent(b.id()));
    }
}
