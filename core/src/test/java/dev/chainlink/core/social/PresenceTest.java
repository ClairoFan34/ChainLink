package dev.chainlink.core.social;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PresenceTest {
    @Test
    void roundTripsMinecraftName() {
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

    @Test
    void partyIdsAreRandomAndRecognised() {
        String a = Presence.newPartyId();
        String b = Presence.newPartyId();
        assertNotEquals(a, b);
        assertTrue(Presence.isChainLinkPartyId(a));
        assertTrue(a.length() >= 2 && a.length() <= 128); // Discord's limit
        assertFalse(Presence.isChainLinkPartyId("cl1-xyz"));
        assertFalse(Presence.isChainLinkPartyId(null));
    }
}
