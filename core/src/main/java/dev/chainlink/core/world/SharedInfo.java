package dev.chainlink.core.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What the next host of a shared world needs to know. It's a file in the world itself, so it always belongs to the copy
 * it came with. It comes from another computer: names and sizes are checked, and it holds no Discord ids.
 *
 * @param host    who hosted this version
 * @param members who may keep a copy and host, the host included
 * @param allowed who else may join
 * @param session which time the world was open. Copies made during one session have the same one
 * @param mods    the mods the world was played with, in {@link dev.chainlink.core.mods.ModSet}'s text form
 */
public record SharedInfo(Player host, List<Player> members, List<Player> allowed, UUID session, String mods) {
    public static final String FILE = "chainlink-shared.json";
    public static final int MAX_BYTES = 2 << 20;
    private static final int MAX_PLAYERS = 1000;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");

    public record Player(UUID id, String name) {
        public Player {
            if (!NAME.matcher(name).matches()) throw new IllegalArgumentException("Not a Minecraft name");
        }
    }

    public SharedInfo {
        members = distinct(members);
        allowed = distinct(allowed);
    }

    private static List<Player> distinct(List<Player> players) {
        if (players.size() > MAX_PLAYERS) throw new IllegalArgumentException("Too many players");
        Map<UUID, Player> byId = new LinkedHashMap<>();
        for (Player p : players) byId.putIfAbsent(p.id(), p);
        return List.copyOf(byId.values());
    }

    public String encode() {
        JsonObject o = new JsonObject();
        o.add("host", write(host));
        o.add("members", write(members));
        o.add("allowed", write(allowed));
        o.addProperty("session", session.toString());
        o.addProperty("mods", mods);
        return o.toString();
    }

    /** @throws IllegalArgumentException when the text isn't valid */
    public static SharedInfo decode(String text) {
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            return new SharedInfo(player(o.get("host")), players(o.getAsJsonArray("members")),
                    players(o.getAsJsonArray("allowed")),
                    UUID.fromString(o.get("session").getAsString()), o.get("mods").getAsString());
        } catch (RuntimeException e) { // Gson has several kinds for text that isn't what was expected
            throw new IllegalArgumentException("Damaged shared world information", e);
        }
    }

    private static JsonObject write(Player p) {
        JsonObject o = new JsonObject();
        o.addProperty("id", p.id().toString());
        o.addProperty("name", p.name());
        return o;
    }

    private static JsonArray write(List<Player> players) {
        JsonArray list = new JsonArray();
        for (Player p : players) list.add(write(p));
        return list;
    }

    private static Player player(JsonElement e) {
        JsonObject o = e.getAsJsonObject();
        return new Player(UUID.fromString(o.get("id").getAsString()), o.get("name").getAsString());
    }

    private static List<Player> players(JsonArray list) {
        return list.asList().stream().map(SharedInfo::player).toList();
    }
}
