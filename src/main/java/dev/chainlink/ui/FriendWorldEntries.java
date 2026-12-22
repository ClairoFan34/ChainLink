package dev.chainlink.ui;

import dev.chainlink.discord.DiscordSession;
import dev.chainlink.discord.Social;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * The "Friends' worlds" section at the top of the multiplayer server list: only open worlds you're allowed to join, each
 * with a Join button. A world leaves the list as soon as its host closes it.
 *
 * <p>No mixin is needed: the list is a normal widget of the screen, and its entries are a public list. The
 * section is checked every tick and rebuilt when the worlds change or Minecraft rebuilt the list.
 */
public final class FriendWorldEntries {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/ui");

    private FriendWorldEntries() {}

    /** Base type of our rows, so we can find and replace them. */
    public abstract static class Row extends ServerSelectionList.Entry {
        @Override
        public Component getNarration() {
            return Component.translatable("chainlink.mp.header");
        }
    }

    /** From the client tick. Keeps the section current while the multiplayer screen is open. Never throws. */
    public static void tick(Screen screen) {
        if (!(screen instanceof JoinMultiplayerScreen)) return;
        try {
            ServerSelectionList list = find(screen);
            if (list == null) return;
            List<Row> wanted = build();
            List<ServerSelectionList.Entry> entries = list.children();
            if (same(entries, wanted)) return;
            ServerSelectionList.Entry selected = list.getSelected();
            entries.removeIf(e -> e instanceof Row);
            for (int i = 0; i < wanted.size(); i++) entries.add(i, wanted.get(i));
            if (selected instanceof Row) list.setSelected(null);
        } catch (Throwable t) {
            LOG.debug("Could not update the Friends' worlds section (ignored)", t);
        }
    }

    public static ServerSelectionList find(Screen screen) {
        for (GuiEventListener c : screen.children()) {
            if (c instanceof ServerSelectionList l) return l;
        }
        return null;
    }

    private static boolean same(List<ServerSelectionList.Entry> entries, List<Row> wanted) {
        if (entries.size() < wanted.size()) return false;
        int ours = 0;
        for (ServerSelectionList.Entry e : entries) if (e instanceof Row) ours++;
        if (ours != wanted.size()) return false;
        for (int i = 0; i < wanted.size(); i++) {
            if (!(entries.get(i) instanceof Row r) || !r.toString().equals(wanted.get(i).toString())) return false;
        }
        return true;
    }

    private static List<Row> build() {
        List<Row> rows = new ArrayList<>();
        List<Social.OpenWorld> worlds = Social.get().openWorlds();
        rows.add(new Header(worlds.size()));
        if (worlds.isEmpty()) {
            boolean signedIn = DiscordSession.get().phase() == DiscordSession.Phase.READY;
            rows.add(new Note(Component.translatable(signedIn ? "chainlink.mp.empty" : "chainlink.mp.signed_out")));
        }
        for (Social.OpenWorld w : worlds) rows.add(new World(w));
        return rows;
    }

    // ---- rows ----

    static final class Header extends Row {
        private final int count;

        Header(int count) {
            this.count = count;
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int width, int height, int mouseX, int mouseY,
                           boolean hovering, float partialTick) {
            Font font = Minecraft.getInstance().font;
            int y = top + height / 2 - 4;
            Ore.chainIcon(g, left + 2, y - 5);
            Component title = Component.translatable("chainlink.mp.header").withStyle(s -> s.withUnderlined(true));
            g.drawString(font, title, left + 24, y, Ore.WHITE, false);
            if (count > 0) {
                String n = Component.translatable("chainlink.mp.count", count).getString();
                g.drawString(font, n, left + 24 + font.width(title) + 6, y, Ore.MUTED, false);
            }
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            return false;
        }

        @Override
        public String toString() {
            return "header:" + count;
        }
    }

    static final class Note extends Row {
        private final Component text;

        Note(Component text) {
            this.text = text;
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int width, int height, int mouseX, int mouseY,
                           boolean hovering, float partialTick) {
            Font font = Minecraft.getInstance().font;
            List<net.minecraft.util.FormattedCharSequence> lines = font.split(text, width - 8);
            int y = top + (height - lines.size() * 10) / 2;
            for (int i = 0; i < Math.min(3, lines.size()); i++, y += 10) {
                g.drawString(font, lines.get(i), left + 4, y, Ore.MUTED, false);
            }
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            return false;
        }

        @Override
        public String toString() {
            return "note:" + text.getString();
        }
    }

    static final class World extends Row {
        private final Social.OpenWorld world;
        private int left, top, width, height;
        private long lastClick;

        World(Social.OpenWorld world) {
            this.world = world;
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int width, int height, int mouseX, int mouseY,
                           boolean hovering, float partialTick) {
            this.left = left;
            this.top = top;
            this.width = width;
            this.height = height;
            Font font = Minecraft.getInstance().font;
            Ore.box(g, left, top, width, height, hovering ? Ore.PICK : Ore.PANEL);
            Ore.avatar(g, font, left + 4, top + 4, height - 8, world.hostName(),
                    Social.get().minecraftName(world.hostId()), false);
            int textX = left + height + 2;
            int bx = left + width - 52;
            int textW = bx - textX - 4;
            String title = Component.translatable("chainlink.mp.world", world.hostName()).getString();
            g.drawString(font, Ore.fit(font, title, textW), textX, top + 5, Ore.WHITE, false);
            String sub = world.players() > 0
                    ? Component.translatable("chainlink.mp.sub_players", world.hostName(), world.players()).getString()
                    : Component.translatable("chainlink.mp.sub", world.hostName()).getString();
            g.drawString(font, Ore.fit(font, sub, textW), textX, top + 16, Ore.MUTED, false);
            boolean over = Ore.inside(mouseX, mouseY, bx, top + (height - 20) / 2, 48, 20);
            Ore.button(g, font, bx, top + (height - 20) / 2, 48, 20, Component.translatable("chainlink.friends.join"),
                    Ore.Style.GREEN, over, true);
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            if (button != 0) return false;
            boolean onButton = Ore.inside(mx, my, left + width - 52, top + (height - 20) / 2, 48, 20);
            long now = Util.getMillis();
            boolean doubleClick = now - lastClick < 250;
            lastClick = now;
            if (onButton || doubleClick) join();
            return true; // selects the row, so "Join Server" works too
        }

        void join() {
            Social.get().join(world.hostId());
        }

        @Override
        public Component getNarration() {
            return Component.translatable("chainlink.mp.world", world.hostName());
        }

        @Override
        public String toString() {
            return "world:" + world.hostId() + ":" + world.hostName() + ":" + world.players();
        }
    }

    /** From the multiplayer screen's "Join Server" button. Returns true when the selected row was ours. */
    public static boolean joinSelected(Screen screen) {
        ServerSelectionList list = find(screen);
        if (list == null || !(list.getSelected() instanceof Row row)) return false;
        if (row instanceof World w) w.join();
        return true;
    }
}
