package dev.chainlink.ui;

import dev.chainlink.shared.LastPlayed;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Optional;

/** Who played a shared world last and when, in words. */
public final class LastPlayedText {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault());

    private LastPlayedText() {}

    /** For a world in the Singleplayer list. Empty when it isn't shared. */
    public static Optional<Component> inList(String folder) {
        return LastPlayed.in(folder).map(LastPlayedText::of);
    }

    static Component of(LastPlayed.World world) {
        return world.player() == null ? Component.translatable("chainlink.played.you", when(world.at()))
                : Component.translatable("chainlink.played.by", world.player(), when(world.at()));
    }

    /** Like "yesterday 9:14 PM", or the date when it's longer ago. */
    static Component when(Instant at) {
        LocalDate day = LocalDate.ofInstant(at, ZoneId.systemDefault()), today = LocalDate.now();
        String key = day.equals(today) ? "chainlink.when.today" : day.equals(today.minusDays(1)) ? "chainlink.when.yesterday" : null;
        // Minecraft's font lacks the narrow space that some have before AM.
        return key == null ? Component.literal(CopiesScreen.when(at))
                : Component.translatable(key, TIME.format(at).replace('\u202f', ' '));
    }
}
