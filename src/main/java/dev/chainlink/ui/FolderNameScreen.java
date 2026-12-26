package dev.chainlink.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;

/** Asks for a folder in Google Drive: a new name, or when moving a world, one that's already there. */
final class FolderNameScreen extends Screen {
    private final Screen parent;
    private final String initial;
    private final List<String> others;
    private final Consumer<String> done;
    /** Whether the other folders can be picked. When renaming they are names that are taken. */
    private final boolean pick;
    private EditBox box;
    private Button save;

    FolderNameScreen(Screen parent, Component title, String initial, List<String> folders, Consumer<String> done) {
        this(parent, title, initial, folders, done, true);
    }

    FolderNameScreen(Screen parent, Component title, String initial, List<String> others, Consumer<String> done, boolean pick) {
        super(title);
        this.parent = parent;
        this.initial = initial;
        this.others = others;
        this.done = done;
        this.pick = pick;
    }

    @Override
    protected void init() {
        int cx = width / 2, y = 40;
        String typed = box == null ? initial : box.getValue();
        box = new EditBox(font, cx - 100, y, 200, 20, Component.translatable("chainlink.sync.folder_name"));
        box.setMaxLength(80);
        box.setHint(Component.translatable("chainlink.sync.folder_name"));
        box.setValue(typed);
        box.setResponder(text -> check());
        addRenderableWidget(box);
        save = addRenderableWidget(Button.builder(Component.translatable("chainlink.sync.save"), b -> choose(box.getValue().strip()))
                .bounds(cx - 100, y + 26, 98, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(cx + 2, y + 26, 98, 20).build());
        if (pick) {
            // As many as fit. Any other folder can be typed.
            int fy = y + 56;
            for (int i = 0; i < others.size() && fy + 20 <= height - 4; i++, fy += 22) {
                String name = others.get(i);
                addRenderableWidget(Button.builder(Component.literal(name), b -> choose(name)).bounds(cx - 100, fy, 200, 20).build());
            }
        }
        setInitialFocus(box);
        check();
    }

    private void check() {
        String name = box.getValue().strip();
        if (save != null) save.active = !name.isEmpty() && (pick || others.stream().noneMatch(name::equalsIgnoreCase));
    }

    private void choose(String name) {
        onClose();
        done.accept(name);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 20, Ore.WHITE);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Ore.background(g, width, height);
    }
}
