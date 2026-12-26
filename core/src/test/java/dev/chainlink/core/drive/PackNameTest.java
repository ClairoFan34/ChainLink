package dev.chainlink.core.drive;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PackNameTest {
    @TempDir
    Path dir;

    private Path game(String path) throws IOException {
        return Files.createDirectories(dir.resolve(path));
    }

    private static String folder(Path game, Map<String, String> env) {
        return PackName.folder(game, env, "NeoForge", "1.21.1");
    }

    @Test
    void usesTheVersionWithoutAPack() throws IOException {
        assertEquals("NeoForge 1.21.1", folder(game(".minecraft"), Map.of()));
    }

    @Test
    void readsEachLauncher() throws IOException {
        assertEquals("Prism pack (1.21.1)", folder(game("x"), Map.of("INST_NAME", "Prism pack")));
        Path curse = game("curse");
        Files.writeString(curse.resolve("minecraftinstance.json"), "{\"name\":\"All the Mods\"}");
        assertEquals("All the Mods (1.21.1)", folder(curse, Map.of()));
        Path at = game("at");
        Files.writeString(at.resolve("instance.json"), "{\"launcher\":{\"name\":\"AT pack\"}}");
        assertEquals("AT pack (1.21.1)", folder(at, Map.of()));
        Path multi = game("inst/minecraft");
        Files.writeString(dir.resolve("inst/instance.cfg"), "[General]\nname=Skyblock 1.21.1\n");
        assertEquals("Skyblock 1.21.1", folder(multi, Map.of()), "the version isn't said twice");
        assertEquals("Cobblemon (1.21.1)", folder(game("ModrinthApp/profiles/Cobblemon"), Map.of()));
    }

    @Test
    void ignoresBrokenFiles() throws IOException {
        Path g = game("broken");
        Files.writeString(g.resolve("minecraftinstance.json"), "not json");
        assertEquals("NeoForge 1.21.1", folder(g, Map.of("INST_NAME", "  ")));
    }

    @Test
    void readsThePackVersionWhereTheLauncherSaysIt() throws IOException {
        Path curse = game("curse");
        Files.writeString(curse.resolve("minecraftinstance.json"), "{\"name\":\"ATM\",\"manifest\":{\"version\":\"2.45\"}}");
        assertEquals(new PackName.Pack("ATM", "2.45"), PackName.find(curse, Map.of()));
        Path prism = game("inst/minecraft");
        Files.writeString(dir.resolve("inst/instance.cfg"), "name=Sky\nManagedPackVersionName=1.3\n");
        assertEquals(new PackName.Pack("Sky", "1.3"), PackName.find(prism, Map.of()));
        assertEquals(PackName.Pack.UNKNOWN, PackName.find(game(".minecraft"), Map.of()));
        assertEquals(PackName.Pack.UNKNOWN, PackName.Pack.decode(PackName.Pack.UNKNOWN.encode()));
    }

    @Test
    void keepsNamesShortEnoughForDrive() {
        String name = PackName.find(dir, Map.of("INST_NAME", "é😀".repeat(100))).name();
        assertTrue(name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 100);
    }

    @Test
    void doesNotRepeatTheNameInTheVersion() throws IOException {
        Path g = game("sunlit/minecraft");
        Path cfg = dir.resolve("sunlit/instance.cfg");
        Files.writeString(cfg, "name=Society: Sunlit Valley\nManagedPackVersionName=4.2.3\n");
        assertEquals(new PackName.Pack("Society: Sunlit Valley", "4.2.3"), PackName.find(g, Map.of()));
        Files.writeString(cfg, "name=Society: Sunlit Valley\nManagedPackVersionName=Society: Sunlit Valley 4.2.3\n");
        assertEquals(new PackName.Pack("Society: Sunlit Valley", "4.2.3"), PackName.find(g, Map.of()));
    }

    @Test
    void keepsOnlyTheNumberFromATitle() {
        String name = "Society: Sunlit Valley";
        for (String title : new String[]{name + " 4.2.3 " + name, name + " " + name + " 4.2.3", "Society Sunlit Valley - 4.2.3",
                "Society-Sunlit-Valley-4.2.3", "Sunlit Valley for Forge 4.2.3"}) {
            assertEquals("4.2.3", new PackName.Pack(name, title).version(), title);
        }
        assertEquals("2.45-beta.1", new PackName.Pack("ATM", "2.45-beta.1").version());
        assertEquals("", new PackName.Pack(name, name).version());
        assertEquals(name + " (1.20.1)", PackName.folder(dir, Map.of("INST_NAME", name), "Forge", "1.20.1"));
    }

    @Test
    void saysADoubledNameOnce() throws Exception {
        String name = "Society: Sunlit Valley";
        Path g = game("Sunlit/minecraft");
        Files.writeString(g.getParent().resolve("instance.cfg"), "name=" + name + " " + name + " 4.2.3\nManagedPack=true\n"
                + "ManagedPackName=Society-Sunlit-Valley-4.2.3\nManagedPackVersionName=" + name + " 4.2.3\n");
        assertEquals(new PackName.Pack(name, "4.2.3"), PackName.find(g, Map.of()));
        assertEquals(name + " (1.20.1)", PackName.folder(g, Map.of(), "Forge", "1.20.1"));
        assertEquals("Duck Duck", new PackName.Pack("Duck Duck", "1.0").name());
        assertEquals("SkyFactory 4", new PackName.Pack("SkyFactory 4", "4.2.4").name());
    }
}
