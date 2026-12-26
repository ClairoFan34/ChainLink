package dev.chainlink.ui;

import dev.chainlink.discord.Social;
import dev.chainlink.settings.ChainLinkSettings;
import dev.chainlink.shared.HostSwitch;
import dev.chainlink.shared.HostedWorlds;
import dev.chainlink.shared.HostedWorlds.Check;
import dev.chainlink.shared.HostedWorlds.Step;
import dev.chainlink.shared.LastPlayed;
import dev.chainlink.shared.NewerWorld;
import dev.chainlink.sync.GoogleAccount;
import dev.chainlink.sync.SharedCloud;
import dev.chainlink.sync.WorldSync;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Before a shared world opens on this computer: puts the newest copy in place, and asks when a friend is hosting it
 * already or it was played separately. Mods that are missing stop it, because opening the world would remove their things.
 */
public final class SharedGateScreen extends AskScreen {
    private static final int MODS_SHOWN = 8;
    private static boolean passing;

    private final UUID world;
    /** The world in Singleplayer, or null to look for it. */
    private final Path folder;
    private final Runnable cancel;
    /** Opens {@link #folder}, or null to open whatever folder the world ends up in. */
    private final Runnable play;
    /** Opens to friends by itself, so that everyone can move here. */
    private final boolean toFriends;
    private boolean closed;
    /** Google Drive has been asked, or the player goes on without it. */
    private boolean driveDone;
    private WorldSync.Job job;
    private Runnable afterJob;

    private SharedGateScreen(UUID world, Path folder, boolean toFriends, Runnable cancel, Runnable play) {
        super(Component.translatable("chainlink.shared.title"));
        this.world = world;
        this.folder = folder;
        this.toFriends = toFriends;
        this.cancel = cancel;
        this.play = play;
    }

    public static boolean passing() {
        return passing;
    }

    /** True when this screen takes over, for a world in Singleplayer that is shared. */
    public static boolean stop(String name, Runnable cancel, Runnable play) {
        Path folder = Minecraft.getInstance().getLevelSource().getBaseDir().resolve(name);
        Optional<UUID> world = HostedWorlds.worldIn(folder);
        if (world.isEmpty()) return false;
        start(new SharedGateScreen(world.get(), folder, false, cancel, play), true);
        return true;
    }

    /** Opens a friend's shared world from the copy on this computer. */
    public static void open(UUID world, Screen parent) {
        start(new SharedGateScreen(world, null, false, () -> Minecraft.getInstance().setScreen(parent), null), true);
    }

    /** Hosts the world from here on: opens it, and lets everyone who could join join again. */
    public static void takeOver(UUID world, Screen parent) {
        start(new SharedGateScreen(world, null, true, () -> Minecraft.getInstance().setScreen(parent), null), false);
    }

    private static void start(SharedGateScreen screen, boolean lookForHost) {
        Minecraft.getInstance().setScreen(screen);
        Optional<Long> host = lookForHost ? Social.get().hostOf(screen.world, Set.of()) : Optional.empty();
        if (host.isEmpty()) {
            screen.check();
            return;
        }
        String name = Social.get().displayName(host.get()).orElse("?");
        screen.ask(Component.translatable("chainlink.gate.hosting", name),
                new Choice(Component.translatable("chainlink.gate.join", name), () -> {
                    screen.onClose();
                    Social.get().join(host.get());
                }), new Choice(Component.translatable("chainlink.gate.anyway"), screen::check));
    }

    private void check() {
        show(Component.translatable("chainlink.gate.checking"));
        then(HostedWorlds.check(world, folder), this::checked);
    }

    /** Gets a newer version from Google Drive first, if the world is there. */
    private void askDrive(Check c) {
        WorldSync.Job running = SharedCloud.job(world);
        if (running != null && running.upload) {
            show(Component.translatable("chainlink.sync.gate.uploading"), withoutDrive(c));
            follow(running, () -> askDrive(c));
            return;
        }
        show(Component.translatable("chainlink.sync.gate.checking"), withoutDrive(c));
        SharedCloud.newer(world, c.versions(), (found, problem) -> {
            if (closed || driveDone) return;
            if (problem != null) driveProblem(c, problem);
            else if (found.isEmpty()) {
                driveDone = true;
                checked(c);
            } else {
                WorldSync.Job download = SharedCloud.download(world, found.get());
                show(Component.translatable("chainlink.sync.gate.downloading"));
                follow(download, () -> {
                    if (download.problem() != null) {
                        driveProblem(c, download.problem());
                        return;
                    }
                    driveDone = true;
                    check(); // it's a copy on this computer now
                });
            }
        });
    }

