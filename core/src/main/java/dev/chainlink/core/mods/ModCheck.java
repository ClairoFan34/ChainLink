package dev.chainlink.core.mods;

import dev.chainlink.core.mods.ModSet.Mod;
import dev.chainlink.core.mods.ModSet.Need;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Compares the mods a world needs with the mods a player has. Used before joining a friend's world, and usable for
 * any saved {@link ModSet}, such as the mods a shared world was last played with.
 */
public final class ModCheck {
    /** A mod in both, with different versions. */
    public record Different(Mod theirs, Mod mine) {}

    /**
     * @param missing   needed by the world, and the player doesn't have them
     * @param different the player has another version
     * @param extra     the player has them, the world doesn't, and they refuse to connect without the other side
     * @param maybe     the player doesn't have them, and they say that's fine, which isn't always true
     */
    public record Result(List<Mod> missing, List<Different> different, List<Mod> extra, List<Mod> maybe) {
        public boolean ok() {
            return missing.isEmpty() && different.isEmpty() && extra.isEmpty() && maybe.isEmpty();
        }

        /** Whether the game will refuse to connect. The rest often works. */
        public boolean blocks() {
            return !missing.isEmpty() || !extra.isEmpty();
        }
    }

    private ModCheck() {}

    /** Mods that ship inside another mod's file are reported as that mod, since that's the file to install. */
    public static Result compare(ModSet world, ModSet player) {
        Map<String, Mod> missing = new LinkedHashMap<>();
        Map<String, Different> different = new LinkedHashMap<>();
        Map<String, Mod> extra = new LinkedHashMap<>();
        Map<String, Mod> maybe = new LinkedHashMap<>();
        for (Mod need : world.all()) {
            if (need.need() == Need.NO) continue;
            Mod file = world.fileOf(need);
            Mod myFile = player.get(file.id()).orElse(null);
            Mod mine = player.get(need.id()).orElse(null);
            if (myFile != null && !myFile.version().equals(file.version())) {
                different.put(file.id(), new Different(file, myFile));
            } else if (mine == null) {
                Mod get = myFile == null ? file : need;
                (need.need() == Need.MAYBE ? maybe : missing).put(get.id(), get);
            } else if (!mine.version().equals(need.version())) {
                different.put(need.id(), new Different(need, mine));
            }
        }
        for (Mod mine : player.all()) {
            if (mine.need() != Need.BOTH_SIDES || world.get(mine.id()).isPresent()) continue;
            Mod file = player.fileOf(mine);
            // Already listed as another version: matching that version settles this too.
            if (!different.containsKey(file.id())) extra.put(file.id(), file);
        }
        maybe.keySet().removeAll(missing.keySet());
        return new Result(sorted(missing.values(), m -> m), sorted(different.values(), Different::theirs),
                sorted(extra.values(), m -> m), sorted(maybe.values(), m -> m));
    }

    private static <T> List<T> sorted(Collection<T> in, java.util.function.Function<T, Mod> mod) {
        return in.stream().sorted(Comparator.comparing((T t) -> mod.apply(t).name().toLowerCase(Locale.ROOT))).toList();
    }
}
