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
    void defaultsShowStatusAndHostingPopups() {
        assertTrue(Settings.DEFAULTS.discordStatus());
        assertTrue(Settings.DEFAULTS.hostingPopups());
        assertFalse(Settings.DEFAULTS.discordInvites());
    }

    @Test
    void missingFileGivesDefaults() {
        assertEquals(Settings.DEFAULTS, Settings.load(dir.resolve("nope.properties")));
        assertEquals(Settings.DEFAULTS, Settings.load(null));
    }

    @Test
    void savesAndLoadsBack() throws Exception {
        Path f = dir.resolve("config").resolve("chainlink.properties");
        Settings s = new Settings(false, true, true, 1, 0);
        s.save(f);
        assertEquals(s, Settings.load(f));
        assertFalse(Files.exists(f.resolveSibling("chainlink.properties.tmp")));
        Settings.DEFAULTS.save(f); // overwrite
        assertEquals(Settings.DEFAULTS, Settings.load(f));
    }

    @Test
    void badValuesFallBackPerKey() throws Exception {
        Path f = dir.resolve("chainlink.properties");
        Files.writeString(f, "discordStatus = FALSE\nhostingPopups=maybe\n");
        assertEquals(new Settings(false, true, false, 1, 0), Settings.load(f));
    }

    @Test
    void oldInviteSettingDoesNotTurnDiscordInvitesOn() throws Exception {
        Path f = dir.resolve("chainlink.properties");
        Files.writeString(f, "discordStatus=true\ndiscordMessageInvites=true\n");
        assertFalse(Settings.load(f).discordInvites());
    }

    @Test
    void withersChangeOneValue() {
        assertEquals(new Settings(false, true, false, 1, 0), Settings.DEFAULTS.withDiscordStatus(false));
        assertEquals(new Settings(true, false, false, 1, 0), Settings.DEFAULTS.withHostingPopups(false));
        assertEquals(new Settings(true, true, true, 1, 0), Settings.DEFAULTS.withDiscordInvites(true));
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
        assertEquals(5, five.withDiscordStatus(false).withHostingPopups(false).worldBackups());
        Files.writeString(f, "sharedWorldBackups=lots\n");
        assertEquals(1, Settings.load(f).worldBackups());
    }

    @Test
    void copiesDuringPlayAreOffUnlessPicked(@TempDir Path dir) throws Exception {
        assertEquals(0, Settings.DEFAULTS.copyMinutes());
        assertEquals(0, Settings.DEFAULTS.withCopyMinutes(7).copyMinutes());
        Path f = dir.resolve("chainlink.properties");
        Settings ten = Settings.DEFAULTS.withCopyMinutes(10).withWorldBackups(3);
        ten.save(f);
        assertEquals(ten, Settings.load(f));
        Files.writeString(f, "sharedWorldCopyMinutes=-1\n");
        assertEquals(0, Settings.load(f).copyMinutes());
    }
}
