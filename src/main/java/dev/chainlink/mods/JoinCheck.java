package dev.chainlink.mods;

import dev.chainlink.core.link.JoinAddress;
import dev.chainlink.core.mods.ModCheck;
import dev.chainlink.core.mods.ModSet;
import dev.chainlink.core.mods.StatusPing;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerRedirectHandler;
import net.minecraft.client.resources.language.I18n;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Compares mods with a friend's world before joining it. Asks the world itself, so it doesn't matter how the player
 * got the address. When the world doesn't say (it's offline, or its host has an older Chain Link), joining carries
 * on as if there were no check.
 */
public final class JoinCheck {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/mods");
    private static final int TIMEOUT_MS = 4000;
    private static final long PASS_MS = 120_000;

    /** The address that just passed, so connecting to it doesn't check again. Client thread only. */
    private static String passed;
    private static long passedAt;

    /** Differences the player joined with anyway, when joining could still work: not asked again until a restart. */
    private static final Set<ModCheck.Result> accepted = new HashSet<>();

    private JoinCheck() {}

    /** Checks, then runs {@code join} if the mods match or the player joins anyway. Client thread only. */
    public static void run(JoinAddress address, String worldName, Runnable join) {
        run(ServerAddress.parseString(address.serverAddress()), worldName, join);
    }

    /**
     * From {@code ConnectScreenMixin}: any connection about to start. Only e4mc addresses are checked, so ordinary
     * servers are left alone. Returns true when the check took over and will run {@code join} itself.
     */
    public static boolean beforeConnecting(ServerAddress address, String worldName, Runnable join) {
        String key = key(address);
        boolean pass = key.equals(passed) && Util.getMillis() - passedAt < PASS_MS;
        passed = null;
        if (pass || !address.getHost().endsWith(".e4mc.link")) return false;
        // Direct Connection calls every world "Minecraft Server".
        boolean named = worldName != null && !worldName.isBlank() && !worldName.equals(I18n.get("selectServer.defaultName"));
        run(address, named ? worldName : I18n.get("chainlink.mods.this_world"), join);
        return true;
    }

    private static void run(ServerAddress address, String worldName, Runnable join) {
        Minecraft mc = Minecraft.getInstance();
        Screen before = mc.screen;
        Runnable go = () -> {
            mc.setScreen(before);
            passed = key(address);
            passedAt = Util.getMillis();
            join.run();
        };
        Ask ask = new Ask(address, before);
        ModCheckScreen screen = new ModCheckScreen(before, worldName, result -> {
            if (!result.blocks()) accepted.add(result);
            go.run();
        }, ask::cancel);
        mc.setScreen(screen);
        ask.start(mods -> mc.execute(() -> {
            if (mc.screen != screen) return; // cancelled
            Optional<ModCheck.Result> result = mods.map(world -> ModCheck.compare(world, LocalMods.get()));
            if (result.isEmpty() || result.get().ok() || accepted.contains(result.get())) go.run();
            else screen.show(result.get());
        }));
    }

    private static String key(ServerAddress a) {
        return a.getHost() + ":" + a.getPort();
    }

    /** One question to a world, on its own thread. */
    private static final class Ask {
        private final ServerAddress address;
        private final Screen before;
        private final StatusPing ping = new StatusPing();

        Ask(ServerAddress address, Screen before) {
            this.before = before;
            this.address = address;
        }

        void start(Consumer<Optional<ModSet>> done) {
            Thread t = new Thread(() -> {
                Optional<ModSet> mods = Optional.empty();
                try (ping) {
                    ServerAddress to = ServerRedirectHandler.createDnsSrvRedirectHandler().lookupRedirect(address).orElse(address);
                    mods = OtherVersion.read(ping.ask(address.getHost(), address.getPort(),
                            new InetSocketAddress(to.getHost(), to.getPort()),
                            SharedConstants.getCurrentVersion().getProtocolVersion(), TIMEOUT_MS), before);
                    if (mods.isEmpty()) LOG.info("This world doesn't list its mods; joining without the check");
                } catch (Throwable e) {
                    LOG.info("Couldn't ask the world for its mods; joining without the check ({})", e.getClass().getSimpleName());
                }
                done.accept(mods);
            }, "Chain Link mod check");
            t.setDaemon(true);
            t.start();
        }

        void cancel() {
            ping.close();
        }
    }
}
