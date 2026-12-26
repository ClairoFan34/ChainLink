package dev.chainlink.ui;

import net.minecraft.client.gui.screens.Screen;

/** Worlds are upgraded from 1.20.1 to 1.21.1, so there is nothing to upgrade here. */
final class UpgradeScreen {
    private UpgradeScreen() {}

    static boolean available() {
        return false;
    }

    static void open(Screen parent) {}
}
