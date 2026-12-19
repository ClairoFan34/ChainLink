package dev.chainlink.core.share;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A Discord channel webhook, used to post the join link to a channel. The URL is a password: whoever has it can
 * post to the channel. {@link #toString()} never shows it, so it can't leak into logs by accident.
 */
public final class Webhook {
    private static final Pattern PATH = Pattern.compile("/api(?:/v\\d+)?/webhooks/(\\d{5,25})/([A-Za-z0-9_-]{20,100})/?");
    private static final java.util.Set<String> HOSTS = java.util.Set.of(
            "discord.com", "discordapp.com", "canary.discord.com", "ptb.discord.com");

    private final URI uri;

    private Webhook(URI uri) {
        this.uri = uri;
    }

    /** Accepts only https Discord webhook URLs, with no query or fragment. */
    public static Optional<Webhook> parse(String raw) {
        if (raw == null) return Optional.empty();
        String text = raw.strip();
        if (text.isEmpty() || text.length() > 300) return Optional.empty();
        try {
            URI u = new URI(text);
            if (!"https".equalsIgnoreCase(u.getScheme())) return Optional.empty();
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            if (!HOSTS.contains(host) || u.getPort() != -1 || u.getUserInfo() != null) return Optional.empty();
            if (u.getRawQuery() != null || u.getRawFragment() != null) return Optional.empty();
            if (u.getRawPath() == null || !PATH.matcher(u.getRawPath()).matches()) return Optional.empty();
            return Optional.of(new Webhook(URI.create("https://" + host + u.getRawPath().replaceAll("/$", ""))));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** The full URL, for the HTTP request and the password store only. */
    public URI uri() {
        return uri;
    }

    public String secret() {
        return uri.toString();
    }

    /** Safe to show: only the webhook's numeric id. */
    public String label() {
        var m = PATH.matcher(uri.getRawPath());
        return m.matches() ? "webhook …" + tail(m.group(1)) : "webhook";
    }

    private static String tail(String id) {
        return id.length() <= 4 ? id : id.substring(id.length() - 4);
    }

    @Override
    public String toString() {
        return label();
    }

    /**
     * The JSON body for the post. Mentions are switched off, so a world or player name can't ping anyone, and the
     * text is escaped for JSON.
     */
    public static String body(String playerName, String worldName, String address) {
        String world = clean(worldName, 48);
        String who = clean(playerName, 16);
        String text = (who.isEmpty() ? "A friend" : who) + " opened " + (world.isEmpty() ? "their world" : world)
                + " to friends. Join with Chain Link, or add the server `" + clean(address, 255) + "`.";
        return "{\"content\":\"" + json(text) + "\",\"allowed_mentions\":{\"parse\":[]}}";
    }

    private static String clean(String s, int max) {
        if (s == null) return "";
        String t = s.replaceAll("\\p{Cntrl}", "").replace("`", "'").replace("@", "@\u200b").strip();
        return t.length() > max ? t.substring(0, max) : t;
    }

    static String json(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.toString();
    }
}
