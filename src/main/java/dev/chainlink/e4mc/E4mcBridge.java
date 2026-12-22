package dev.chainlink.e4mc;

import dev.chainlink.core.link.E4mcAnnouncement;
import dev.chainlink.core.link.JoinAddress;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * THE ONLY PLACE that knows how e4mc works internally. e4mc has no add-on API, so if a future e4mc
 * release changes, this is the one file to replace.
 *
 * <p>Two read-only signals, neither of which modifies e4mc or its tunnel:
 * <ol>
 *   <li><b>Address</b>: e4mc announces the address with a translatable chat message
 *       ({@value E4mcAnnouncement#DOMAIN_ASSIGNED_KEY}) whose "copy" click action holds the domain.
 *       We read it as the message is added to the chat (it is still shown as normal).</li>
 *   <li><b>Liveness</b>: {@code link.e4mc.E4mcClient.session} is a public static field, and the session
 *       has a public {@code state} enum (STARTING, STARTED, UNHEALTHY, STOPPING, STOPPED). Read by reflection.</li>
 * </ol>
 * Every method here catches everything: a mismatch with e4mc must never crash the game.
 */
public final class E4mcBridge {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/e4mc");
    private static final String CLIENT_CLASS = "link.e4mc.E4mcClient";
    private static final int MAX_NODES = 256;

    /** What reflection told us about e4mc's tunnel. */
    public enum Tunnel { RUNNING, STOPPED, UNKNOWN }

    private static volatile boolean reflectionBroken;
    private static Field sessionField;
    private static Field stateField;

    private E4mcBridge() {}

    /**
     * Called for every chat line added on this client. Returns the address when the line is e4mc's
     * announcement for <i>our own</i> opened world.
     */
    public static Optional<JoinAddress> readAnnouncement(Component message) {
        try {
            if (message == null || !hostingOwnPublishedWorld()) return Optional.empty();
            List<String> keys = new ArrayList<>();
            List<String> copyValues = new ArrayList<>();
            collect(message, keys, copyValues, new int[]{0});
            Optional<JoinAddress> address = E4mcAnnouncement.extract(keys, copyValues);
            if (address.isPresent() && tunnelState() == Tunnel.STOPPED) {
                return Optional.empty(); // a stale or spoofed line while e4mc says nothing is running
            }
            return address;
        } catch (Throwable t) {
            LOG.debug("Could not read a chat line for the e4mc address", t);
            return Optional.empty();
        }
    }

    /**
     * Only trust the announcement while we host our own world opened to LAN. A remote server can send any
     * chat it likes, including a fake e4mc line, so lines received while playing elsewhere are ignored.
     */
    private static boolean hostingOwnPublishedWorld() {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        return server != null && server.isPublished();
    }

    private static void collect(Component c, List<String> keys, List<String> copyValues, int[] budget) {
        if (c == null || budget[0]++ > MAX_NODES) return;
        ClickEvent click = c.getStyle().getClickEvent();
        if (click != null && click.getAction() == ClickEvent.Action.COPY_TO_CLIPBOARD) {
            copyValues.add(click.getValue());
        }
        if (c.getContents() instanceof TranslatableContents tc) {
            keys.add(tc.getKey());
            for (Object arg : tc.getArgs()) {
                if (arg instanceof Component argComponent) collect(argComponent, keys, copyValues, budget);
            }
        }
        for (Component sibling : c.getSiblings()) collect(sibling, keys, copyValues, budget);
    }

    /** Reads e4mc's session state. UNKNOWN when e4mc's internals don't look as expected. */
    public static Tunnel tunnelState() {
        if (reflectionBroken) return Tunnel.UNKNOWN;
        try {
            if (sessionField == null) {
                Class<?> client = Class.forName(CLIENT_CLASS, false, E4mcBridge.class.getClassLoader());
                sessionField = client.getField("session");
            }
            Object session = sessionField.get(null);
            if (session == null) return Tunnel.STOPPED;
            if (stateField == null) stateField = session.getClass().getField("state");
            Object state = stateField.get(session);
            String name = state instanceof Enum<?> e ? e.name() : String.valueOf(state);
            return switch (name) {
                case "STOPPING", "STOPPED" -> Tunnel.STOPPED;
                case "STARTING", "STARTED", "UNHEALTHY" -> Tunnel.RUNNING; // e4mc reconnects UNHEALTHY itself
                default -> Tunnel.UNKNOWN;
            };
        } catch (Throwable t) {
            reflectionBroken = true;
            LOG.warn("Chain Link can't read e4mc's tunnel state (e4mc may have changed). "
                    + "Links will still close when the world closes. Cause: {}", t.toString());
            return Tunnel.UNKNOWN;
        }
    }

    /**
     * Whether e4mc ran for this open world but its tunnel is down (closed to friends, or it couldn't reach its relay),
     * so {@link #restartTunnel} can bring it back. False when e4mc never ran for a world, or can't be read.
     */
    public static boolean canRestart() {
        try {
            if (!hostingOwnPublishedWorld() || tunnelState() == Tunnel.UNKNOWN) return false; // also finds the fields
            Object session = sessionField.get(null);
            return session != null && !List.of("STARTING", "STARTED").contains(String.valueOf(stateField.get(session)));
        } catch (Throwable t) {
            LOG.debug("Could not check e4mc's session", t);
            return false;
        }
    }

    /**
     * Starts the tunnel again on the world that's already open, with e4mc's own command ({@code /e4mc restart}, in
     * every 6.x). e4mc then announces an address in chat as it does the first time, which {@link #readAnnouncement}
     * picks up. Returns false if it couldn't be sent.
     */
    public static boolean restartTunnel() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || !canRestart()) return false;
            mc.player.connection.sendCommand("e4mc restart");
            return true;
        } catch (Throwable t) {
            LOG.warn("Could not ask e4mc to start again: {}", t.toString());
            return false;
        }
    }

    /**
     * Stops e4mc's tunnel with e4mc's own command ({@code /e4mc stop}), as the host would type it. Strangers can
     * no longer reach the world; the world itself keeps running. Returns false if it couldn't be sent.
     */
    public static boolean stopTunnel() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || !hostingOwnPublishedWorld()) return false;
            mc.player.connection.sendCommand("e4mc stop");
            return true;
        } catch (Throwable t) {
            LOG.warn("Could not ask e4mc to stop: {}", t.toString());
            return false;
        }
    }
}
