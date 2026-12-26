package dev.chainlink.ui;

import dev.chainlink.core.drive.DriveClient.DriveFile;
import dev.chainlink.core.drive.SyncRecord.Elsewhere;
import dev.chainlink.core.drive.SyncRecord.Step;
import dev.chainlink.sync.GoogleAccount;
import dev.chainlink.sync.WorldSync;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.List;

/**
 * Between pressing Play on a synced world and opening it: gets the newest version from Google Drive, and asks when
 * something isn't right. The player can always play what's on this computer.
 */
public final class SyncGateScreen extends AskScreen {
    private static boolean passing;

    private final Path world;
    private final Runnable cancel, play;
    private WorldSync.Job job;
    private Runnable afterJob;
    private boolean closed;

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

    private void show(String key, Choice... choices) {
        job = null;
        show(Component.translatable(key), choices);
    }

    private void follow(WorldSync.Job job, Runnable then) {
        this.job = job;
        afterJob = then;
    }

    @Override
    protected int percent() {
        return job == null ? -1 : job.percent();
    }

    @Override
    public void tick() {
        if (job == null || !job.finished()) return;
        job = null;
        afterJob.run();
    }

    @Override
    public void onClose() {
        closed = true;
        GoogleAccount.cancelSignIn();
        if (job != null && !job.upload) job.cancel();
        cancel.run();
    }
}
