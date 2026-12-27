package dev.chainlink.ui;

import dev.chainlink.shared.HostedWorlds;
import dev.chainlink.shared.HostedWorlds.Offered;
import dev.chainlink.shared.LastPlayed;
import dev.chainlink.shared.WorldCopies;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.navigation.CommonInputs;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;

/**
 * Friends' shared worlds at the top of the Singleplayer list, for members who have a copy and never hosted. Once they
 * have, the world is in the list like any other. Works like {@link FriendWorldEntries}.
 */
public final class SharedWorldEntries {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/ui");

    /** The screen {@link #offered} was read for. */
    private static Screen readFor;
    private static List<Offered> offered = List.of();

    private SharedWorldEntries() {}

    /** From the client tick. Never throws. */
    public static void tick(Screen screen) {
        if (!(screen instanceof SelectWorldScreen)) {
            readFor = null;
            return;
        }
        try {
            if (readFor != screen) {
                readFor = screen;
                offered = List.of();
                LastPlayed.refresh();
                HostedWorlds.offered().thenAccept(found -> offered = found);
            }
            WorldSelectionList list = null;
            String filter = "";
            for (GuiEventListener c : screen.children()) {
                if (c instanceof WorldSelectionList l) list = l;
                if (c instanceof EditBox search) filter = search.getValue().toLowerCase(Locale.ROOT);
            }
            if (list != null) update(screen, list, filter);
        } catch (Throwable t) {
            LOG.debug("Could not list friends' shared worlds (ignored)", t);
        }
    }

    /** The player has no worlds. Creates one, unless there's a friend's to show. */
    public static void withoutWorlds(Runnable create) {
        if (!WorldCopies.any()) {
            create.run();
            return;
        }
        HostedWorlds.offered().whenComplete((found, failed) -> {
            boolean none = failed != null || found.isEmpty();
            if (none && Minecraft.getInstance().screen instanceof SelectWorldScreen) create.run();
        });
    }

    private static void update(Screen screen, WorldSelectionList list, String filter) {
        List<WorldSelectionList.Entry> entries = list.children();
        if (entries.stream().anyMatch(e -> e instanceof WorldSelectionList.LoadingHeader)) return;
        List<Offered> wanted = offered.stream().filter(o -> o.name().toLowerCase(Locale.ROOT).contains(filter)).toList();
        List<Offered> shown = entries.stream().filter(e -> e instanceof Row).map(e -> ((Row) e).world).toList();
        if (shown.equals(wanted)) return;
        if (list.getSelected() instanceof Row) list.setSelected(null);
        entries.removeIf(e -> e instanceof Row);
        for (int i = 0; i < wanted.size(); i++) entries.add(i, new Row(screen, wanted.get(i)));
    }

    private static final class Row extends WorldSelectionList.Entry {
        private static final int BUTTON = 52;
        private final Screen screen;
        private final Offered world;
        private int left, top, width, height;
        private long lastClick;

        Row(Screen screen, Offered world) {
            this.screen = screen;
            this.world = world;
        }

        private Component about() {
            return Component.translatable("chainlink.offered.about", world.lastHost(),
                    LastPlayed.of(world.world()).map(w -> LastPlayedText.when(w.at())).orElseGet(() -> LastPlayedText.when(world.at())));
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int width, int height, int mouseX, int mouseY,
                           boolean hovering, float partialTick) {
            this.left = left;
            this.top = top;
            this.width = width;
            this.height = height;
            Font font = Minecraft.getInstance().font;
            int bx = left + width - BUTTON - 6, textX = left + 35, textW = bx - textX - 4;
            Ore.box(g, left, top, 32, 32, Ore.PANEL);
            Ore.chainIcon(g, left + 6, top + 7);
            g.drawString(font, Ore.fit(font, world.name(), textW), textX, top + 1, Ore.WHITE, false);
            var lines = font.split(about(), textW);
            for (int i = 0; i < Math.min(2, lines.size()); i++) {
                g.drawString(font, lines.get(i), textX, top + 12 + i * 9, 0xFF808080, false);
            }
            Ore.button(g, font, bx, top + 7, BUTTON, 18, Component.translatable("chainlink.offered.host"), Ore.Style.GREEN,
                    onButton(mouseX, mouseY), true);
        }

        private boolean onButton(double mx, double my) {
            return Ore.inside(mx, my, left + width - BUTTON - 6, top + 7, BUTTON, 18);
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            boolean twice = Util.getMillis() - lastClick < 250;
            lastClick = Util.getMillis();
            if (twice || onButton(mx, my)) open();
            return true;
        }

        @Override
        public boolean keyPressed(int key, int scan, int modifiers) {
            if (!CommonInputs.selected(key)) return false;
            open();
            return true;
        }

        private void open() {
            SharedGateScreen.open(world.world(), screen);
        }

        @Override
        public Component getNarration() {
            return Component.translatable("narrator.select", Component.literal(world.name()).append(". ").append(about()));
        }
    }
}
