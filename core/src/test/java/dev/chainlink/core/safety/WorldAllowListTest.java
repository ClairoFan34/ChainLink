package dev.chainlink.core.safety;

import dev.chainlink.core.safety.WorldAllowList.Player;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldAllowListTest {
    private static final UUID HOST = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID SAM = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID JO = UUID.fromString("00000000-0000-0000-0000-000000000004");

    @Test
    void restoreSwapsInTheWorldsListAndKeepsTheHost() {
        List<Player> current = List.of(new Player(HOST, "Host"), new Player(ALEX, "Alex"), new Player(SAM, "Sam"));
        List<Player> saved = List.of(new Player(SAM, "Sam", 5), new Player(JO, "Jo"));
        WorldAllowList.Plan plan = WorldAllowList.restore(current, saved, HOST);
        assertEquals(List.of(ALEX), plan.remove());
        assertEquals(List.of(new Player(JO, "Jo")), plan.add());
    }

    @Test
    void restoreNeverRemovesTheHostEvenWithAnEmptyList() {
        WorldAllowList.Plan plan = WorldAllowList.restore(List.of(new Player(HOST, "Host")), List.of(), HOST);
        assertTrue(plan.isEmpty());
    }

    @Test
    void snapshotLeavesOutTheHostAndKeepsDiscordIds() {
        List<Player> previous = List.of(new Player(ALEX, "Alex", 11), new Player(UUID.randomUUID(), "sam", 22));
        List<Player> whitelist = List.of(new Player(HOST, "Host"), new Player(ALEX, "Alex"), new Player(SAM, "Sam"),
                new Player(JO, "Jo"));
        assertEquals(List.of(new Player(ALEX, "Alex", 11), new Player(SAM, "Sam", 22), new Player(JO, "Jo", 0)),
                WorldAllowList.snapshot(whitelist, previous, HOST));
    }

    @Test
    void rememberTiesANameToAFriend() {
        List<Player> saved = List.of(new Player(ALEX, "Alex"), new Player(SAM, "Sam"));
        assertEquals(List.of(new Player(ALEX, "Alex", 9), new Player(SAM, "Sam")),
                WorldAllowList.remember(saved, "alex", 9));
    }

    @Test
    void picksMatchByDiscordIdOrMinecraftName() {
        List<Player> saved = List.of(new Player(ALEX, "Alex", 11), new Player(SAM, "Sam"));
        Map<Long, String> friends = new LinkedHashMap<>();
        friends.put(11L, null);      // no Chain Link and no name typed this session
        friends.put(22L, "SAM");     // name matches, any case
        friends.put(33L, "Jo");      // not on this world's list
        assertEquals(Set.of(11L, 22L), WorldAllowList.picks(saved, friends));
    }

    @Test
    void namesByFriendOnlyListsValidNames() {
        List<Player> saved = List.of(new Player(ALEX, "Alex", 11), new Player(SAM, "Sam"), new Player(JO, "", 33));
        assertEquals(Map.of(11L, "Alex"), WorldAllowList.namesByFriend(saved));
    }
}
