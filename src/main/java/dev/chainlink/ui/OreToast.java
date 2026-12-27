package dev.chainlink.ui;

import dev.chainlink.discord.Social;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastComponent;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

/**
 * Chain Link's notifications, in the Ore look. The "is hosting" toast has a Join button: click it in any menu, or press
 * the Join key (J by default) while playing, since the mouse is captured in game. So does the one about a friend who
 * wants our version of a shared world, with an Open button.
 */
public final class OreToast implements Toast {
    private static final int W = 200, H = 32;
    private static final long HOSTING_MS = 12_000, WANTED_MS = 30_000, INFO_MS = 7_000;

    /** The toast with a button drawn most recently, for clicks and the Join key. Client thread only. */
    private static OreToast lastWithButton;

    private final Runnable action; // null for plain notices
    private final String button, keyHint; // translation keys
    private final String name;
    private final java.util.Optional<String> minecraftName; // for the skin head
    private final Component title;
    private final Component body;
    private final long showFor;
    private float screenX = -1, screenY = -1;
    private long lastDrawn;
    private boolean used;

    private OreToast(Runnable action, String button, String keyHint, String name, java.util.Optional<String> minecraftName, Component title,
                     Component body, long showFor) {
        this.action = action;
        this.button = button;
        this.keyHint = keyHint;
        this.name = name;
        this.minecraftName = minecraftName;
        this.title = title;
        this.body = body;
        this.showFor = showFor;
    }

    public static void hosting(long hostId, String who) {
        add(new OreToast(() -> Social.get().join(hostId), "chainlink.friends.join", "chainlink.hosting.toast.key", who, Social.get().minecraftName(hostId),
                Component.translatable("chainlink.hosting.toast.title", who), Component.translatable("chainlink.hosting.toast.body"), HOSTING_MS));
    }

    /** A friend would like our version of a shared world. {@code open} is null when we're busy in another world. */
    public static void wanted(long friendId, String who, String world, Runnable open) {
        add(new OreToast(open, "chainlink.offered.host", "chainlink.wanted.toast.key", who, Social.get().minecraftName(friendId),
                Component.translatable("chainlink.wanted.toast.title", who, world),
                Component.translatable(open == null ? "chainlink.wanted.toast.busy" : "chainlink.wanted.toast.body", who), WANTED_MS));
    }

    public static void closed(String who, java.util.Optional<String> minecraftName) {
        add(new OreToast(null, "", "", who, minecraftName, Component.translatable("chainlink.closed.toast.title", who),
                Component.translatable("chainlink.closed.toast.body"), INFO_MS));
    }

    public static void info(Component title, Component body) {
        add(new OreToast(null, "", "", "", java.util.Optional.empty(), title, body, INFO_MS));
    }

    private static void add(OreToast toast) {
        try {
            Minecraft.getInstance().getToasts().addToast(toast);
        } catch (Throwable ignored) {
            // a notification is never worth a crash
        }
    }

    @Override
    public int width() {
        return W;
    }

    @Override
    public int height() {
        return H;
    }

    @Override
    public Visibility render(GuiGraphics g, ToastComponent toasts, long time) {
        Font font = toasts.getMinecraft().font;
        Ore.panel(g, 0, 0, W, H);
        boolean hasButton = action != null;
        int textX = 8;
        if (!name.isEmpty()) {
            Ore.avatar(g, font, 6, 6, 20, name, minecraftName, !hasButton);
            textX = 32;
        }
        int textW = W - textX - (hasButton ? 52 : 6);
        g.drawString(font, Ore.fit(font, title.getString(), textW), textX, 7, Ore.WHITE, false);
        Component second = hasButton && Minecraft.getInstance().screen == null && JoinKey.bound()
                ? Component.translatable(keyHint, JoinKey.label()) : body;
        g.drawString(font, Ore.fit(font, second.getString(), textW), textX, 19, Ore.MUTED, false);
        if (hasButton) {
            Ore.button(g, font, W - 48, 7, 42, 18, Component.translatable(button), Ore.Style.GREEN,
                    false, !used);
            Matrix4f m = g.pose().last().pose();
            screenX = m.m30();
            screenY = m.m31();
            lastDrawn = System.currentTimeMillis();
            lastWithButton = this;
        }
        return time >= showFor || used ? Visibility.HIDE : Visibility.SHOW;
    }

    private boolean showing() {
        return !used && System.currentTimeMillis() - lastDrawn < 250;
    }

    private void press() {
        used = true;
        action.run();
    }

    /** A click in a menu. Returns true when it hit a toast's button. */
    public static boolean click(double mx, double my) {
        OreToast t = lastWithButton;
        if (t == null || !t.showing() || t.screenX < 0) return false;
        if (!Ore.inside(mx, my, (int) t.screenX + W - 48, (int) t.screenY + 7, 42, 18)) return false;
        t.press();
        return true;
    }

    /** The Join key while playing. Presses the button on screen, if any (you're asked before you leave a world to join). */
    public static void joinKey() {
        OreToast t = lastWithButton;
        if (t != null && t.showing()) t.press();
    }

    /** Names the Join key for the toast hint. */
    static final class JoinKey {
        static boolean bound() {
            return !dev.chainlink.ChainLinkClient.JOIN_KEY.isUnbound();
        }

        static String label() {
            try {
                return dev.chainlink.ChainLinkClient.JOIN_KEY.getTranslatedKeyMessage().getString();
            } catch (Throwable t) {
                return "J";
            }
        }
    }
}
