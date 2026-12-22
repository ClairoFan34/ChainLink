package dev.chainlink.discord;

import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/**
 * The command Discord runs to start the game when someone presses Discord's own Join button while Minecraft is closed. Works for
 * Prism Launcher (and MultiMC-style launchers) on Windows and macOS: the game's parent process is the launcher,
 * and the instance is the folder around the game directory. Other launchers can't start one instance directly, so
 * nothing is registered for them and joining needs the game running.
 */
final class LaunchCommand {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/discord");

    private LaunchCommand() {}

    static Optional<String> detect() {
        try {
            Path gameDir = Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
            Path instance = gameDir.getParent();
            if (instance == null || !Files.isRegularFile(instance.resolve("instance.cfg"))) return Optional.empty();
            Optional<String> launcher = ProcessHandle.current().parent().flatMap(p -> p.info().command());
            if (launcher.isEmpty()) return Optional.empty();
            String exe = launcher.get();
            String name = Path.of(exe).getFileName().toString().toLowerCase(Locale.ROOT);
            if (!(name.contains("prism") || name.contains("multimc") || name.contains("polymc"))) return Optional.empty();
            String id = instance.getFileName().toString();
            if (exe.contains("\"") || id.contains("\"")) return Optional.empty();
            return Optional.of("\"" + exe + "\" --launch \"" + id + "\"");
        } catch (Throwable t) {
            LOG.debug("Couldn't work out how to start this instance", t);
            return Optional.empty();
        }
    }
}
