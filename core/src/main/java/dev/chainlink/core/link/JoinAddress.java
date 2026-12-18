package dev.chainlink.core.link;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A public join address handed out by e4mc, such as {@code lively-otter.eu.e4mc.link}.
 *
 * <p>Parsing is strict on purpose: the text comes from another mod's chat message, and anything we
 * accept here may later be pasted into Discord or the server list, so we only accept a bare hostname
 * with an optional port. No scheme, path, spaces or markup.
 */
public final class JoinAddress {
    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final int MAX_HOST_LENGTH = 253;

    private final String host;
    private final int port; // -1 when absent (default Minecraft port)

    private JoinAddress(String host, int port) {
        this.host = host;
        this.port = port;
    }

    /** Parses {@code host} or {@code host:port}. Returns empty for anything else. */
    public static Optional<JoinAddress> parse(String raw) {
        if (raw == null) return Optional.empty();
        String text = raw.strip().toLowerCase(Locale.ROOT);
        if (text.isEmpty() || text.length() > MAX_HOST_LENGTH + 6) return Optional.empty();

        String host = text;
        int port = -1;
        int colon = text.lastIndexOf(':');
        if (colon >= 0) {
            host = text.substring(0, colon);
            String portText = text.substring(colon + 1);
            if (portText.isEmpty() || portText.length() > 5 || !portText.chars().allMatch(Character::isDigit)) {
                return Optional.empty();
            }
            port = Integer.parseInt(portText);
            if (port < 1 || port > 65535) return Optional.empty();
        }
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.isEmpty() || host.length() > MAX_HOST_LENGTH) return Optional.empty();

        String[] labels = host.split("\\.", -1);
        if (labels.length < 2) return Optional.empty(); // must be a real domain, not "localhost"
        for (String label : labels) {
            if (!LABEL.matcher(label).matches()) return Optional.empty();
        }
        // The top-level label of a public domain is never all digits; this also rejects raw IPv4.
        if (labels[labels.length - 1].chars().allMatch(Character::isDigit)) return Optional.empty();
        return Optional.of(new JoinAddress(host, port));
    }

    public String host() {
        return host;
    }

    /** The port, or -1 when the default Minecraft port is used. */
    public int port() {
        return port;
    }

    /** The text a player types into "Direct Connect" or the server list. */
    public String serverAddress() {
        return port < 0 ? host : host + ":" + port;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof JoinAddress other && other.host.equals(host) && other.port == port;
    }

    @Override
    public int hashCode() {
        return Objects.hash(host, port);
    }

    @Override
    public String toString() {
        return serverAddress();
    }
}
