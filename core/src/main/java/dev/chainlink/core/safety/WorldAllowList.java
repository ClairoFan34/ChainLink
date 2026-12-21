package dev.chainlink.core.safety;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Who was allowed to join one particular world. Minecraft keeps a single {@code whitelist.json} for every world on
 * the computer, so Chain Link remembers each world's list itself and puts it back when that world is opened again.
 *
 * <p>Pure rules only (no Minecraft classes), so they are unit-tested. Reading and writing the file lives in the mod.
 */
public final class WorldAllowList {
    private WorldAllowList() {}

    /**
     * One allowed player.
     *
     * @param discordId the Discord friend they were invited as, or 0 when they were added by Minecraft name only
     */
    public record Player(UUID id, String name, long discordId) {
        public Player {
            Objects.requireNonNull(id, "id");
            name = name == null ? "" : name;
        }

        public Player(UUID id, String name) {
            this(id, name, 0L);
        }
    }

    /** What to change in the shared whitelist so it matches a world's saved list. */
    public record Plan(List<UUID> remove, List<Player> add) {
        public boolean isEmpty() {
            return remove.isEmpty() && add.isEmpty();
        }
    }

    /**
     * Turns the shared whitelist into the world's saved list. The host is never removed, whatever the file says.
     *
     * @param current the whitelist as it is now
     * @param saved   the world's saved list
     * @param hostId  the host's own id, or null when unknown
     */
    public static Plan restore(List<Player> current, List<Player> saved, UUID hostId) {
        Set<UUID> keep = new LinkedHashSet<>();
        for (Player p : saved) keep.add(p.id());
        Set<UUID> have = new LinkedHashSet<>();
        List<UUID> remove = new ArrayList<>();
        for (Player p : current) {
            have.add(p.id());
            if (!keep.contains(p.id()) && !p.id().equals(hostId)) remove.add(p.id());
        }
        List<Player> add = new ArrayList<>();
        for (Player p : dedupe(saved)) if (!have.contains(p.id())) add.add(p);
        return new Plan(List.copyOf(remove), List.copyOf(add));
    }

    /**
     * The list to save for a world: everyone on the whitelist now, keeping the Discord friend each was invited as.
     * The host isn't saved, since they can always join their own world.
     */
    public static List<Player> snapshot(List<Player> whitelist, List<Player> previous, UUID hostId) {
        Map<UUID, Long> discordById = new LinkedHashMap<>();
        Map<String, Long> discordByName = new LinkedHashMap<>();
        for (Player p : previous) {
            if (p.discordId() == 0) continue;
            discordById.put(p.id(), p.discordId());
            if (!p.name().isEmpty()) discordByName.put(SafetyCheck.nameKey(p.name()), p.discordId());
        }
        List<Player> out = new ArrayList<>();
        for (Player p : dedupe(whitelist)) {
            if (p.id().equals(hostId)) continue;
            long discord = p.discordId() != 0 ? p.discordId()
                    : discordById.getOrDefault(p.id(), discordByName.getOrDefault(SafetyCheck.nameKey(p.name()), 0L));
            out.add(new Player(p.id(), p.name(), discord));
        }
        return List.copyOf(out);
    }

    /** Notes which Discord friend a Minecraft name belongs to, so the friend can be picked again next time. */
    public static List<Player> remember(List<Player> saved, String minecraftName, long discordId) {
        if (minecraftName == null || discordId == 0) return saved;
        String key = SafetyCheck.nameKey(minecraftName);
        List<Player> out = new ArrayList<>(saved.size());
        for (Player p : saved) {
            out.add(SafetyCheck.nameKey(p.name()).equals(key) ? new Player(p.id(), p.name(), discordId) : p);
        }
        return List.copyOf(out);
    }

    /**
     * Discord friends to tick in "Open to friends": those this world remembers by Discord id, or whose Minecraft
     * name is on the saved list.
     *
     * @param friendNames each friend's Discord id and their Minecraft name (null when not known)
     */
    public static Set<Long> picks(List<Player> saved, Map<Long, String> friendNames) {
        Set<Long> remembered = new LinkedHashSet<>();
        Set<String> names = new LinkedHashSet<>();
        for (Player p : saved) {
            if (p.discordId() != 0) remembered.add(p.discordId());
            if (!p.name().isEmpty()) names.add(SafetyCheck.nameKey(p.name()));
        }
        Set<Long> out = new LinkedHashSet<>();
        for (Map.Entry<Long, String> f : friendNames.entrySet()) {
            String name = f.getValue();
            if (remembered.contains(f.getKey()) || (name != null && names.contains(SafetyCheck.nameKey(name)))) {
                out.add(f.getKey());
            }
        }
        return out;
    }

    /** Minecraft names this world remembers for Discord friends, so friends without Chain Link need no retyping. */
    public static Map<Long, String> namesByFriend(List<Player> saved) {
        Map<Long, String> out = new LinkedHashMap<>();
        for (Player p : saved) {
            if (p.discordId() != 0 && SafetyCheck.normaliseMinecraftName(p.name()) != null) out.put(p.discordId(), p.name());
        }
        return out;
    }

    private static List<Player> dedupe(List<Player> players) {
        Map<UUID, Player> byId = new LinkedHashMap<>();
        for (Player p : players) byId.putIfAbsent(p.id(), p);
        return new ArrayList<>(byId.values());
    }
}
