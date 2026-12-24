package dev.chainlink.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.chainlink.ChainLinkClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes the menu key (K unless rebound) close the Chain Link menu as well as open it. While a text box has the
 * cursor the key types instead. Follows whatever key, mouse button or modifier is set in Controls; does nothing
 * when unbound.
 */
public final class MenuHotkey {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink");

    /** The key is still down from an earlier press, so further presses are the keyboard repeating it. */
    private static boolean held;

    private MenuHotkey() {}

    public static void register(IEventBus bus) {
        bus.addListener(MenuHotkey::onKeyInGame);
        bus.addListener(MenuHotkey::onKeyInScreen);
        bus.addListener(MenuHotkey::onKeyReleasedInScreen);
        bus.addListener(MenuHotkey::onClickBefore);
        bus.addListener(MenuHotkey::onClickAfter);
    }

    /** Opens the menu for presses made while playing. Called every tick. */
    public static void tick() {
        while (key().consumeClick()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen != null) continue;
            FriendsScreen menu = new FriendsScreen(null);
            mc.setScreen(menu);
            // After Tab or the arrow keys were used in an earlier menu, Minecraft puts the cursor in the search box
            // by itself, and the key would type there instead of closing the menu.
            menu.setFocused(null);
        }
    }

    private static KeyMapping key() {
        return ChainLinkClient.FRIENDS_KEY;
    }

    /** The key's own modifier (Ctrl, Shift, Alt), checked the same way as when it opens the menu. */
    private static boolean modifierDown() {
        return key().getKeyModifier().isActive(KeyConflictContext.IN_GAME);
    }

    private static boolean typing(Screen screen) {
        return screen.getFocused() instanceof EditBox box && box.canConsumeInput();
    }

    private static void onKeyInGame(InputEvent.Key event) {
        if (!key().matches(event.getKey(), event.getScanCode())) return;
        if (event.getAction() == InputConstants.REPEAT) {
            // Minecraft counts repeats as presses: holding the key after closing the menu would open it again.
            while (key().consumeClick()) { }
        } else {
            held = event.getAction() == InputConstants.PRESS;
        }
    }

    /** Runs only when the screen didn't use the key itself. */
    private static void onKeyInScreen(ScreenEvent.KeyPressed.Post event) {
        try {
            Screen screen = event.getScreen();
            if (!ChainLinkNav.isPage(screen) || !key().matches(event.getKeyCode(), event.getScanCode())
                    || !modifierDown() || typing(screen)) return;
            event.setCanceled(true); // otherwise the same press opens the menu again
            if (held) return;
            held = true;
            screen.onClose();
        } catch (Throwable t) {
            LOG.debug("Menu key failed (ignored)", t);
        }
    }

    private static void onKeyReleasedInScreen(ScreenEvent.KeyReleased.Pre event) {
        if (key().matches(event.getKeyCode(), event.getScanCode())) held = false;
    }

    /** Clicking away from a text box takes the cursor out of it, so the key closes the menu again. */
    private static void onClickBefore(ScreenEvent.MouseButtonPressed.Pre event) {
        Screen screen = event.getScreen();
        if (ChainLinkNav.isPage(screen) && screen.getFocused() instanceof EditBox box
                && !box.isMouseOver(event.getMouseX(), event.getMouseY())) {
            screen.setFocused(null);
        }
    }

    /** The key can also be set to a mouse button. */
    private static void onClickAfter(ScreenEvent.MouseButtonPressed.Post event) {
        try {
            if (event.wasClickHandled() || !ChainLinkNav.isPage(event.getScreen())
                    || !key().matchesMouse(event.getButton()) || !modifierDown()) return;
            event.setResult(ScreenEvent.MouseButtonPressed.Post.Result.FORCE_HANDLED);
            event.getScreen().onClose();
        } catch (Throwable t) {
            LOG.debug("Menu button failed (ignored)", t);
        }
    }
}
