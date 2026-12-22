package dev.chainlink.core.social;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class HostBeaconTest {
    /** Fixed, so a one-in-260,000 tag collision can't make a test flaky. */
    private static final String SESSION = "s".repeat(43);
    private static final UUID ALEX = new UUID(1, 1), SAM = new UUID(2, 2), KIM = new UUID(3, 3);

    @Test
    void saysWhoIsAllowed() {
        HostBeacon b = HostBeacon.parse(HostBeacon.encode(SESSION, List.of(ALEX, SAM))).orElseThrow();
        assertEquals(SESSION, b.session());
        assertTrue(b.allows(ALEX));
        assertTrue(b.allows(SAM));
        assertFalse(b.allows(KIM));
        assertFalse(b.allows(null));
        assertFalse(HostBeacon.parse(HostBeacon.encode(SESSION, List.of())).orElseThrow().allows(ALEX));
    }

    @Test
    void neverLongerThanDiscordAllowsAndKeepsTheFirstPlayers() {
        List<UUID> many = new ArrayList<>();
        for (int i = 0; i < 200; i++) many.add(new UUID(9, i));
        String id = HostBeacon.encode(SESSION, many);
        assertTrue(id.length() <= HostBeacon.MAX_LENGTH, id);
        HostBeacon b = HostBeacon.parse(id).orElseThrow();
        assertTrue(HostBeacon.CAPACITY > 20);
        for (UUID u : many.subList(0, HostBeacon.CAPACITY)) assertTrue(b.allows(u));
    }

    @Test
    void askNamesOneOpeningOfOneWorld() {
        String key = new JoinKeys().publicKey();
        HostBeacon.Ask ask = HostBeacon.Ask.parse(HostBeacon.Ask.encode(key, SESSION)).orElseThrow();
        assertEquals(key, ask.guestKey());
        assertTrue(ask.isFor(SESSION));
        assertFalse(ask.isFor("t".repeat(43)));
    }

    @Test
    void rejectsAnythingElse() {
        for (String bad : new String[] {null, "", "cl1-00112233445566778899aabb", "cl3~short~abc", "cl3~" + SESSION,
                "cl3~" + SESSION + "~xy", "cl3~" + SESSION + "~abc~", "cl3~" + SESSION + "~" + "x".repeat(300),
                "cl3?" + SESSION + "~short", "cl3!" + SESSION + "~", "cl3!" + SESSION + "~a..b"}) {
            assertTrue(HostBeacon.parse(bad).isEmpty(), bad);
            assertTrue(HostBeacon.Ask.parse(bad).isEmpty(), bad);
            assertTrue(HostBeacon.Answer.parse(bad).isEmpty(), bad);
        }
    }
}
