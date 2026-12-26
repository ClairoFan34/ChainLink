package dev.chainlink.core.social;

import dev.chainlink.core.social.VersionBeacon.Played;
import dev.chainlink.core.world.WorldVersion;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class VersionBeaconTest {
    private static final String SALT = "abcdefgh";
    private static final Instant AT = Instant.parse("2026-12-25T21:14:00Z");

    private static VersionBeacon beacon(WorldVersion... versions) {
        List<Played> played = new ArrayList<>();
        for (WorldVersion v : versions) played.add(new Played(v, AT));
        return VersionBeacon.parse(VersionBeacon.encode(SALT, played).orElseThrow()).orElseThrow();
    }

    @Test
    void tellsWhenAFriendHasSomethingWeDont() {
        WorldVersion old = WorldVersion.first(), newer = old.next();
        assertEquals(Optional.of(AT), beacon(newer).unknown(old.world(), List.of(old)));
        assertEquals(Optional.of(AT), beacon(newer).unknown(old.world(), List.of()));
        // Played separately from the same version.
        assertEquals(Optional.of(AT), beacon(newer).unknown(old.world(), List.of(old.next())));
    }

    @Test
    void quietWhenOursIsTheSameOrContinuesTheirs() {
        WorldVersion old = WorldVersion.first(), newer = old.next().next();
        assertTrue(beacon(old).unknown(old.world(), List.of(old)).isEmpty());
        assertTrue(beacon(old).unknown(old.world(), List.of(newer)).isEmpty());
        // The world in Singleplayer is old, but the copy that will replace it isn't.
        assertTrue(beacon(newer).unknown(old.world(), List.of(old, newer)).isEmpty());
    }

    @Test
    void findsTheRightWorldAndIgnoresOthers() {
        WorldVersion a = WorldVersion.first(), b = WorldVersion.first();
        assertTrue(beacon(a, b).unknown(b.world(), List.of(b)).isEmpty());
        assertTrue(beacon(a, b).unknown(b.world(), List.of()).isPresent());
        assertTrue(beacon(a).unknown(b.world(), List.of()).isEmpty());
    }

    @Test
    void fitsInAStatusAndKeepsTheFirstWorlds() {
        WorldVersion[] many = new WorldVersion[40];
        for (int i = 0; i < many.length; i++) many[i] = WorldVersion.first();
        String id = VersionBeacon.encode(VersionBeacon.newSalt(), List.of(many).stream().map(v -> new Played(v, AT)).toList()).orElseThrow();
        assertTrue(id.length() <= HostBeacon.MAX_LENGTH, id);
        VersionBeacon b = VersionBeacon.parse(id).orElseThrow();
        for (int i = 0; i < VersionBeacon.CAPACITY; i++) assertTrue(b.unknown(many[i].world(), List.of()).isPresent());
        assertTrue(VersionBeacon.encode(SALT, List.of()).isEmpty());
    }

    @Test
    void timesOutsideTheRangeDontBreakIt() {
        WorldVersion v = WorldVersion.first();
        for (Instant at : List.of(Instant.EPOCH, Instant.parse("2100-01-01T00:00:00Z"))) {
            String id = VersionBeacon.encode(SALT, List.of(new Played(v, at))).orElseThrow();
            assertTrue(VersionBeacon.parse(id).orElseThrow().unknown(v.world(), List.of()).isPresent());
        }
    }

    @Test
    void neverMixedUpWithTheOtherForms() {
        WorldVersion v = WorldVersion.first();
        String versions = VersionBeacon.encode(SALT, List.of(new Played(v, AT))).orElseThrow();
        String request = VersionBeacon.request(SALT, v.world());
        String open = HostBeacon.encode("s".repeat(43), List.of());
        for (String id : List.of(versions, request)) {
            assertTrue(HostBeacon.parse(id).isEmpty());
            assertTrue(HostBeacon.Ask.parse(id).isEmpty());
            assertTrue(HostBeacon.Answer.parse(id).isEmpty());
        }
        for (String id : new String[]{null, "", request, open, versions + "x", "cl3=" + SALT + "~"}) {
            assertTrue(VersionBeacon.parse(id).isEmpty(), id);
        }
        assertNotEquals(request, VersionBeacon.request(SALT, WorldVersion.first().world()));
        assertNotEquals(request, VersionBeacon.request("hgfedcba", v.world()));
    }
}
