package dev.chainlink.ui;

import dev.chainlink.shared.SharedWorld;
import dev.chainlink.sync.GoogleAccount;
import dev.chainlink.sync.SharedCloud;
import dev.chainlink.sync.WorldSync;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Optional;
import java.util.UUID;

/** For the host: keep this shared world in their Google Drive too, or stop. */
final class SharedDriveScreen extends AskScreen {
    private final Screen parent;
    private final UUID world;
    private boolean closed;

    SharedDriveScreen(Screen parent, UUID world) {
        super(Component.translatable("chainlink.cloud.title"));
        this.parent = parent;
        this.world = world;
        now();
    }

    private void now() {
        Optional<SharedCloud.Link> link = SharedCloud.link(world);
        if (link.isEmpty()) {
            ask(Component.translatable("chainlink.cloud.about"), new Choice(Component.translatable("chainlink.cloud.turn_on"), this::turnOn));
        } else if (link.get().mine()) {
            ask(Component.translatable("chainlink.cloud.on.mine"), new Choice(Component.translatable("chainlink.cloud.turn_off"), this::confirmOff));
        } else {
            ask(Component.translatable("chainlink.cloud.on.friend", link.get().keeper()),
                    new Choice(Component.translatable("chainlink.cloud.turn_off"), () -> {
                        SharedCloud.forget(world);
                        onClose();
                    }));
        }
    }

    private void turnOn() {
        if (!GoogleAccount.signedIn()) {
            show(Component.translatable("chainlink.sync.waiting"));
            GoogleAccount.signIn(() -> {
                if (closed) return;
                if (GoogleAccount.signedIn()) turnOn();
                else if (GoogleAccount.problem() != null) failed(WorldSync.Problem.of(GoogleAccount.problem()), this::turnOn);
                else now();
            });
            return;
        }
        var server = minecraft.getSingleplayerServer();
        if (server == null) return;
        show(Component.translatable("chainlink.cloud.turning_on"));
        SharedCloud.turnOn(world, server.getWorldData().getLevelName(), (link, problem) -> {
            if (problem == null) SharedWorld.nowInDrive();
            if (closed) return;
            if (problem == null) now();
            else failed(problem, this::turnOn);
        });
    }

    private void confirmOff() {
        ask(Component.translatable("chainlink.cloud.off.confirm"), new Choice(Component.translatable("chainlink.cloud.turn_off"), this::turnOff));
    }

    private void turnOff() {
        show(Component.translatable("chainlink.cloud.turning_off"));
        SharedCloud.turnOff(world, (ok, problem) -> {
            if (closed) return;
            if (problem == null) onClose();
            else failed(problem, this::turnOff);
        });
    }

    private void failed(WorldSync.Problem problem, Runnable again) {
        ask(problem.text(), new Choice(Component.translatable("chainlink.sync.again"), again));
    }

    @Override
    protected Component closeLabel() {
        return Component.translatable("gui.back");
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Ore.background(g, width, height);
    }

    @Override
    public void onClose() {
        closed = true;
        GoogleAccount.cancelSignIn();
        minecraft.setScreen(parent);
    }
}
