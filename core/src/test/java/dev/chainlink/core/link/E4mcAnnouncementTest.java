package dev.chainlink.core.link;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class E4mcAnnouncementTest {
    private static final String KEY = E4mcAnnouncement.DOMAIN_ASSIGNED_KEY;

    @Test
    void readsAddressFromCopyAction() {
        var result = E4mcAnnouncement.extract(
                List.of(KEY, "chat.copy.click", "text.e4mc_minecraft.clickToStop"),
                List.of("lively-otter.eu.e4mc.link"));
        assertEquals("lively-otter.eu.e4mc.link", result.orElseThrow().serverAddress());
    }

    @Test
    void worksWhenE4mcHidesTheDomainInChat() {
        // With hideDomainInChat, the visible text is a translation, but the copy action still holds the domain.
        var result = E4mcAnnouncement.extract(
                List.of(KEY, "text.e4mc_minecraft.hiddenDomain"),
                List.of("x.e4mc.link"));
        assertTrue(result.isPresent());
    }

    @Test
    void skipsCopyValuesThatAreNotAddresses() {
        var result = E4mcAnnouncement.extract(List.of(KEY), List.of("/e4mc stop", "ok.e4mc.link"));
        assertEquals("ok.e4mc.link", result.orElseThrow().host());
    }

    @Test
    void ignoresOtherMessages() {
        assertTrue(E4mcAnnouncement.extract(List.of("chat.type.text"), List.of("a.e4mc.link")).isEmpty());
        assertTrue(E4mcAnnouncement.extract(List.of(), List.of()).isEmpty());
        assertTrue(E4mcAnnouncement.extract(null, null).isEmpty());
        assertTrue(E4mcAnnouncement.extract(List.of(KEY), List.of()).isEmpty());
    }
}
