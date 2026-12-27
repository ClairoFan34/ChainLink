package dev.chainlink.ui;

import dev.chainlink.shared.DriveInvite;
import dev.chainlink.sync.GoogleAccount;
import dev.chainlink.sync.SharedCloud;
import dev.chainlink.sync.WorldSync;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.UUID;

/**
 * Starts using a shared world from a friend's Google Drive: signs in, asks the host to share the file with that
 * account, and lets the player pick it in their browser, which Google wants before an app may use someone else's file.
 */
public final class JoinDriveScreen extends AskScreen {
    private static final long ANSWER_MS = 30_000;

    private final UUID world;
    private final String file, keeper;
    /** When the host was asked, or 0. */
    private long askedAt;
    private boolean closed, done;

    public JoinDriveScreen(UUID world, String file, String keeper) {
        super(Component.translatable("chainlink.cloud.title"));
        this.world = world;
        this.file = file;
        this.keeper = keeper;
        ask(Component.translatable("chainlink.cloud.join.about", keeper), new Choice(Component.translatable("chainlink.cloud.join.go"), this::signIn));
    }

    private void signIn() {
        if (GoogleAccount.signedIn()) {
            address();
            return;
        }
        show(Component.translatable("chainlink.sync.waiting"));
        GoogleAccount.signIn(() -> {
            if (closed) return;
            if (GoogleAccount.signedIn()) address();
            else failed(GoogleAccount.problem() == null ? Component.translatable("chainlink.sync.gate.sign_in")
                    : WorldSync.Problem.of(GoogleAccount.problem()).text());
        });
    }

    private void address() {
        show(Component.translatable("chainlink.cloud.join.asking"));
        SharedCloud.address((address, problem) -> {
            if (closed) return;
            if (problem != null) {
                failed(problem.text());
                return;
            }
            askedAt = System.currentTimeMillis();
            DriveInvite.ask(world, address, shared -> {
                if (closed || askedAt == 0) return;
                askedAt = 0;
                if (shared) use(true);
                else failed(Component.translatable("chainlink.cloud.join.refused"));
            });
        });
    }

    /** @param pick let the player pick the file if Chain Link can't see it yet */
    private void use(boolean pick) {
        show(Component.translatable("chainlink.cloud.join.asking"));
        SharedCloud.use(world, file, keeper, (ok, problem) -> {
            if (closed) return;
            if (problem == null) {
                done = true;
                ask(Component.translatable("chainlink.cloud.join.done"));
            } else if (problem == WorldSync.Problem.MISSING && pick) {
                ask(Component.translatable("chainlink.cloud.join.pick", GoogleAccount.address()),
                        new Choice(Component.translatable("chainlink.cloud.join.open"), this::pick));
            } else if (problem == WorldSync.Problem.MISSING) {
                ask(Component.translatable("chainlink.cloud.join.not_picked", GoogleAccount.address()),
                        new Choice(Component.translatable("chainlink.sync.again"), this::pick));
            } else failed(problem.text());
        });
    }

    private void pick() {
        show(Component.translatable("chainlink.cloud.join.picking"));
        SharedCloud.pick(file, () -> {
            if (!closed) use(false);
        });
    }

    private void failed(Component why) {
        ask(why, new Choice(Component.translatable("chainlink.sync.again"), this::signIn));
    }

    @Override
    public void tick() {
        if (askedAt == 0 || System.currentTimeMillis() - askedAt < ANSWER_MS) return;
        askedAt = 0;
        failed(Component.translatable("chainlink.cloud.join.no_answer"));
    }

    @Override
    protected Component closeLabel() {
        return Component.translatable(done ? "gui.done" : "gui.cancel");
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Ore.background(g, width, height);
    }

    @Override
    public void onClose() {
        closed = true;
        GoogleAccount.cancelSignIn();
        super.onClose();
    }
}
