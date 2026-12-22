package dev.chainlink.core.settings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SettingsTest {
    @TempDir
    Path dir;

    @Test
    void defaultsShowStatusAndSendMessageInvites() {
        assertTrue(Settings.DEFAULTS.discordStatus());
        assertTrue(Settings.DEFAULTS.messageInvites());
    }

    @Test
    void missingFileGivesDefaults() {
        assertEquals(Settings.DEFAULTS, Settings.load(dir.resolve("nope.properties")));
        assertEquals(Settings.DEFAULTS, Settings.load(null));
    }

    @Test
    void savesAndLoadsBack() throws Exception {
        Path f = dir.resolve("config").resolve("chainlink.properties");
        Settings s = new Settings(false, true);
        s.save(f);
        assertEquals(s, Settings.load(f));
        assertFalse(Files.exists(f.resolveSibling("chainlink.properties.tmp")));
        Settings.DEFAULTS.save(f); // overwrite
        assertEquals(Settings.DEFAULTS, Settings.load(f));
    }

    @Test
    void badValuesFallBackPerKey() throws Exception {
        Path f = dir.resolve("chainlink.properties");
        Files.writeString(f, "discordStatus = FALSE\ndiscordMessageInvites=maybe\n");
        assertEquals(new Settings(false, true), Settings.load(f));
    }

    @Test
    void withersChangeOneValue() {
        assertEquals(new Settings(false, true), Settings.DEFAULTS.withDiscordStatus(false));
        assertEquals(new Settings(true, false), Settings.DEFAULTS.withMessageInvites(false));
    }

    @Test
    void oneWorldBackupByDefaultAndOneToTenAllowed() throws Exception {
        assertEquals(1, Settings.DEFAULTS.worldBackups());
        assertEquals(1, Settings.DEFAULTS.withWorldBackups(0).worldBackups());
        assertEquals(10, Settings.DEFAULTS.withWorldBackups(99).worldBackups());
        Path f = dir.resolve("chainlink.properties");
        Settings five = Settings.DEFAULTS.withWorldBackups(5);
        five.save(f);
        assertEquals(five, Settings.load(f));
        assertEquals(5, five.withDiscordStatus(false).withMessageInvites(false).worldBackups());
        Files.writeString(f, "sharedWorldBackups=lots\n");
        assertEquals(1, Settings.load(f).worldBackups());
    }
}
