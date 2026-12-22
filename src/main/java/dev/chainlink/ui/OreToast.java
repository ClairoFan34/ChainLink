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
 * the Join key (J by default) while playing, since the mouse is captured in game.
 */
public final class OreToast implements Toast {
    private static final int W = 200, H = 32;
    private static final long HOSTING_MS = 12_000, INFO_MS = 7_000;

    /** The "is hosting" toast drawn most recently, for clicks and the Join key. Client thread only. */
    private static OreToast lastHosting;

    private final long hostId; // 0 for plain notices
    private final String name;
    private final java.util.Optional<String> minecraftName; // for the skin head
    private final Component title;
    private final Component body;
    private final long showFor;
    private float screenX = -1, screenY = -1;
    private long lastDrawn;
    private boolean used;

    private OreToast(long hostId, String name, java.util.Optional<String> minecraftName, Component title,
                     Component body, long showFor) {
        this.hostId = hostId;
        this.name = name;
        this.minecraftName = minecraftName;
        this.title = title;
        this.body = body;
        this.showFor = showFor;
    }

    public static void hosting(long hostId, String who) {
        add(new OreToast(hostId, who, Social.get().minecraftName(hostId), Component.translatable("chainlink.hosting.toast.title", who),
                Component.translatable("chainlink.hosting.toast.body"), HOSTING_MS));
    }

    public static void closed(String who, java.util.Optional<String> minecraftName) {
        add(new OreToast(0, who, minecraftName, Component.translatable("chainlink.closed.toast.title", who),
                Component.translatable("chainlink.closed.toast.body"), INFO_MS));
    }

    public static void info(Component title, Component body) {
        add(new OreToast(0, "", java.util.Optional.empty(), title, body, INFO_MS));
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
        boolean hosting = hostId != 0;
        int textX = 8;
        if (!name.isEmpty()) {
            Ore.avatar(g, font, 6, 6, 20, name, minecraftName, !hosting);
            textX = 32;
        }
        int textW = W - textX - (hosting ? 52 : 6);
        g.drawString(font, Ore.fit(font, title.getString(), textW), textX, 7, Ore.WHITE, false);
        Component second = hosting && Minecraft.getInstance().screen == null && JoinKey.bound()
                ? Component.translatable("chainlink.hosting.toast.key", JoinKey.label()) : body;
        g.drawString(font, Ore.fit(font, second.getString(), textW), textX, 19, Ore.MUTED, false);
        if (hosting) {
            Ore.button(g, font, W - 48, 7, 42, 18, Component.translatable("chainlink.friends.join"), Ore.Style.GREEN,
                    false, !used);
            Matrix4f m = g.pose().last().pose();
            screenX = m.m30();
            screenY = m.m31();
            lastDrawn = System.currentTimeMillis();
            lastHosting = this;
        }
        return time >= showFor || used ? Visibility.HIDE : Visibility.SHOW;
    }

    private boolean showing() {
        return !used && System.currentTimeMillis() - lastDrawn < 250;
    }

    private void join() {
        used = true;
        Social.get().join(hostId);
    }

    /** A click in a menu. Returns true when it hit a toast's Join button. */
    public static boolean click(double mx, double my) {
        OreToast t = lastHosting;
        if (t == null || !t.showing() || t.screenX < 0) return false;
        if (!Ore.inside(mx, my, (int) t.screenX + W - 48, (int) t.screenY + 7, 42, 18)) return false;
        t.join();
        return true;
    }

    /** The Join key while playing. Joins the world on screen, if any (you're asked first if you're in a world). */
    public static void joinKey() {
        OreToast t = lastHosting;
        if (t != null && t.showing()) t.join();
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
