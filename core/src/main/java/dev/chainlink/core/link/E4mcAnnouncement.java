package dev.chainlink.core.link;

import java.util.List;
import java.util.Optional;

/**
 * Recognises e4mc's "domain assigned" chat line from the pieces of a chat message, without
 * depending on Minecraft classes, so the rule can be unit-tested.
 *
 * <p>e4mc sends a translatable message with this key, and puts the address in a
 * "copy to clipboard" click action. The click action is present even when e4mc's
 * "hide domain in chat" option is on, so it is the source we trust.
 */
public final class E4mcAnnouncement {
    /** Translation key e4mc uses for the message (e4mc 5.x and 6.x). */
    public static final String DOMAIN_ASSIGNED_KEY = "text.e4mc_minecraft.domainAssigned";

    private E4mcAnnouncement() {}

    /**
     * @param translationKeys every translation key found in the message tree
     * @param copyToClipboardValues every "copy to clipboard" click value found in the message tree
     * @return the join address, or empty when this is not e4mc's announcement
     */
    public static Optional<JoinAddress> extract(List<String> translationKeys, List<String> copyToClipboardValues) {
        if (translationKeys == null || !translationKeys.contains(DOMAIN_ASSIGNED_KEY)) return Optional.empty();
        if (copyToClipboardValues == null) return Optional.empty();
        for (String value : copyToClipboardValues) {
            Optional<JoinAddress> address = JoinAddress.parse(value);
            if (address.isPresent()) return address;
        }
        return Optional.empty();
    }
}