    private void driveProblem(Check c, WorldSync.Problem problem) {
        if (problem == WorldSync.Problem.SIGNED_OUT) {
            ask(Component.translatable("chainlink.sync.gate.sign_in"), new Choice(Component.translatable("chainlink.sync.sign_in"), () -> {
                show(Component.translatable("chainlink.sync.waiting"));
                GoogleAccount.signIn(() -> {
                    if (!closed) askDrive(c);
                });
            }), withoutDrive(c));
        } else if (problem == WorldSync.Problem.MISSING) {
            ask(Component.translatable("chainlink.cloud.missing"), again(), new Choice(Component.translatable("chainlink.cloud.forget"), () -> {
                SharedCloud.forget(world);
                driveDone = true;
                checked(c);
            }), withoutDrive(c));
        } else ask(Component.translatable("chainlink.cloud.unchecked", problem.text()), again(), withoutDrive(c));
    }

    private Choice withoutDrive(Check c) {
        return new Choice(Component.translatable("chainlink.sync.play"), () -> {
            job = null;
            driveDone = true;
            checked(c);
        });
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

    private void checked(Check c) {
        if (!toFriends && !driveDone && SharedCloud.link(world).isPresent()) {
            askDrive(c);
            return;
        }
        Optional<Social.Elsewhere> newer = toFriends || c.step() == Step.NOTHING ? Optional.empty()
                : Social.get().versionElsewhere(world, c.versions());
        if (newer.isPresent()) warn(c, newer.get());
        else proceed(c);
    }

    /** A friend who's online has a version that isn't on this computer. */
    private void warn(Check c, Social.Elsewhere friend) {
        Optional<LastPlayed.World> ours = LastPlayed.of(world);
        boolean older = ours.isPresent() && friend.at().isBefore(ours.get().at().truncatedTo(ChronoUnit.MINUTES));
        var text = Component.translatable(older ? "chainlink.newer.other" : "chainlink.newer.about", friend.name(),
                LastPlayedText.when(friend.at()));
        ours.ifPresent(w -> text.append("\n\n").append(Component.translatable("chainlink.newer.ours", LastPlayedText.of(w))));
        Choice anyway = new Choice(Component.translatable("chainlink.newer.anyway"), () -> proceed(c));
        if (!ChainLinkSettings.discordStatus()) { // asking goes through our own status
            ask(text, anyway);
            return;
        }
        ask(text, new Choice(Component.translatable("chainlink.newer.ask", friend.name()), () -> minecraft.setScreen(
                WaitingForHostScreen.asking(world, friend, () -> {
                    minecraft.setScreen(this);
                    proceed(c);
                }, this::onClose))), anyway);
    }

    private void proceed(Check c) {
        switch (c.step()) {
            case NOTHING -> ask(Component.translatable("chainlink.gate.nothing"));
            case PLAY -> open(c.folder());
            case UPDATE -> mods(c);
            case CHOOSE -> ask(Component.translatable("chainlink.gate.choose", c.lastHost(), CopiesScreen.when(c.copyMadeAt())),
                    new Choice(Component.translatable("chainlink.gate.theirs", c.lastHost()), () -> mods(c)),
                    new Choice(Component.translatable("chainlink.gate.mine"), () -> prepare(HostedWorlds.keepMine(c))));
        }
    }

    private void mods(Check c) {
        if (!c.missing().isEmpty()) {
            ask(Component.translatable("chainlink.gate.missing", list(c.missing())), again());
        } else if (!c.different().isEmpty()) {
            ask(Component.translatable("chainlink.gate.different", list(c.different())),
                    new Choice(Component.translatable("chainlink.gate.anyway"), () -> prepare(HostedWorlds.useCopy(c))));
        } else prepare(HostedWorlds.useCopy(c));
    }

    private static String list(List<String> mods) {
        return String.join(", ", mods.subList(0, Math.min(MODS_SHOWN, mods.size()))) + (mods.size() > MODS_SHOWN ? "…" : "");
    }

    private void prepare(CompletableFuture<Path> ready) {
        show(Component.translatable("chainlink.gate.preparing"));
        then(ready, this::open);
    }

    private <T> void then(CompletableFuture<T> work, java.util.function.Consumer<T> next) {
        work.whenComplete((result, problem) -> {
            if (closed) return;
            if (problem != null) ask(NewerWorld.whyNotOpened(problem), again());
            else next.accept(result);
        });
    }

    private Choice again() {
        return new Choice(Component.translatable("chainlink.sync.again"), this::check);
    }

    private void open(Path ready) {
        closed = true;
        if (toFriends) HostSwitch.openWhenLoaded(world);
        else HostSwitch.dontOpen();
        passing = true;
        try {
            if (play != null) play.run();
            else {
                minecraft.createWorldOpenFlows().openWorld(ready.getFileName().toString(), () -> {
                    HostSwitch.dontOpen();
                    cancel.run();
                });
            }
        } finally {
            passing = false;
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false; // a stray Esc shouldn't stop everyone from moving here
    }

    @Override
    public void onClose() {
        closed = true;
        GoogleAccount.cancelSignIn();
        if (job != null && !job.upload) job.cancel();
        cancel.run();
    }
}
