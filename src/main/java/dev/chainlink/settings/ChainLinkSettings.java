package dev.chainlink.settings;

import dev.chainlink.core.settings.Settings;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/** The player's Chain Link settings, read once from {@code config/chainlink.properties} and saved on every change. */
public final class ChainLinkSettings {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/settings");
    private static Settings current;

    private ChainLinkSettings() {}

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("chainlink.properties");
    }

    public static synchronized Settings get() {
        if (current == null) {
            try {
                current = Settings.load(file());
            } catch (Throwable t) {
                LOG.warn("Couldn't read Chain Link settings, using defaults: {}", t.toString());
                current = Settings.DEFAULTS;
            }
        }
        return current;
    }

    /** Show Chain Link in the player's Discord status. */
    public static boolean discordStatus() {
        return get().discordStatus();
    }

    /** Pop up in game when a friend opens a world this player can join. */
    public static boolean hostingPopups() {
        return get().hostingPopups();
    }

    /** Let the player invite people to their world from the Discord app. */
    public static boolean discordInvites() {
        return get().discordInvites();
    }

    public static synchronized void set(Settings next) {
        current = next;
        try {
            next.save(file());
        } catch (Throwable t) {
            LOG.warn("Couldn't save Chain Link settings (they apply until the game closes): {}", t.toString());
        }
    }
}
