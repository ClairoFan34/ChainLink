package dev.chainlink.core.mods;

import dev.chainlink.core.mods.ModSet.Mod;
import dev.chainlink.core.mods.ModSet.Need;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ModCheckTest {
    private static Mod needed(String id, String version) {
        return new Mod(id, "The " + id, version, Need.TO_JOIN, id);
    }

    private static Mod optional(String id, String version) {
        return new Mod(id, "The " + id, version, Need.NO, id);
    }

    private static Mod mutual(String id, String version) {
        return new Mod(id, "The " + id, version, Need.BOTH_SIDES, id);
    }

    private static Mod inside(String id, String version, String container) {
        return new Mod(id, "The " + id, version, Need.TO_JOIN, container);
    }

    private static ModSet set(Mod... mods) {
        return new ModSet(List.of(mods));
    }

    private static List<String> ids(List<Mod> mods) {
        return mods.stream().map(Mod::id).toList();
    }

    @Test
    void sameModsAreFine() {
        assertTrue(ModCheck.compare(set(needed("create", "6")), set(needed("create", "6"))).ok());
    }

    @Test
    void missingAndDifferentVersions() {
        var r = ModCheck.compare(set(needed("create", "6"), needed("botania", "1")), set(needed("create", "5")));
        assertEquals(List.of("botania"), ids(r.missing()));
        assertEquals("6", r.different().get(0).theirs().version());
        assertEquals("5", r.different().get(0).mine().version());
        assertTrue(r.blocks());
    }

    @Test
    void anotherVersionAloneDoesNotBlock() {
        var r = ModCheck.compare(set(needed("create", "6")), set(needed("create", "5")));
        assertFalse(r.ok());
        assertFalse(r.blocks());
    }

    @Test
    void modsNobodyElseNeedsAreIgnoredBothWays() {
        assertTrue(ModCheck.compare(set(optional("minimap", "1")), set(optional("shaders", "2"))).ok());
        assertTrue(ModCheck.compare(set(optional("minimap", "1")), set(optional("minimap", "2"))).ok());
    }

    @Test
    void extraOnlyWhenItRefusesToConnect() {
        var r = ModCheck.compare(set(), set(needed("blocks", "1"), mutual("network", "1")));
        assertEquals(List.of("network"), ids(r.extra()));
        assertTrue(r.blocks());
    }

    @Test
    void bundledModsAreReportedAsTheirFileOnce() {
        ModSet world = set(needed("create", "6"), inside("ponder", "1", "create"), inside("flywheel", "1", "create"));
        assertEquals(List.of("create"), ids(ModCheck.compare(world, set()).missing()));

        ModSet older = set(needed("create", "5"), inside("ponder", "0.9", "create"));
        var r = ModCheck.compare(world, older);
        assertTrue(r.missing().isEmpty());
        assertEquals(1, r.different().size());
        assertEquals("create", r.different().get(0).theirs().id());
    }

    @Test
    void bundledModInstalledOnItsOwnCounts() {
        ModSet world = set(optional("pack", "1"), inside("lib", "2", "pack"));
        assertTrue(ModCheck.compare(world, set(needed("lib", "2"))).ok());
        assertEquals("lib", ModCheck.compare(world, set(needed("lib", "1"))).different().get(0).theirs().id());
    }

    @Test
    void extraIsNotRepeatedWhenTheVersionDiffers() {
        ModSet mine = set(needed("create", "7"), new Mod("newlib", "", "1", Need.BOTH_SIDES, "create"));
        var r = ModCheck.compare(set(needed("create", "6")), mine);
        assertEquals(1, r.different().size());
        assertTrue(r.extra().isEmpty());
    }

    private static Mod maybe(String id, String version, String container) {
        return new Mod(id, "The " + id, version, Need.MAYBE, container);
    }

    @Test
    void modsThatSayTheyAreOptionalOnlyWarn() {
        var r = ModCheck.compare(set(maybe("jade", "1", "jade")), set());
        assertEquals(List.of("jade"), ids(r.maybe()));
        assertFalse(r.ok());
        assertFalse(r.blocks());
        assertTrue(ModCheck.compare(set(), set(maybe("jade", "1", "jade"))).ok());
        assertEquals(1, ModCheck.compare(set(maybe("jade", "1", "jade")), set(maybe("jade", "2", "jade"))).different().size());
    }

    @Test
    void aFileIsNotBothMissingAndMaybe() {
        var r = ModCheck.compare(set(needed("create", "6"), maybe("ponder", "1", "create")), set());
        assertEquals(List.of("create"), ids(r.missing()));
        assertTrue(r.maybe().isEmpty());
    }

    @Test
    void sentListStillFindsEverything() {
        ModSet host = set(optional("minimap", "1"), optional("pack", "1"), inside("lib", "2", "pack"), needed("create", "6"));
        ModSet sent = ModSet.decode(host.forOthers().encode()).orElseThrow();
        assertTrue(sent.get("minimap").isEmpty());
        assertEquals(List.of("create", "pack"), ids(ModCheck.compare(sent, set()).missing()));
    }
}
