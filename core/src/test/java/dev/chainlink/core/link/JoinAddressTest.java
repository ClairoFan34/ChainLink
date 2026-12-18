package dev.chainlink.core.link;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class JoinAddressTest {
    @Test
    void parsesTypicalE4mcDomain() {
        JoinAddress a = JoinAddress.parse("lively-otter.eu.e4mc.link").orElseThrow();
        assertEquals("lively-otter.eu.e4mc.link", a.host());
        assertEquals(-1, a.port());
        assertEquals("lively-otter.eu.e4mc.link", a.serverAddress());
    }

    @Test
    void normalisesCaseWhitespaceAndTrailingDot() {
        assertEquals("abc.e4mc.link", JoinAddress.parse("  ABC.e4mc.link. \n").orElseThrow().serverAddress());
    }

    @Test
    void keepsExplicitPort() {
        JoinAddress a = JoinAddress.parse("abc.e4mc.link:25565").orElseThrow();
        assertEquals(25565, a.port());
        assertEquals("abc.e4mc.link:25565", a.serverAddress());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "localhost", "https://abc.e4mc.link", "abc.e4mc.link/path", "abc e4mc.link",
            "abc.e4mc.link:", "abc.e4mc.link:0", "abc.e4mc.link:70000", "abc.e4mc.link:12a",
            "-abc.e4mc.link", "abc-.e4mc.link", "abc..link", "192.168.1.5", "§aabc.e4mc.link",
            "abc.e4mc.link\n@everyone", "<@123>.link", "a_b.e4mc.link"
    })
    void rejectsAnythingThatIsNotABareHostname(String raw) {
        assertTrue(JoinAddress.parse(raw).isEmpty(), raw);
    }

    @Test
    void rejectsNullAndOverlongInput() {
        assertTrue(JoinAddress.parse(null).isEmpty());
        assertTrue(JoinAddress.parse("a".repeat(64) + ".link").isEmpty());
        assertTrue(JoinAddress.parse(("abcdefghij.").repeat(25) + "link").isEmpty());
    }
}
