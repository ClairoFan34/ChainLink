package dev.chainlink.core.social;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class IdSetTest {
    @TempDir
    Path dir;

    @Test
    void savesAndLoadsBackIncludingLargeIds() throws Exception {
        Path f = dir.resolve("config").resolve("ids.txt");
        long big = Long.parseUnsignedLong("18000000000000000000"); // above Long.MAX_VALUE
        IdSet ids = IdSet.load(f);
        assertTrue(ids.add(5L));
        assertTrue(ids.add(big));
        assertFalse(ids.add(5L));
        ids.save(f);
        IdSet back = IdSet.load(f);
        assertTrue(back.contains(5L));
        assertTrue(back.contains(big));
        assertTrue(back.remove(5L));
        back.save(f);
        assertFalse(IdSet.load(f).contains(5L));
    }

    @Test
    void skipsBadLines() throws Exception {
        Path f = dir.resolve("ids.txt");
        Files.writeString(f, "hello\n\n0\n 7 \n");
        IdSet ids = IdSet.load(f);
        assertTrue(ids.contains(7L));
        assertFalse(ids.contains(0L));
        assertFalse(IdSet.load(null).contains(7L));
    }
}
