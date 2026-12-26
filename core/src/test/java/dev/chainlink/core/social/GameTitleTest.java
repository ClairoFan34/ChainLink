package dev.chainlink.core.social;

import dev.chainlink.core.drive.PackName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GameTitleTest {
    @Test
    void theModpackNamesTheGame() {
        PackName.Pack pack = new PackName.Pack("Society: Sunlit Valley", "3.2.1");
        assertEquals("Society: Sunlit Valley", GameTitle.name(pack, "1.20.1"));
        assertEquals("Society: Sunlit Valley 3.2.1", GameTitle.about(pack, "1.20.1"));
    }

    @Test
    void withoutAPackItIsMinecraft() {
        assertEquals("Minecraft 1.21.1", GameTitle.name(PackName.Pack.UNKNOWN, "1.21.1"));
        assertEquals("Minecraft 1.21.1", GameTitle.about(PackName.Pack.UNKNOWN, "1.21.1"));
    }

    @Test
    void dimensionsAreReadable() {
        assertEquals("The Nether", GameTitle.dimension("minecraft", "the_nether", null));
        assertEquals("Twilight Forest", GameTitle.dimension("twilightforest", "twilight_forest", null));
        assertEquals("Depths of the Sea", GameTitle.dimension("mod", "dims/depths_of_the_sea", null));
        assertEquals("Skull Cavern", GameTitle.dimension("society", "skull_cavern", null));
        assertEquals("Le Nether", GameTitle.dimension("minecraft", "the_nether", "Le Nether"));
    }
}
