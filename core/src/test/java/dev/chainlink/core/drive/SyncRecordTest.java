package dev.chainlink.core.drive;

import dev.chainlink.core.drive.SyncRecord.Elsewhere;
import dev.chainlink.core.drive.SyncRecord.Step;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SyncRecordTest {
    private static final long NOW = 1_800_000_000_000L;
    private final SyncRecord both = SyncRecord.same("f", SyncRecord.first().version());

    private static Map<String, String> drive(SyncRecord r) {
        return Map.of("version", r.version().id());
    }

    @Test
    void picksWhatToDo() {
        SyncRecord playedHere = both.opened(), playedThere = both.opened();
        assertEquals(Step.PLAY, both.plan(drive(both), "me", NOW).step());
        assertEquals(Step.PLAY, playedHere.plan(drive(both), "me", NOW).step());
        assertEquals(Step.DOWNLOAD, both.plan(drive(playedThere), "me", NOW).step());
        assertEquals(Step.CHOOSE, playedHere.plan(drive(playedThere), "me", NOW).step());
        assertFalse(both.changed());
        assertTrue(playedHere.opened().changed());
        assertTrue(SyncRecord.first().changed());
    }

    @Test
    void noticesTheOtherComputer() {
        Map<String, String> open = Map.of("version", both.synced(), "openBy", "pc", "openName", "PC", "openAt", "" + (NOW - 60_000));
        assertEquals(new SyncRecord.Plan(Step.PLAY, Elsewhere.OPEN, "PC"), both.plan(open, "mac", NOW));
        assertEquals(Elsewhere.UNFINISHED, both.plan(open, "mac", NOW + 3_600_000).elsewhere());
        assertEquals(Elsewhere.NO, both.plan(open, "pc", NOW).elsewhere());
        assertEquals(Elsewhere.UNFINISHED, both.plan(Map.of("openBy", "pc", "openAt", "x"), "mac", NOW).elsewhere());
    }

    @Test
    void survivesText() {
        SyncRecord played = both.opened();
        assertEquals(played, SyncRecord.decode(played.encode()));
        SyncRecord fresh = SyncRecord.first();
        assertEquals(fresh, SyncRecord.decode(fresh.encode()));
        assertThrows(IllegalArgumentException.class, () -> SyncRecord.decode("x"));
    }
}
