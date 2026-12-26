package dev.chainlink.core.social;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PresenceTest {
    @Test
    void roundTripsMinecraftName() {
        assertEquals("Playing as Notch · The Nether", Presence.details("Notch", "The Nether"));
        assertEquals("Notch", Presence.minecraftName("Playing as Notch · The Nether").orElseThrow());
        assertEquals("Playing as Notch", Presence.details("Notch", null));
        assertEquals("", Presence.company(0, true));
        assertEquals("with 1 friend", Presence.company(1, true));
        assertEquals("with 2 friends", Presence.company(2, true));
        assertEquals("with 40 other players", Presence.company(40, false));
        String details = Presence.details("Notch");
        assertEquals("Playing as Notch", details);
        assertEquals("Notch", Presence.minecraftName(details).orElseThrow());
    }

    @Test
    void invalidNameIsNotPublished() {
        assertEquals("Playing", Presence.details("not a name"));
        assertEquals("Playing", Presence.details(null));
        assertTrue(Presence.minecraftName("Playing").isEmpty());
    }

    @Test
    void rejectsSpoofedOrMalformedDetails() {
        assertTrue(Presence.minecraftName("Playing as Notch and @everyone").isEmpty());
        assertTrue(Presence.minecraftName("playing as Notch").isEmpty());
        assertTrue(Presence.minecraftName("Playing as ab").isEmpty());
        assertTrue(Presence.minecraftName(null).isEmpty());
    }

    @Test
    void stateRoundTrips() {
        for (Presence.Where w : Presence.Where.values()) assertEquals(w, Presence.where(w.text));
        assertEquals(Presence.Where.MENUS, Presence.where("something else"));
        assertEquals(Presence.Where.MENUS, Presence.where(null));
    }
}
