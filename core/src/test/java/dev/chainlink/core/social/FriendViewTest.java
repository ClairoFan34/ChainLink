package dev.chainlink.core.social;

import dev.chainlink.core.social.FriendView.Friend;
import dev.chainlink.core.social.FriendView.Section;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class FriendViewTest {
    private static Friend f(long id, String name, boolean online, Presence.Where where, boolean canJoin) {
        return new Friend(id, name, online, Optional.ofNullable(where), Optional.empty(), canJoin);
    }

    @Test
    void sectionsFollowPresence() {
        assertEquals(Section.PLAYING, f(1, "a", true, Presence.Where.HOSTING, false).section());
        assertEquals(Section.PLAYING, f(1, "a", true, Presence.Where.IN_WORLD, false).section());
        assertEquals(Section.IN_MINECRAFT, f(1, "a", true, Presence.Where.MENUS, false).section());
        assertEquals(Section.ONLINE, f(1, "a", true, null, false).section());
        assertEquals(Section.OFFLINE, f(1, "a", false, null, false).section());
    }

    @Test
    void groupsInOrderWithJoinableFirstAndEmptyGroupsSkipped() {
        List<FriendView.Group> g = FriendView.group(List.of(
                f(1, "zed", true, Presence.Where.HOSTING, false),
                f(2, "amy", true, Presence.Where.HOSTING, false),
                f(3, "bob", true, Presence.Where.HOSTING, true),
                f(4, "cat", false, null, false)), "");
        assertEquals(2, g.size());
        assertEquals(Section.PLAYING, g.get(0).section());
        assertEquals(List.of("bob", "amy", "zed"), g.get(0).friends().stream().map(Friend::displayName).toList());
        assertEquals(Section.OFFLINE, g.get(1).section());
    }

    @Test
    void searchMatchesDisplayOrMinecraftName() {
        Friend withName = new Friend(5, "Sam", true, Optional.of(Presence.Where.MENUS), Optional.of("SamTheBuilder"), false);
        List<FriendView.Group> g = FriendView.group(List.of(withName, f(6, "Pele", true, null, false)), "builder");
        assertEquals(1, g.size());
        assertEquals("Sam", g.get(0).friends().get(0).displayName());
        assertTrue(FriendView.group(List.of(withName), "nobody").isEmpty());
    }

    @Test
    void chainLinkOnlyKeepsRunningSeenAndInviting() {
        List<Friend> all = List.of(
                f(1, "runs", true, Presence.Where.MENUS, false),
                f(2, "seen", false, null, false),
                f(3, "invites", true, null, true),
                f(4, "never", true, null, false));
        assertEquals(List.of(1L, 2L, 3L),
                FriendView.chainLinkOnly(all, java.util.Set.of(2L)).stream().map(Friend::discordId).toList());
    }

    @Test
    void chainLinkFriendsShowWhileOffline() {
        Friend offlineLinked = new Friend(9, "linked", false, Optional.empty(), Optional.empty(), false, FriendView.Link.FRIEND);
        Friend asked = new Friend(10, "asked", false, Optional.empty(), Optional.empty(), false, FriendView.Link.REQUEST_RECEIVED);
        assertEquals(List.of(9L, 10L),
                FriendView.chainLinkOnly(List.of(offlineLinked, asked, f(11, "x", false, null, false)), java.util.Set.of())
                        .stream().map(Friend::discordId).toList());
        assertEquals(Section.OFFLINE, offlineLinked.section());
    }

    @Test
    void withoutChainLinkIsTheRestOfTheList() {
        Friend linked = new Friend(20, "linked", false, Optional.empty(), Optional.empty(), false, FriendView.Link.FRIEND);
        List<Friend> all = List.of(
                f(1, "runs", true, Presence.Where.MENUS, false),
                f(2, "seen", false, null, false),
                f(3, "invites", true, null, true),
                f(4, "never", true, null, false),
                f(5, "offline", false, null, false),
                linked);
        assertEquals(List.of(4L, 5L),
                FriendView.withoutChainLink(all, java.util.Set.of(2L)).stream().map(Friend::discordId).toList());
        assertEquals(all.size(), FriendView.chainLinkOnly(all, java.util.Set.of(2L)).size()
                + FriendView.withoutChainLink(all, java.util.Set.of(2L)).size());
    }

    @Test
    void nicknameOnlyWhenDiscordNameDiffersFromMinecraftName() {
        assertTrue(FriendView.isNickname("ImShur", Optional.of("Shurberry")));
        assertFalse(FriendView.isNickname("Shurberry", Optional.of("Shurberry")));
        assertFalse(FriendView.isNickname("shurberry", Optional.of("Shurberry")));
        assertFalse(FriendView.isNickname("Shur Berry", Optional.of("Shur_berry")));
        assertFalse(FriendView.isNickname("ImShur", Optional.empty()));
        assertFalse(FriendView.isNickname("", Optional.of("Shurberry")));
    }

    @Test
    void whoCanJoinListsChainLinkFriendsFirstThenOnlineBeforeOffline() {
        var link = List.of(f(1, "Aoff", false, null, false), f(2, "Zon", true, null, false),
                f(3, "Yplaying", true, Presence.Where.IN_WORLD, false));
        var others = List.of(f(4, "Boff", false, null, false), f(5, "Con", true, null, false));
        var groups = FriendView.pickGroups(link, others, "");
        assertEquals(List.of(3L, 2L, 1L, 5L, 4L),
                groups.stream().flatMap(g -> g.friends().stream()).map(FriendView.Friend::discordId).toList());
        assertEquals(List.of(true, true, false, false), groups.stream().map(FriendView.PickGroup::chainLink).toList());
        assertEquals(List.of(true, false, true, false), groups.stream().map(FriendView.PickGroup::online).toList());
        assertEquals(1, FriendView.pickGroups(link, others, "con").size());
    }
}
