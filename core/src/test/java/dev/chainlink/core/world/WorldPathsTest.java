package dev.chainlink.core.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class WorldPathsTest {
    @ParameterizedTest
    @ValueSource(strings = {"level.dat", "region/r.-1.0.mca", "DIM-1/region/r.0.0.mca", "data/caf\u00e9 map.dat",
            "datapacks/My Pack.zip", "console/com10.txt"})
    void ordinaryWorldFilesAreSafe(String path) {
        assertTrue(WorldPaths.isSafe(path));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/etc/passwd", "../other/level.dat", "region/../../x", "./level.dat", "a//b", "region/",
            "C:/x", "C:x", "a\\..\\b", "what?.dat", "nul", "data/CON.dat", "com1.txt", "ends.", "ends ", "tab\t", "file:stream"})
    void pathsThatEscapeOrBreakAreRefused(String path) {
        assertFalse(WorldPaths.isSafe(path));
    }

    @Test
    void capitalsAndAccentFormsAreTheSameFile() {
        assertEquals(WorldPaths.key("Caf\u00e9.dat"), WorldPaths.key("cafe\u0301.DAT"));
    }

    @Test
    void privateAndSystemFilesStayHome() {
        assertFalse(WorldPaths.isShared("chainlink/allowed.json"));
        assertFalse(WorldPaths.isShared("ChainLink/allowed.json"));
        assertFalse(WorldPaths.isShared("session.lock"));
        assertFalse(WorldPaths.isShared("region/.DS_Store"));
        assertTrue(WorldPaths.isShared("chainlink-mod-data.dat"));
        assertFalse(WorldPaths.isJunk("chainlink/allowed.json")); // backups on this computer do keep it
    }
}
