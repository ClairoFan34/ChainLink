package dev.chainlink.core.social;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Invites this player has received, at most one per sender (the newest). Invalid invites (world closed, sender
 * left, or older than Discord's 6 hours) are dropped, so closed worlds disappear from every list at once.
 *
 * @param <H> the native invite handle, owned by the book until it is removed; the {@code release} hook frees it
 */
public final class InviteBook<H> {
    public record Invite<H>(long senderId, String partyId, long receivedAtMillis, H handle) {}

    private final Map<Long, Invite<H>> bySender = new LinkedHashMap<>();
    private final java.util.function.Consumer<H> release;
    /** Worlds (Discord parties) we already joined: Discord may send their invite again, but it stays used. */
    private final java.util.Set<String> usedParties = new java.util.HashSet<>();

    public InviteBook(java.util.function.Consumer<H> release) {
        this.release = release;
    }

    /** Adds or replaces the sender's invite. Invalid invites only remove what's there. */
    public synchronized void put(long senderId, String partyId, boolean valid, long now, H handle) {
        if (partyId != null && usedParties.contains(partyId)) {
            if (!(bySender.get(senderId) instanceof Invite<H> cur && cur.handle() == handle)) release.accept(handle);
            return;
        }
        Invite<H> old = bySender.remove(senderId);
        if (old != null && old.handle() != handle) release.accept(old.handle());
        if (valid) bySender.put(senderId, new Invite<>(senderId, partyId, now, handle));
        else if (old == null || old.handle() != handle) release.accept(handle);
    }

    /** An invite changed validity (Discord's "invite updated"). */
    public synchronized void update(long senderId, String partyId, boolean valid, long now, H handle) {
        Invite<H> current = bySender.get(senderId);
        if (current != null && !current.partyId().equals(partyId)) {
            // An update for an older party: only matters if it became valid again, which makes it the newest.
            if (!valid) {
                release.accept(handle);
                return;
            }
        }
        put(senderId, partyId, valid, now, handle);
    }

    /** Drops the sender's invite (their world closed). Returns whether there was one. */
    public synchronized boolean remove(long senderId) {
        Invite<H> old = bySender.remove(senderId);
        if (old == null) return false;
        release.accept(old.handle());
        return true;
    }

    /** The sender's invite was accepted or their world joined: drop it and ignore it if Discord sends it again. */
    public synchronized boolean use(long senderId) {
        Invite<H> current = bySender.get(senderId);
        if (current == null) return false;
        if (current.partyId() != null && !current.partyId().isEmpty()) usedParties.add(current.partyId());
        return remove(senderId);
    }

    public synchronized Optional<Invite<H>> from(long senderId) {
        return Optional.ofNullable(bySender.get(senderId));
    }

    public synchronized List<Invite<H>> all() {
        List<Invite<H>> list = new ArrayList<>(bySender.values());
        Collections.reverse(list); // newest first
        return list;
    }

    /** Drops invites older than {@code maxAgeMillis} (Discord expires them after 6 hours). */
    public synchronized void expire(long now, long maxAgeMillis) {
        bySender.values().removeIf(i -> {
            if (now - i.receivedAtMillis() > maxAgeMillis) {
                release.accept(i.handle());
                return true;
            }
            return false;
        });
    }

    public synchronized void clear() {
        bySender.values().forEach(i -> release.accept(i.handle()));
        bySender.clear();
    }
}
