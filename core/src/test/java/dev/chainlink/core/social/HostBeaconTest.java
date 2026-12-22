package dev.chainlink.core.social;

import dev.chainlink.core.link.JoinAddress;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class HostBeaconTest {
    private static final JoinAddress ADDRESS = JoinAddress.parse("lively-otter.eu.e4mc.link:25570").orElseThrow();
    private static final UUID ALEX = new UUID(1, 1), SAM = new UUID(2, 2), KIM = new UUID(3, 3);

    @Test
    void allowedPlayersCanReadTheAddressBack() {
        String session = HostBeacon.newSession();
        HostBeacon b = HostBeacon.parse(HostBeacon.encode(session, ADDRESS, List.of(ALEX, SAM))).orElseThrow();
        assertEquals(session, b.session());
        assertEquals(ADDRESS, b.address());
        assertTrue(b.allows(ALEX));
        assertTrue(b.allows(SAM));
        assertFalse(b.allows(null));
    }

    @Test
    void playersWhoArentAllowedAreTold() {
        // Fixed session, so a one-in-260,000 tag collision can't make this test flaky.
        HostBeacon b = HostBeacon.parse(HostBeacon.encode("abcdefgh", ADDRESS, List.of(ALEX))).orElseThrow();
        assertFalse(b.allows(KIM));
        assertFalse(HostBeacon.parse(HostBeacon.encode("abcdefgh", ADDRESS, List.of())).orElseThrow().allows(ALEX));
    }

    @Test
    void neverLongerThanDiscordAllowsAndKeepsTheFirstPlayers() {
        List<UUID> many = new ArrayList<>();
        for (int i = 0; i < 200; i++) many.add(new UUID(9, i));
        String id = HostBeacon.encode("abcdefgh", ADDRESS, many);
        assertTrue(id.length() <= HostBeacon.MAX_LENGTH, id);
        HostBeacon b = HostBeacon.parse(id).orElseThrow();
        int room = HostBeacon.capacity(ADDRESS);
        assertTrue(room > 20);
        for (UUID u : many.subList(0, room)) assertTrue(b.allows(u));
    }

    @Test
    void addressTooLongToAnnounceStillGivesAValidPartyId() {
        JoinAddress huge = JoinAddress.parse("a".repeat(60) + "." + "b".repeat(60) + ".example.com").orElseThrow();
        String id = HostBeacon.encode("abcdefgh", huge, List.of(ALEX));
        assertTrue(id.length() <= HostBeacon.MAX_LENGTH);
        assertTrue(HostBeacon.parse(id).isEmpty());
        assertEquals(0, HostBeacon.capacity(huge));
    }

    @Test
    void rejectsAnythingElse() {
        for (String bad : new String[] {null, "", "cl1-00112233445566778899aabb", "cl2~short~a.b~", "cl2~abcdefgh~a.b",
                "cl2~abcdefgh~not an address~", "cl2~abcdefgh~a.b~xy", "cl2~abcdefgh~a.b~xyz~", "cl2~abcdefgh~a.b~" + "x".repeat(300)}) {
            assertTrue(HostBeacon.parse(bad).isEmpty(), String.valueOf(bad));
        }
    }
}
