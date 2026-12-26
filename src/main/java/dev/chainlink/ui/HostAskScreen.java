package dev.chainlink.ui;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/** The host wants this player to host the shared world from now on. */
public final class HostAskScreen extends AskScreen {
    private final Screen parent;
    private final Consumer<Boolean> answer;
    private final Component text;
    private boolean answered;

    public HostAskScreen(Screen parent, String host, String world, Consumer<Boolean> answer) {
        super(Component.translatable("chainlink.host_ask.title", host));
        this.parent = parent;
        this.answer = answer;
        this.text = Component.translatable("chainlink.host_ask.about", world);
    }

    @Override
    public void added() {
        ask(text, new Choice(Component.translatable("chainlink.host_ask.yes"), () -> answer(true)));
    }

    @Override
    protected Component closeLabel() {
        return Component.translatable("chainlink.host_ask.no");
    }

    private void answer(boolean yes) {
        if (answered) return;
        answered = true;
        minecraft.setScreen(parent);
        answer.accept(yes);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        answer(false);
    }
}
