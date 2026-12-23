package dev.chainlink.ui;

import dev.chainlink.core.drive.DriveClient.DriveFile;
import dev.chainlink.core.drive.SyncRecord.Elsewhere;
import dev.chainlink.core.drive.SyncRecord.Step;
import dev.chainlink.sync.GoogleAccount;
import dev.chainlink.sync.WorldSync;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Between pressing Play on a synced world and opening it: gets the newest version from Google Drive, and asks when
 * something isn't right. The player can always play what's on this computer.
 */
public final class SyncGateScreen extends Screen {
    private static boolean passing;

    private record Choice(Component label, Runnable action) {}

    private final Path world;
    private final Runnable cancel, play;
    private Component text = Component.empty();
    private List<Choice> choices = List.of();
    private WorldSync.Job job;
    private Runnable afterJob;
    private boolean closed, dots;

    private SyncGateScreen(Path world, Runnable cancel, Runnable play) {
        super(Component.translatable("chainlink.sync.title"));
        this.world = world;
        this.cancel = cancel;
        this.play = play;
    }

    /** True when this screen takes over, for a world that is synced. */
    public static boolean stop(String folder, Runnable cancel, Runnable play) {
        if (passing || !GoogleAccount.available()) return false;
        Minecraft mc = Minecraft.getInstance();
        Path world = mc.getLevelSource().getBaseDir().resolve(folder);
        if (WorldSync.record(world).isEmpty()) return false;
        SyncGateScreen screen = new SyncGateScreen(world, cancel, play);
        mc.setScreen(screen);
        screen.start();
        return true;
    }

    private void start() {
        WorldSync.Job running = WorldSync.job(world);
        if (running != null && running.upload) {
            show("chainlink.sync.gate.uploading", new Choice(label("play"), () -> {
                running.cancel();
                open();
            }));
            follow(running, this::check);
        } else {
            check();
        }
    }

    private void check() {
        show("chainlink.sync.gate.checking", new Choice(label("play"), this::open));
        WorldSync.check(world, (found, problem) -> {
            if (closed) return;
            if (problem == WorldSync.Problem.SIGNED_OUT) signInFirst();
            else if (problem != null) ask(problem.text(), new Choice(label("again"), this::check), new Choice(label("play"), this::open));
            else if (found.plan().elsewhere() != Elsewhere.NO) {
                ask(Component.translatable("chainlink.sync.gate." + (found.plan().elsewhere() == Elsewhere.OPEN ? "open" : "unfinished"),
                                found.plan().computer()),
                        new Choice(label("again"), this::check), new Choice(label("play"), () -> newest(found)));
            } else newest(found);
        });
    }

    private void signInFirst() {
        ask(Component.translatable("chainlink.sync.gate.sign_in"),
                new Choice(Component.translatable("chainlink.sync.sign_in"), () -> {
                    show("chainlink.sync.waiting");
                    GoogleAccount.signIn(() -> {
                        if (!closed) check();
                    });
                }), new Choice(label("play"), this::open));
    }

    private void newest(WorldSync.Check found) {
        DriveFile file = found.file();
        if (found.plan().step() == Step.PLAY) mods();
        else if (found.plan().step() == Step.DOWNLOAD) fetch(WorldSync.download(world, file));
        else ask(Component.translatable("chainlink.sync.gate.choose"),
                    new Choice(Component.translatable("chainlink.sync.gate.theirs"), () -> fetch(WorldSync.download(world, file))),
                    new Choice(Component.translatable("chainlink.sync.gate.mine"), () -> fetch(WorldSync.keepMine(world, file))));
    }

    private void fetch(WorldSync.Job download) {
        show("chainlink.sync.gate.downloading");
        follow(download, () -> {
            if (download.problem() == null) mods();
            else ask(download.problem().text(), new Choice(label("again"), this::check), new Choice(label("play"), this::open));
        });
    }

    private void mods() {
        List<String> missing = WorldSync.missingMods(world);
        if (missing.isEmpty()) open();
        else ask(Component.translatable("chainlink.sync.gate.mods", String.join(", ", missing.subList(0, Math.min(8, missing.size())))
                + (missing.size() > 8 ? "…" : "")), new Choice(label("play"), this::open));
    }

    private void open() {
        closed = true;
        passing = true;
        try {
            play.run();
        } finally {
            passing = false;
        }
    }

    // ---- showing ----

    private static Component label(String key) {
        return Component.translatable("chainlink.sync." + key);
    }

    /** Something is going on. */
    private void show(String key, Choice... choices) {
        ask(Component.translatable(key), choices);
        dots = true;
    }

    private void ask(Component text, Choice... choices) {
        this.text = text;
        this.choices = List.of(choices);
        job = null;
        dots = false;
        rebuildWidgets();
    }

    private void follow(WorldSync.Job job, Runnable then) {
        this.job = job;
        afterJob = then;
    }

    @Override
    protected void init() {
        List<Choice> all = new ArrayList<>(choices);
        all.add(new Choice(Component.translatable("gui.cancel"), this::onClose));
        int w = Math.min(150, (width - 20) / all.size() - 4), x = (width - all.size() * (w + 4) + 4) / 2;
        for (Choice c : all) {
            addRenderableWidget(Button.builder(c.label(), b -> c.action().run()).bounds(x, height / 2 + 40, w, 20).build());
            x += w + 4;
        }
    }

    @Override
    public void tick() {
        if (job == null || !job.finished()) return;
        job = null;
        afterJob.run();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        super.render(g, mx, my, partialTick);
        int w = Math.min(340, width - 20), x = (width - w) / 2, y = height / 2 - 60;
        g.drawCenteredString(font, title.copy().withStyle(ChatFormatting.BOLD), width / 2, y, Ore.WHITE);
        y += 18;
        for (var line : font.split(text, w)) {
            g.drawString(font, line, x, y, Ore.WHITE, false);
            y += 10;
        }
        if (job != null) SyncUploadScreen.bar(g, x, y + 8, w, job.percent());
        else if (dots) SyncUploadScreen.bar(g, x, y + 8, w, (int) (System.currentTimeMillis() / 30 % 100));
    }

    @Override
    public void onClose() {
        closed = true;
        GoogleAccount.cancelSignIn();
        if (job != null && !job.upload) job.cancel();
        cancel.run();
    }
}
