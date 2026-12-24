package dev.chainlink.compat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.chainlink.core.mods.ModSet;
import dev.chainlink.core.mods.StatusMods;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.Optional;

/** A friend's world that runs on another Minecraft version: says so, instead of comparing mods that can't match. */
public final class OtherVersion {
    private OtherVersion() {}

    /** As {@link StatusMods#read}, but shows a message in place of the check for a world on another version. */
    public static Optional<ModSet> read(String status, Screen before) {
        String theirs = other(status, SharedConstants.getCurrentVersion().getProtocolVersion());
        if (theirs == null) return StatusMods.read(status);
        Minecraft mc = Minecraft.getInstance();
        Screen checking = mc.screen;
        // Runs before the check's own answer, which stops when its screen is gone.
        mc.execute(() -> {
            if (mc.screen != checking) return; // cancelled
            mc.setScreen(new DisconnectedScreen(before, CommonComponents.CONNECT_FAILED, Component.translatable(
                    "chainlink_forge.other_version", theirs, SharedConstants.getCurrentVersion().getName())));
        });
        return Optional.empty();
    }

    /** The version's name when it isn't ours, else null, also when the status doesn't say. */
    static String other(String status, int ours) {
        try {
            JsonObject version = JsonParser.parseString(status).getAsJsonObject().getAsJsonObject("version");
            return version.get("protocol").getAsInt() == ours ? null : version.get("name").getAsString();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
