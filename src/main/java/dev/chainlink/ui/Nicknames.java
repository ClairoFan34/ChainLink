package dev.chainlink.ui;

import dev.chainlink.discord.Social;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;

import java.util.Optional;

/**
 * Shows a Discord friend's nickname instead of their Minecraft name above their head and in the player list. Only on
 * this player's screen: the server, chat and other players still see the Minecraft name. Only names that are plain
 * Minecraft names are swapped, so names a server or team formats (prefixes, ranks) are left alone.
 */
public final class Nicknames {
    private Nicknames() {}

    public static void onRenderNameTag(RenderNameTagEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        try {
            replace(event.getContent(), player.getGameProfile().getName()).ifPresent(event::setContent);
        } catch (Throwable ignored) {
            // a nametag is never worth breaking the game over
        }
    }

    /** The nickname, styled like the original, when {@code shown} is just this player's Minecraft name. */
    public static Optional<Component> replace(Component shown, String minecraftName) {
        if (shown == null || minecraftName == null || !shown.getString().equals(minecraftName)) return Optional.empty();
        return Social.get().nicknameFor(minecraftName).map(nick -> Component.literal(nick).withStyle(shown.getStyle()));
    }
}
