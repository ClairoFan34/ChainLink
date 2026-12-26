package dev.chainlink.core.social;

import dev.chainlink.core.drive.PackName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackIconTest {
    @TempDir
    Path tmp;

    private final List<URI> asked = new ArrayList<>();
    private static final PackName.Pack PACK = new PackName.Pack("Society: Sunlit Valley", "");
    private static final String SEARCH = """
            {"hits":[{"title":"Society: Sunlit Valley Extra","icon_url":"https://cdn.example/other.png"},
                     {"title":"Society - Sunlit Valley","icon_url":"https://cdn.example/pack.png"}]}""";

    private Optional<String> find(Path gameDir, String answer) {
        return PackIcon.find(gameDir, PACK, uri -> {
            asked.add(uri);
            if (answer == null) throw new IOException("offline");
            return answer;
        });
    }

    private Path prism(String cfg) throws IOException {
        Path instance = Files.createDirectories(tmp.resolve("instance"));
        Files.writeString(instance.resolve("instance.cfg"), cfg);
        return Files.createDirectories(instance.resolve("minecraft"));
    }

    @Test
    void curseForgeGivesTheAddressItself() throws IOException {
        Files.writeString(tmp.resolve("minecraftinstance.json"),
                "{\"installedModpack\":{\"thumbnailUrl\":\"https://media.forgecdn.net/a.png\"}}");
        assertEquals("https://media.forgecdn.net/a.png", find(tmp, null).orElseThrow());
        assertTrue(asked.isEmpty());
    }

    @Test
    void prismFromModrinthIsLookedUpById() throws IOException {
        Path game = prism("[General]\nManagedPack=true\nManagedPackType=modrinth\nManagedPackID=FpghCeHO\n");
        assertEquals("https://cdn.example/i.png", find(game, "{\"icon_url\":\"https://cdn.example/i.png\"}").orElseThrow());
        assertEquals("https://api.modrinth.com/v2/project/FpghCeHO", asked.get(0).toString());
    }

    @Test
    void otherwiseOnlyAPackWithTheSameNameCounts() throws IOException {
        Path game = prism("[General]\nManagedPack=true\nManagedPackType=flame\nManagedPackID=123\n");
        assertEquals("https://cdn.example/pack.png", find(game, SEARCH).orElseThrow());
        assertTrue(find(game, "{\"hits\":[]}").isEmpty());
        assertTrue(find(game, null).isEmpty());
    }

    @Test
    void thePlayersOwnInstanceNameIsNotSent() throws IOException {
        Path game = prism("[General]\nname=My things\n");
        assertTrue(find(game, SEARCH).isEmpty());
        assertTrue(asked.isEmpty());
    }

    @Test
    void onlyWebAddressesAreUsed() throws IOException {
        Files.writeString(tmp.resolve("minecraftinstance.json"),
                "{\"installedModpack\":{\"thumbnailUrl\":\"file:///C:/Users/someone/icon.png\"}}");
        assertTrue(find(tmp, "{\"hits\":[]}").isEmpty());
    }
}
