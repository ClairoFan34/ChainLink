package dev.chainlink.core.social;

import dev.chainlink.core.link.JoinAddress;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class OpenWorldsTest {
    private final OpenWorlds worlds = new OpenWorlds();

    private static OpenWorlds.Seen open(String session) {
        return OpenWorlds.Seen.open(new HostBeacon(session, JoinAddress.parse(session + ".e4mc.link").orElseThrow(), Set.of()));
    }

    @Test
    void announcesAWorldOnceAndKeepsItListed() {
        assertEquals(List.of(1L), worlds.update(Map.of(1L, open("one")), 0).opened());
        assertEquals(List.of(), worlds.update(Map.of(1L, open("one")), 1000).opened());
        assertEquals("one.e4mc.link", worlds.from(1).orElseThrow().address().serverAddress());
    }

    @Test
    void closingRemovesItAtOnceAndReopeningIsNews() {
        worlds.update(Map.of(1L, open("one")), 0);
        assertEquals(List.of(1L), worlds.update(Map.of(1L, OpenWorlds.Seen.NOT_OPEN), 1000).closed());
        assertTrue(worlds.hosts().isEmpty());
        assertEquals(List.of(), worlds.update(Map.of(1L, OpenWorlds.Seen.NOT_OPEN), 2000).closed());
        assertEquals(List.of(1L), worlds.update(Map.of(1L, open("two")), 3000).opened());
    }

    @Test
    void removedThenAllowedAgainIsNewsEvenInTheSameSession() {
        worlds.update(Map.of(1L, open("one")), 0);
        worlds.update(Map.of(1L, OpenWorlds.Seen.NOT_OPEN), 1000);
        assertEquals(List.of(1L), worlds.update(Map.of(1L, open("one")), 2000).opened());
    }

    @Test
    void shortDropKeepsTheWorldAndLongDropDoesNotPopUpAgain() {
        worlds.update(Map.of(1L, open("one")), 0);
        worlds.update(Map.of(1L, OpenWorlds.Seen.UNKNOWN), 5000);
        assertEquals(List.of(1L), worlds.hosts());
        OpenWorlds.News gone = worlds.update(Map.of(), OpenWorlds.OFFLINE_GRACE_MS);
        assertEquals(List.of(), gone.closed());
        assertTrue(worlds.hosts().isEmpty());
        assertEquals(List.of(), worlds.update(Map.of(1L, open("one")), 60_000).opened());
        assertEquals(List.of(1L), worlds.hosts());
    }

    @Test
    void newAddressInTheSameSessionIsUsedWithoutNews() {
        worlds.update(Map.of(1L, open("one")), 0);
        HostBeacon moved = new HostBeacon("one", JoinAddress.parse("moved.e4mc.link").orElseThrow(), Set.of());
        assertEquals(List.of(), worlds.update(Map.of(1L, OpenWorlds.Seen.open(moved)), 1000).opened());
        assertEquals("moved.e4mc.link", worlds.from(1).orElseThrow().address().serverAddress());
    }

    @Test
    void newestFirst() {
        worlds.update(Map.of(1L, open("one")), 0);
        worlds.update(Map.of(1L, open("one"), 2L, open("two")), 1000);
        assertEquals(List.of(2L, 1L), worlds.hosts());
        worlds.update(Map.of(1L, open("three"), 2L, open("two")), 2000);
        assertEquals(List.of(1L, 2L), worlds.hosts());
    }
}
