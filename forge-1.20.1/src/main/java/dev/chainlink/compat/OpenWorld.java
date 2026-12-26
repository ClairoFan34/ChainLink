package dev.chainlink.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;

/** Opening a world with something to run when the player cancels, as newer Minecraft versions do. */
public final class OpenWorld {
    private OpenWorld() {}

    public static void open(Minecraft mc, String folder, Runnable onCancel) {
        mc.createWorldOpenFlows().loadLevel(new Cancelled(onCancel), folder);
    }

    /** 1.20.1 goes back to a screen instead. This one only passes that on. */
    private static final class Cancelled extends Screen {
        private final Runnable onCancel;

        Cancelled(Runnable onCancel) {
            super(CommonComponents.EMPTY);
            this.onCancel = onCancel;
        }

        @Override
        protected void init() {
            minecraft.tell(() -> {
                if (minecraft.screen == this) onCancel.run();
            });
        }
    }
}
