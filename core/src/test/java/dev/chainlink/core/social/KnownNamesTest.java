package dev.chainlink.core.social;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class KnownNamesTest {
    @TempDir
    Path dir;

    @Test
    void missingFileRemembersNobody() {
        assertEquals(Optional.empty(), KnownNames.load(dir.resolve("nope.properties")).get(1L));
        assertEquals(Optional.empty(), KnownNames.load(null).get(1L));
    }

    @Test
    void savesAndLoadsBackIncludingLargeIds() throws Exception {
        Path f = dir.resolve("config").resolve("chainlink-heads.properties");
        KnownNames names = KnownNames.load(f);
        long big = Long.parseUnsignedLong("18000000000000000000"); // above Long.MAX_VALUE
        assertTrue(names.remember(123456789012345678L, "Steve_1"));
        assertTrue(names.remember(big, "Alex"));
        names.save(f);
        KnownNames back = KnownNames.load(f);
        assertEquals(Optional.of("Steve_1"), back.get(123456789012345678L));
        assertEquals(Optional.of("Alex"), back.get(big));
        assertEquals(java.util.Set.of(123456789012345678L, big), back.ids());
    }

    @Test
    void onlyChangesNeedSaving() {
        KnownNames names = KnownNames.load(null);
        assertTrue(names.remember(5L, "Steve"));
        assertFalse(names.remember(5L, "Steve"));
        assertTrue(names.remember(5L, "Steve2"));
        assertEquals(Optional.of("Steve2"), names.get(5L));
    }

    @Test
    void ignoresInvalidNamesAndIds() throws Exception {
        KnownNames names = KnownNames.load(null);
        assertFalse(names.remember(0L, "Steve"));
        assertFalse(names.remember(5L, null));
        assertFalse(names.remember(5L, "no spaces"));
        assertFalse(names.remember(5L, "ab"));
        Path f = dir.resolve("bad.properties");
        Files.writeString(f, "notanid=Steve\n7=bad name!\n8=Good_Name\n");
        KnownNames back = KnownNames.load(f);
        assertEquals(Optional.empty(), back.get(7L));
        assertEquals(Optional.of("Good_Name"), back.get(8L));
    }

    @Test
    void forgetsANameForGood() throws Exception {
        Path f = dir.resolve("typed.properties");
        KnownNames names = KnownNames.load(f);
        names.remember(5L, "Stve");
        assertTrue(names.forget(5L));
        assertFalse(names.forget(5L));
        names.save(f, "typed names");
        assertEquals(Optional.empty(), KnownNames.load(f).get(5L));
    }
}
