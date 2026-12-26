package dev.chainlink.ui;

import net.minecraft.client.gui.GuiGraphics;

import java.util.List;

/**
 * A part of a screen that scrolls by pixels, gliding to where the wheel sends it, with a thin bar that can be dragged.
 * Each frame: {@link #begin}, draw everything moved up by what it returns, then {@link #end}.
 */
public final class Scroller {
    /** How wide the bar is, and how much room a list leaves for it when it lies inside the list's box. */
    public static final int BAR = 2, ROOM = 6;
    /** How far one notch of the mouse wheel goes, and how far beside the thin bar it can still be grabbed. */
    private static final int STEP = 28, REACH = 4;

    /** Pixels down: where it's going, and where it is on the way there. */
    private double target, at;
    private long drawn;
    private int x, y, w, h, most, thumbH, first, barX;
    /** Where on the thumb it's held, or -1. */
    private double grab = -1;

    /**
     * Starts drawing the part at {@code x, y}, which is {@code w} by {@code h} and holds {@code content} pixels of height.
     * Nothing shows outside it.
     */
    public int begin(GuiGraphics g, List<Hit> hits, int x, int y, int w, int h, int content) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        most = Math.max(0, content - h);
        thumbH = most == 0 ? 0 : Math.min(h, Math.max(16, h * h / content));
        first = hits.size();
        glide();
        g.enableScissor(x, y, x + w, y + h);
        return (int) Math.round(at);
    }

    /** Ends the drawing: what slid out of sight can't be clicked, and the bar is drawn at {@code barX}. */
    public void end(GuiGraphics g, List<Hit> hits, int barX, int mx, int my) {
        g.disableScissor();
        for (int i = hits.size() - 1; i >= first; i--) {
            Hit hit = hits.get(i);
            int from = Math.max(hit.y(), y), to = Math.min(hit.y() + hit.h(), y + h);
            if (to <= from) hits.remove(i);
            else hits.set(i, new Hit(hit.x(), from, hit.w(), to - from, hit.action()));
        }
        this.barX = barX;
        if (most == 0) return;
        int ty = y + (int) Math.round((h - thumbH) * at / most);
        g.fill(barX, y, barX + BAR, y + h, Ore.BLACK);
        g.fill(barX, ty, barX + BAR, ty + thumbH, grab >= 0 || onBar(mx, my) ? Ore.WHITE : Ore.LIGHT_LOW);
    }

    /** The mouse's height for what's inside, so that nothing hidden past an edge lights up. */
    public int mouseY(int mx, int my) {
        return Ore.inside(mx, my, x, y, w, h) ? my : -1;
    }

    /** True once the last of it has been on the screen. */
    public boolean atEnd() {
        return at >= most;
    }

    public void top() {
        target = at = 0;
    }

    public void wheel(double dy) {
        target = Math.max(0, Math.min(most, target - dy * STEP));
    }

    /** Takes hold of the bar. On the thumb it stays where it was grabbed. Elsewhere the thumb jumps there. */
    public boolean click(double mx, double my) {
        if (most == 0 || !onBar(mx, my)) return false;
        double thumb = y + (h - thumbH) * at / most;
        grab = my >= thumb && my < thumb + thumbH ? my - thumb : thumbH / 2.0;
        drag(my);
        return true;
    }

    public boolean drag(double my) {
        if (grab < 0) return false;
        target = at = Math.max(0, Math.min(most, (my - grab - y) * most / Math.max(1, h - thumbH)));
        return true;
    }

    public void release() {
        grab = -1;
    }

    private boolean onBar(double mx, double my) {
        return mx >= barX - REACH && mx < barX + BAR + REACH && my >= y && my < y + h;
    }

    /** Moves part of the way to where it's going, by the time since the last frame, so it looks the same at any frame rate. */
    private void glide() {
        long now = System.nanoTime();
        double seconds = Math.min(0.1, (now - drawn) / 1e9);
        drawn = now;
        target = Math.max(0, Math.min(target, most));
        at += (target - at) * (1 - Math.exp(-seconds / 0.05));
        if (Math.abs(target - at) < 0.5) at = target;
        at = Math.max(0, Math.min(at, most));
    }
}
