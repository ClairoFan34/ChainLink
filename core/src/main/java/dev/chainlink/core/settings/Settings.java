package dev.chainlink.core.settings;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Properties;

/**
 * The player's Chain Link choices, kept in a small text file ({@code config/chainlink.properties}) so they last
 * between games. Holds no secrets and nothing about friends.
 *
 * @param discordStatus show Chain Link (and an open world) in the player's Discord status. On by default.
 * @param hostingPopups show a pop-up in game when a friend opens a world this player can join. On by default.
 * @param discordInvites let the player send invites to their world from the Discord app. Off by default; the hosting
 *                       pop-ups don't need it.
 * @param worldBackups  how many past versions of each shared world to keep on this computer, 1 to 10. 1 by default.
 * @param copyMinutes   while hosting a shared world, how often friends' copies are updated during play, in minutes. 0, the
 *                      default, only updates them when the host leaves.
 */
public record Settings(boolean discordStatus, boolean hostingPopups, boolean discordInvites, int worldBackups, int copyMinutes) {
    public static final int MIN_BACKUPS = 1;
    public static final int MAX_BACKUPS = 10;
    /** What the player can pick for {@link #copyMinutes}. */
    public static final List<Integer> COPY_MINUTES = List.of(0, 5, 10, 20, 30);
    public static final Settings DEFAULTS = new Settings(true, true, false, MIN_BACKUPS, 0);

    static final String STATUS_KEY = "discordStatus";
    static final String POPUPS_KEY = "hostingPopups";
    static final String INVITES_KEY = "discordInvites";
    static final String BACKUPS_KEY = "sharedWorldBackups";
    static final String COPY_MINUTES_KEY = "sharedWorldCopyMinutes";

    public Settings {
        worldBackups = Math.max(MIN_BACKUPS, Math.min(MAX_BACKUPS, worldBackups));
        if (!COPY_MINUTES.contains(copyMinutes)) copyMinutes = 0;
    }

    public Settings withDiscordStatus(boolean on) {
        return new Settings(on, hostingPopups, discordInvites, worldBackups, copyMinutes);
    }

    public Settings withHostingPopups(boolean on) {
        return new Settings(discordStatus, on, discordInvites, worldBackups, copyMinutes);
    }

    public Settings withDiscordInvites(boolean on) {
        return new Settings(discordStatus, hostingPopups, on, worldBackups, copyMinutes);
    }

    /** Values outside 1 to 10 become the nearest allowed one. */
    public Settings withWorldBackups(int count) {
        return new Settings(discordStatus, hostingPopups, discordInvites, count, copyMinutes);
    }

    /** Anything that isn't in {@link #COPY_MINUTES} means off. */
    public Settings withCopyMinutes(int minutes) {
        return new Settings(discordStatus, hostingPopups, discordInvites, worldBackups, minutes);
    }

    /** Reads the file. Missing file, unreadable file or unknown values fall back to the defaults. */
    public static Settings load(Path file) {
        if (file == null || !Files.isRegularFile(file)) return DEFAULTS;
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            return DEFAULTS;
        }
        return new Settings(bool(p.getProperty(STATUS_KEY), DEFAULTS.discordStatus),
                bool(p.getProperty(POPUPS_KEY), DEFAULTS.hostingPopups),
                bool(p.getProperty(INVITES_KEY), DEFAULTS.discordInvites),
                whole(p.getProperty(BACKUPS_KEY), DEFAULTS.worldBackups),
                whole(p.getProperty(COPY_MINUTES_KEY), DEFAULTS.copyMinutes));
    }

    /** Writes the file through a temporary copy, so a crash mid-write can't leave it half written. */
    public void save(Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Properties p = new Properties();
        p.setProperty(STATUS_KEY, Boolean.toString(discordStatus));
        p.setProperty(POPUPS_KEY, Boolean.toString(hostingPopups));
        p.setProperty(INVITES_KEY, Boolean.toString(discordInvites));
        p.setProperty(BACKUPS_KEY, Integer.toString(worldBackups));
        p.setProperty(COPY_MINUTES_KEY, Integer.toString(copyMinutes));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer out = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            p.store(out, "Chain Link settings. Change them in game: Chain Link menu > Settings.");
        }
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static int whole(String raw, int fallback) {
        try {
            return raw == null ? fallback : Integer.parseInt(raw.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean bool(String raw, boolean fallback) {
        if (raw == null) return fallback;
        String v = raw.strip();
        if (v.equalsIgnoreCase("true")) return true;
        if (v.equalsIgnoreCase("false")) return false;
        return fallback;
    }
}
