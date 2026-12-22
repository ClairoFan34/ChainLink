package dev.chainlink.core.social;

import dev.chainlink.core.link.JoinAddress;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JoinDeskTest {
    private static final JoinAddress ADDRESS = JoinAddress.parse("lively-otter.eu.e4mc.link").orElseThrow();
    private static final List<UUID> ALLOWED = List.of(new UUID(1, 1));
    private final JoinDesk desk = new JoinDesk();

    private String status(long now, JoinKeys... asking) {
        List<String> keys = new ArrayList<>();
        for (JoinKeys k : asking) keys.add(k.publicKey());
        String id = desk.partyId(keys, ADDRESS, ALLOWED, now);
        assertTrue(id.length() <= HostBeacon.MAX_LENGTH, id);
        assertFalse(id.contains("lively"), id);
        return id;
    }

    private static Optional<JoinAddress> read(String status, JoinKeys who) {
        return HostBeacon.Answer.parse(status).flatMap(a -> a.read(who));
    }

    @Test
    void onlyTheFriendWhoAskedCanReadTheAddress() {
        JoinKeys alex = new JoinKeys(), eve = new JoinKeys();
        String status = status(0, alex);
        assertEquals(ADDRESS, read(status, alex).orElseThrow());
        assertTrue(read(status, eve).isEmpty());
    }

    @Test
    void saysTheWorldIsOpenBeforeAndAfterAnswering() {
        JoinKeys alex = new JoinKeys();
        assertTrue(HostBeacon.parse(status(0)).orElseThrow().allows(ALLOWED.get(0)));
        assertTrue(HostBeacon.parse(status(1000, alex)).isEmpty());
        assertEquals(desk.session(), HostBeacon.parse(status(5000)).orElseThrow().session());
    }

    @Test
    void sameAnswerWhileTheyKeepAsking() {
        JoinKeys alex = new JoinKeys();
        assertEquals(status(0, alex), status(20_000, alex));
    }

    @Test
    void everyoneGetsATurnWhenManyAsk() {
        JoinKeys[] all = new JoinKeys[5];
        for (int i = 0; i < all.length; i++) all[i] = new JoinKeys();
        Set<JoinKeys> served = new HashSet<>();
        for (long now = 0; now < 40_000; now += 1000) {
            String status = status(now, all);
            for (JoinKeys k : all) if (read(status, k).isPresent()) served.add(k);
        }
        assertEquals(5, served.size());
    }

    @Test
    void stopsAnsweringSomeoneWhoNeverStopsAsking() {
        JoinKeys alex = new JoinKeys();
        status(0, alex);
        assertTrue(HostBeacon.parse(status(JoinDesk.MAX_MS, alex)).isPresent());
        assertTrue(HostBeacon.parse(status(JoinDesk.MAX_MS + 1000, alex)).isPresent());
    }

    @Test
    void badKeysAndChangedAnswersAreIgnored() {
        assertTrue(HostBeacon.parse(desk.partyId(List.of("A".repeat(43)), ADDRESS, ALLOWED, 0)).isPresent());
        JoinKeys alex = new JoinKeys();
        String status = status(0, alex);
        char last = status.charAt(status.length() - 3);
        String changed = status.substring(0, status.length() - 3) + (last == 'A' ? 'B' : 'A') + status.substring(status.length() - 2);
        assertTrue(read(changed, alex).isEmpty());
    }

    @Test
    void addressesOutsideE4mcAndWithPortsSurvive() {
        for (String text : new String[] {"play.example.com:25570", "a.e4mc.link", "a.e4mc.link:1234"}) {
            JoinAddress a = JoinAddress.parse(text).orElseThrow();
            assertEquals(a, HostBeacon.unpack(HostBeacon.pack(a)).orElseThrow());
        }
    }

    @Test
    void addressTooLongToSendLeavesTheWorldListed() {
        JoinAddress huge = JoinAddress.parse("a".repeat(60) + "." + "b".repeat(60) + ".example.com").orElseThrow();
        assertTrue(HostBeacon.parse(desk.partyId(List.of(new JoinKeys().publicKey()), huge, ALLOWED, 0)).isPresent());
    }
}
