package dev.chainlink.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.HttpUtil;
import net.minecraft.world.level.GameType;

/**
 * The settings vanilla's Open to LAN screen offers (game mode, allow commands, port), for Open to friends, which
 * took that button's place. Uses vanilla's own wording. Changes are kept only when Done is pressed.
 */
public final class OpenSettingsScreen extends Screen {
    private static final int MIN_PORT = 1024, MAX_PORT = 65535;

    /** What the world is opened with. {@code port == null} means pick a free port. */
    public static final class Settings {
        public GameType gameMode;
        public boolean allowCommands;
        public Integer port;

        public Settings(GameType gameMode) {
            this.gameMode = gameMode;
        }
    }

    private final Screen parent;
    private final Settings settings;
    private GameType gameMode;
    private boolean allowCommands;
    private EditBox portBox;
    private Button done;
    private Component portError = Component.empty();

    public OpenSettingsScreen(Screen parent, Settings settings) {
        super(Component.translatable("lanServer.title"));
        this.parent = parent;
        this.settings = settings;
        this.gameMode = settings.gameMode;
        this.allowCommands = settings.allowCommands;
    }

    @Override
    protected void init() {
        int cx = width / 2;
        int y = height / 2 - 50;
        addRenderableWidget(CycleButton.builder(GameType::getShortDisplayName)
                .withValues(GameType.SURVIVAL, GameType.SPECTATOR, GameType.CREATIVE, GameType.ADVENTURE)
                .withInitialValue(gameMode)
                .create(cx - 155, y, 150, 20, Component.translatable("selectWorld.gameMode"), (b, v) -> gameMode = v));
        addRenderableWidget(CycleButton.onOffBuilder(allowCommands)
                .create(cx + 5, y, 150, 20, Component.translatable("selectWorld.allowCommands"), (b, v) -> allowCommands = v));
        String typed = portBox == null ? (settings.port == null ? "" : settings.port.toString()) : portBox.getValue();
        portBox = new EditBox(font, cx - 75, y + 46, 150, 20, Component.translatable("lanServer.port"));
        portBox.setMaxLength(5);
        portBox.setHint(Component.translatable("chainlink.lan.port_hint"));
        portBox.setValue(typed);
        portBox.setResponder(s -> checkPort());
        addRenderableWidget(portBox);
        done = addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> save())
                .bounds(cx - 155, y + 96, 150, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(cx + 5, y + 96, 150, 20).build());
        checkPort();
    }

    /** Empty means "pick a free port", like vanilla. Otherwise vanilla's own range and availability check. */
    private Integer checkPort() {
        String raw = portBox.getValue().trim();
        portError = Component.empty();
        Integer port = null;
        if (!raw.isEmpty()) {
            try {
                port = Integer.parseInt(raw);
                if (port < MIN_PORT || port > MAX_PORT) {
                    portError = Component.translatable("chainlink.lan.port_invalid", MIN_PORT, MAX_PORT);
                } else if (!port.equals(settings.port) && !HttpUtil.isPortAvailable(port)) {
                    portError = Component.translatable("chainlink.lan.port_unavailable");
                }
            } catch (NumberFormatException e) {
                portError = Component.translatable("chainlink.lan.port_invalid", MIN_PORT, MAX_PORT);
            }
        }
        boolean ok = portError.getString().isEmpty();
        portBox.setTextColor(ok ? 0xE0E0E0 : 0xFF5555);
        if (done != null) done.active = ok;
        return ok ? port : null;
    }

    private void save() {
        Integer port = checkPort();
        if (!portError.getString().isEmpty()) return;
        settings.gameMode = gameMode;
        settings.allowCommands = allowCommands;
        settings.port = port;
        onClose();
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Ore.background(g, width, height);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        int y = height / 2 - 50;
        g.drawCenteredString(font, title, width / 2, y - 40, 0xFFFFFF);
        g.drawCenteredString(font, Component.translatable("lanServer.otherPlayers"), width / 2, y - 16, 0xFFFFFF);
        g.drawCenteredString(font, Component.translatable("lanServer.port"), width / 2, y + 32, 0xFFFFFF);
        if (allowCommands) {
            g.drawCenteredString(font, Component.translatable("chainlink.lan.commands_warning"), width / 2, y + 72, Ore.AMBER);
        } else if (!portError.getString().isEmpty()) {
            g.drawCenteredString(font, portError, width / 2, y + 72, 0xFF5555);
        }
        if (allowCommands && !portError.getString().isEmpty()) {
            g.drawCenteredString(font, portError, width / 2, y + 122, 0xFF5555);
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
