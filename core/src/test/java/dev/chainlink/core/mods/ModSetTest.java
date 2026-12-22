package dev.chainlink.core.mods;

import dev.chainlink.core.mods.ModSet.Mod;
import dev.chainlink.core.mods.ModSet.Need;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ModSetTest {
    @Test
    void roundTrip() {
        List<Mod> mods = List.of(new Mod("create", "Create", "6.0.4", Need.BOTH_SIDES, "create"),
                new Mod("ponder", "Pondér 🐑", "1.0", Need.TO_JOIN, "create"),
                new Mod("zoom", "", "", Need.NO, ""),
                new Mod("jade", "Jade", "15", Need.MAYBE, "jade"));
        ModSet back = ModSet.decode(new ModSet(mods).encode()).orElseThrow();
        assertEquals(mods, new ArrayList<>(back.all()));
        assertEquals("zoom", back.get("zoom").orElseThrow().name());
    }

    @Test
    void emptyRoundTrip() {
        assertTrue(ModSet.decode(new ModSet(List.of()).encode()).orElseThrow().all().isEmpty());
    }

    @Test
    void junkIsRejected() {
        String good = new ModSet(List.of(new Mod("create", "Create", "6", Need.BOTH_SIDES, "create"))).encode();
        for (String s : new String[]{null, "", "hello", "1:", "1:!!!", "1:AAAA", "2:" + good.substring(2),
                good.substring(0, good.length() - 8)}) {
            assertEquals(Optional.empty(), ModSet.decode(s), String.valueOf(s));
        }
    }

    @Test
    void hugeListsAreRejected() {
        List<Mod> mods = new ArrayList<>();
        for (int i = 0; i < 5000; i++) mods.add(new Mod("m" + i, "", "1", Need.TO_JOIN, ""));
        assertEquals(Optional.empty(), ModSet.decode(new ModSet(mods).encode()));
    }

    @Test
    void namesCantBreakTheListOrTheScreen() {
        Mod m = new Mod("a", "§cRed\tname\nline\u202e", "1\n2", Need.TO_JOIN, "a");
        assertEquals("Red name line", m.name());
        assertEquals("1 2", m.version());
        assertEquals(128, new Mod("a", "x".repeat(500), "1", Need.TO_JOIN, "a").name().length());
    }
}
