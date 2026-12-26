package dev.chainlink.core.world;

import dev.chainlink.core.world.WorldVersion.Relation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorldVersionTest {
    @Test
    void laterSessionsAreNewer() {
        WorldVersion first = WorldVersion.first();
        WorldVersion third = first.next().next();
        assertEquals(3, third.number());
        assertEquals(Relation.NEWER, third.relationTo(first));
        assertEquals(Relation.OLDER, first.relationTo(third));
        assertEquals(Relation.SAME, third.relationTo(third));
    }

    @Test
    void hostingTheSameVersionTwiceSplitsIt() {
        WorldVersion start = WorldVersion.first();
        WorldVersion sam = start.next();
        WorldVersion alex = start.next().next(); // more sessions doesn't make it win
        assertEquals(Relation.SPLIT, sam.relationTo(alex));
        assertEquals(Relation.SPLIT, alex.relationTo(sam));
        assertEquals(Relation.NEWER, alex.relationTo(start));
    }

    @Test
    void aChoiceBetweenTwoCopiesIsNewerThanBoth() {
        WorldVersion start = WorldVersion.first();
        WorldVersion sam = start.next(), alex = start.next().next();
        WorldVersion chosen = sam.after(alex);
        assertEquals(Relation.NEWER, chosen.relationTo(sam));
        assertEquals(Relation.NEWER, chosen.relationTo(alex));
        assertEquals(Relation.NEWER, chosen.next().relationTo(start));
        assertThrows(IllegalArgumentException.class, () -> sam.after(WorldVersion.first()));
    }

    @Test
    void aChoiceBetweenTwoLongHistoriesStillFits() {
        WorldVersion a = WorldVersion.first(), b = a.next();
        a = a.next();
        for (int i = 0; i < WorldVersion.MAX_HISTORY; i++) {
            a = a.next();
            b = b.next();
        }
        WorldVersion chosen = a.after(b);
        assertEquals(Relation.NEWER, chosen.relationTo(a));
        assertEquals(Relation.NEWER, chosen.relationTo(b));
    }

    @Test
    void otherWorldsNeverMatch() {
        assertEquals(Relation.OTHER_WORLD, WorldVersion.first().relationTo(WorldVersion.first()));
    }

    @Test
    void longHistoryIsCutAndVeryOldCopiesAsk() {
        WorldVersion first = WorldVersion.first();
        WorldVersion v = first;
        for (int i = 0; i <= WorldVersion.MAX_HISTORY; i++) v = v.next();
        assertEquals(WorldVersion.MAX_HISTORY, v.history().size());
        assertEquals(Relation.SPLIT, v.relationTo(first));
    }

    @Test
    void survivesSending() {
        WorldVersion v = WorldVersion.first();
        assertEquals(v, WorldVersion.decode(v.encode()));
        WorldVersion later = v.next().next();
        assertEquals(later, WorldVersion.decode(later.encode()));
        for (String bad : List.of("", "x 1 0123456789abcdef ", v.encode() + " more", v.world() + " 1 0123456789abcdef ,")) {
            assertThrows(IllegalArgumentException.class, () -> WorldVersion.decode(bad), bad);
        }
    }

    @Test
    void refusesBadValues() {
        UUID w = UUID.randomUUID();
        String id = "0123456789abcdef";
        assertThrows(IllegalArgumentException.class, () -> new WorldVersion(w, 0, id, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new WorldVersion(w, 1, "../x", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new WorldVersion(w, 2, id, List.of(id)));
    }
}
