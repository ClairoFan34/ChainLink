package dev.chainlink.discord;

import dev.chainlink.core.drive.PackName;
import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.social.GameTitle;
import dev.chainlink.core.social.PackIcon;
import dev.chainlink.core.social.Presence;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/** What this game is called in the Discord status, its icon, and where in it the player is. */
final class GameShown {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/discord");

    /** {@code icon} is a web address, or null when none is known. */
    record Game(String name, String about, String icon) {}

    private static volatile Game game;

    private GameShown() {}

    /** Worked out once. The icon may need the web, so it arrives a moment after the name. */
    static Game get(Minecraft mc) {
        if (game != null) return game;
        Path dir = mc.gameDirectory.toPath();
        String version = SharedConstants.getCurrentVersion().getName();
        PackName.Pack pack = PackName.find(dir, System.getenv());
        Game plain = new Game(GameTitle.name(pack, version), GameTitle.about(pack, version), null);
        game = plain;
        if (!pack.name().isEmpty()) {
            Thread lookup = new Thread(() -> {
                try {
                    PackIcon.find(dir, pack, PackIcon.web())
                            .ifPresent(url -> game = new Game(plain.name(), plain.about(), url));
                } catch (RuntimeException e) {
                    LOG.debug("Looking for the modpack's icon failed", e);
                }
            }, "Chain Link modpack icon");
            lookup.setDaemon(true);
            lookup.start();
        }
        return plain;
    }

    /** "with 2 friends", or "" when alone or outside a world. */
    static String company(Minecraft mc) {
        var connection = mc.getConnection();
        if (mc.level == null || connection == null) return "";
        var own = mc.getSingleplayerServer();
        // Our own world, one on this network, or one shared by a link: the host chose who is in it.
        var server = mc.getCurrentServer();
        boolean friends = own != null || server != null && (server.isLan()
                || JoinAddress.parse(server.ip).filter(a -> a.host().endsWith(".e4mc.link")).isPresent());
        int others = (own != null ? own.getPlayerCount() : connection.getOnlinePlayers().size()) - 1;
        return Presence.company(others, friends);
    }

    /** The dimension the player is in, or null outside a world. */
    static String dimension(Minecraft mc) {
        if (mc.level == null) return null;
        var id = mc.level.dimension().location();
        String key = "dimension." + id.getNamespace() + "." + id.getPath().replace('/', '.');
        String said = I18n.get(key); // the key itself when no language file has it
        return GameTitle.dimension(id.getNamespace(), id.getPath(), said.equals(key) ? null : said);
    }
}
