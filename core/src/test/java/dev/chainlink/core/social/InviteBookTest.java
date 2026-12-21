package dev.chainlink.core.social;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class InviteBookTest {
    private final List<String> released = new ArrayList<>();
    private final InviteBook<String> book = new InviteBook<>(released::add);

    @Test
    void keepsNewestPerSenderAndReleasesOld() {
        book.put(1, "p1", true, 0, "h1");
        book.put(1, "p2", true, 10, "h2");
        assertEquals("h2", book.from(1).orElseThrow().handle());
        assertEquals(List.of("h1"), released);
    }

    @Test
    void usedInviteStaysGoneWhenSentAgain() {
        book.put(1, "p1", true, 0, "h1");
        assertTrue(book.use(1));
        assertFalse(book.use(1));
        book.put(1, "p1", true, 5, "h1again");
        book.update(1, "p1", true, 6, "h1update");
        assertTrue(book.from(1).isEmpty());
        assertEquals(List.of("h1", "h1again", "h1update"), released);
        // A new world from the same friend is a new invite.
        book.put(1, "p2", true, 10, "h2");
        assertEquals("h2", book.from(1).orElseThrow().handle());
    }

    @Test
    void removeReleasesOnlyOnce() {
        book.put(1, "p1", true, 0, "h1");
        assertTrue(book.remove(1));
        assertFalse(book.remove(1));
        assertTrue(book.from(1).isEmpty());
        assertEquals(List.of("h1"), released);
    }

    @Test
    void invalidUpdateRemovesInvite() {
        book.put(1, "p1", true, 0, "h1");
        book.update(1, "p1", false, 5, "h1u");
        assertTrue(book.from(1).isEmpty());
        assertTrue(released.containsAll(List.of("h1", "h1u")));
    }

    @Test
    void invalidUpdateForOlderPartyIsIgnored() {
        book.put(1, "new", true, 0, "h1");
        book.update(1, "old", false, 5, "hx");
        assertEquals("h1", book.from(1).orElseThrow().handle());
        assertEquals(List.of("hx"), released);
    }

    @Test
    void invalidNewInviteIsReleasedNotStored() {
        book.put(2, "p", false, 0, "h");
        assertTrue(book.from(2).isEmpty());
        assertEquals(List.of("h"), released);
    }

    @Test
    void expiresOldInvitesAndListsNewestFirst() {
        book.put(1, "a", true, 0, "h1");
        book.put(2, "b", true, 100, "h2");
        assertEquals(List.of(2L, 1L), book.all().stream().map(InviteBook.Invite::senderId).toList());
        book.expire(6 * 3600_000L + 50, 6 * 3600_000L);
        assertEquals(List.of(2L), book.all().stream().map(InviteBook.Invite::senderId).toList());
        assertEquals(List.of("h1"), released);
    }

    @Test
    void clearReleasesEverything() {
        book.put(1, "a", true, 0, "h1");
        book.put(2, "b", true, 0, "h2");
        book.clear();
        assertTrue(book.all().isEmpty());
        assertEquals(2, released.size());
    }
}
