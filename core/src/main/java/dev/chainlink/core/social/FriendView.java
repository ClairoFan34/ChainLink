package dev.chainlink.core.social;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Sorts Discord friends into the sections of the friends list. Pure data, so it's unit-tested.
 * Nothing here is ever written to disk.
 */
public final class FriendView {
    public enum Section { PLAYING, IN_MINECRAFT, ONLINE, OFFLINE }

    /** The Chain Link-only friendship Discord stores for us ("game friend"). */
    public enum Link { NONE, FRIEND, REQUEST_SENT, REQUEST_RECEIVED }

    /**
     * One friend.
     *
     * @param where       where their Chain Link says they are; empty when they aren't running Chain Link
     * @param minecraftName from their own Chain Link, else a name the host typed this session, else empty
     * @param canJoin   whether they have a world open that we're allowed to join
     */
    public record Friend(long discordId, String displayName, boolean online, Optional<Presence.Where> where,
                         Optional<String> minecraftName, boolean canJoin, Link link) {
        public Friend(long discordId, String displayName, boolean online, Optional<Presence.Where> where,
                      Optional<String> minecraftName, boolean canJoin) {
            this(discordId, displayName, online, where, minecraftName, canJoin, Link.NONE);
        }

        public Section section() {
            if (where.isPresent() && where.get() != Presence.Where.MENUS) return Section.PLAYING;
            if (where.isPresent()) return Section.IN_MINECRAFT;
            return online ? Section.ONLINE : Section.OFFLINE;
        }

        public boolean hasChainLink() {
            return where.isPresent();
        }
    }

    public record Group(Section section, List<Friend> friends) {}

    private FriendView() {}

    /**
     * Only friends who use Chain Link: running it now, Chain Link friends (stored by Discord, so they show while
     * offline), seen running it before, or hosting a world we can join. Discord can't tell us who has Chain Link while it's
     * closed, so a friend first appears once seen running it, and then stays listed while offline.
     */
    public static List<Friend> chainLinkOnly(List<Friend> friends, java.util.Set<Long> everSeen) {
        return friends.stream()
                .filter(f -> f.hasChainLink() || f.canJoin() || f.link() != Link.NONE
                        || everSeen.contains(f.discordId()))
                .toList();
    }

    /**
     * The rest of the friends list: friends {@link #chainLinkOnly} leaves out, so the two lists never overlap and
     * together hold every friend. Some of these may have Chain Link and just haven't been seen running it yet.
     */
    public static List<Friend> withoutChainLink(List<Friend> friends, java.util.Set<Long> everSeen) {
        java.util.Set<Long> with = new java.util.HashSet<>();
        for (Friend f : chainLinkOnly(friends, everSeen)) with.add(f.discordId());
        return friends.stream().filter(f -> !with.contains(f.discordId())).toList();
    }

    /** Groups in display order, empty groups left out. Joinable worlds first, then by name, within a group. */
    public static List<Group> group(List<Friend> friends, String search) {
        String q = search == null ? "" : search.strip().toLowerCase(Locale.ROOT);
        List<Group> out = new ArrayList<>();
        for (Section s : Section.values()) {
            List<Friend> in = friends.stream()
                    .filter(f -> f.section() == s)
                    .filter(f -> q.isEmpty() || f.displayName().toLowerCase(Locale.ROOT).contains(q)
                            || f.minecraftName().map(n -> n.toLowerCase(Locale.ROOT).contains(q)).orElse(false))
                    .sorted(Comparator.comparing((Friend f) -> !f.canJoin())
                            .thenComparing(f -> f.displayName().toLowerCase(Locale.ROOT)))
                    .toList();
            if (!in.isEmpty()) out.add(new Group(s, in));
        }
        return out;
    }

    /** One part of the "Who can join" list. */
    public record PickGroup(boolean chainLink, boolean online, List<Friend> friends) {}

    /**
     * The "Who can join" list: Chain Link friends online, then offline, then other Discord friends online, then
     * offline. Empty parts are left out. Online friends keep the order of {@link #group}, so those playing come first.
     */
    public static List<PickGroup> pickGroups(List<Friend> withChainLink, List<Friend> others, String search) {
        List<PickGroup> out = new ArrayList<>();
        for (boolean chainLink : new boolean[] {true, false}) {
            List<Friend> online = new ArrayList<>(), offline = new ArrayList<>();
            for (Group g : group(chainLink ? withChainLink : others, search)) {
                (g.section() == Section.OFFLINE ? offline : online).addAll(g.friends());
            }
            if (!online.isEmpty()) out.add(new PickGroup(chainLink, true, List.copyOf(online)));
            if (!offline.isEmpty()) out.add(new PickGroup(chainLink, false, List.copyOf(offline)));
        }
        return out;
    }

    /**
     * Whether a Discord name is a nickname, that is, not just the player's Minecraft name. Case, spaces and
     * punctuation don't count, so "Steve", "steve" and "Ste_ve" are the same name. Unknown Minecraft name: false.
     */
    public static boolean isNickname(String discordName, Optional<String> minecraftName) {
        if (discordName == null || minecraftName == null || minecraftName.isEmpty()) return false;
        String nick = plain(discordName);
        return !nick.isEmpty() && !nick.equals(plain(minecraftName.get()));
    }

    private static String plain(String name) {
        return name.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(java.util.Locale.ROOT);
    }
}
