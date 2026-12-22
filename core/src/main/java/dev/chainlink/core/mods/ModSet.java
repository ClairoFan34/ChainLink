package dev.chainlink.core.mods;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The mods one game is running, by mod id, and which of them other players need. Can be written as short text, to
 * send to a friend's game or keep with a world, and read back.
 */
public final class ModSet {
    private static final String FORMAT = "1:";
    private static final int MAX_MODS = 4000, MAX_FIELD = 128, MAX_BYTES = 1 << 20;

    /** What happens when only one side has a mod. The text is what {@link #encode} writes. */
    public enum Need {
        /** Nothing: it only changes the player's own game, like shaders. */
        NO(""),
        /** It says it can do without the other side. Some mods say so and still break the connection. */
        MAYBE("o"),
        /** Players need it to join a world that has it, for its blocks, items and so on. */
        TO_JOIN("n"),
        /** As above, and players who have it can't join worlds without it either. */
        BOTH_SIDES("m");

        final String text;

        Need(String text) {
            this.text = text;
        }

        static Need read(String text) {
            for (Need n : values()) if (n.text.equals(text)) return n;
            return NO;
        }
    }

    /**
     * One mod.
     *
     * @param container id of the mod whose file this one ships inside, or its own id when it has its own file
     */
    public record Mod(String id, String name, String version, Need need, String container) {
        public Mod {
            id = clean(id);
            name = clean(name);
            version = clean(version);
            container = clean(container);
            if (name.isEmpty()) name = id;
            if (container.isEmpty()) container = id;
        }

        public boolean bundled() {
            return !container.equals(id);
        }
    }

    private final Map<String, Mod> byId = new LinkedHashMap<>();

    public ModSet(Collection<Mod> mods) {
        for (Mod m : mods) if (!m.id().isEmpty()) byId.put(m.id(), m);
    }

    public Collection<Mod> all() {
        return java.util.Collections.unmodifiableCollection(byId.values());
    }

    public Optional<Mod> get(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** The mod whose file {@code mod} comes in, which is what a player installs. */
    public Mod fileOf(Mod mod) {
        return byId.getOrDefault(mod.container(), mod);
    }

    /** Only what may matter to other players, plus the mods those ship inside. This is all a friend's game has to see. */
    public ModSet forOthers() {
        Map<String, Mod> keep = new LinkedHashMap<>();
        for (Mod m : byId.values()) {
            if (m.need() == Need.NO) continue;
            keep.put(m.id(), m);
            keep.put(fileOf(m).id(), fileOf(m));
        }
        return new ModSet(keep.values());
    }

    // ---- text form ----

    public String encode() {
        StringBuilder sb = new StringBuilder();
        for (Mod m : byId.values()) {
            sb.append(m.id()).append('\t').append(m.version()).append('\t')
                    .append(m.need().text).append('\t')
                    .append(m.bundled() ? m.container() : "").append('\t').append(m.name()).append('\n');
        }
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        try {
            deflater.setInput(sb.toString().getBytes(StandardCharsets.UTF_8));
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf));
            return FORMAT + Base64.getEncoder().encodeToString(out.toByteArray());
        } finally {
            deflater.end();
        }
    }

    /** Reads {@link #encode()}'s text. It may come from another computer, so anything odd gives empty. */
    public static Optional<ModSet> decode(String text) {
        if (text == null || !text.startsWith(FORMAT)) return Optional.empty();
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(Base64.getDecoder().decode(text.substring(FORMAT.length())));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            while (!inflater.finished()) {
                int n = inflater.inflate(buf);
                if (n == 0 && !inflater.finished()) return Optional.empty(); // cut short
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) return Optional.empty();
            }
            List<Mod> mods = new ArrayList<>();
            for (String line : out.toString(StandardCharsets.UTF_8).split("\n")) {
                if (line.isEmpty()) continue;
                String[] f = line.split("\t", -1);
                if (f.length < 5 || mods.size() >= MAX_MODS) return Optional.empty();
                mods.add(new Mod(f[0], f[4], f[1], Need.read(f[2]), f[3]));
            }
            return Optional.of(new ModSet(mods));
        } catch (java.util.zip.DataFormatException | IllegalArgumentException e) {
            return Optional.empty();
        } finally {
            inflater.end();
        }
    }

    /** One short line of plain text: no control characters or Minecraft colour codes. */
    private static String clean(String s) {
        if (s == null) return "";
        String t = s.replaceAll("§.?", "").replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").strip();
        return t.length() > MAX_FIELD ? t.substring(0, MAX_FIELD) : t;
    }
}
