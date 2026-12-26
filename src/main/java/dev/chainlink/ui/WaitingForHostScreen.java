package dev.chainlink.ui;

import dev.chainlink.discord.Social;
import dev.chainlink.shared.WorldCopies;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Between two hosts of a shared world: joins by itself as soon as a member opens the world. Friends find each other's
 * worlds through Discord, so without it the player has to ask for the new link. Someone with a copy can host instead.
 * Also while a friend is asked to open the world because they have a newer version of it.
 */
public final class WaitingForHostScreen extends AskScreen {
    /** After this long, the friend who was going to host may not manage it. */
    private static final int LONG_SECONDS = 45;
    private static final int RETRY_SECONDS = 10, MAX_TRIES = 4;
    private static final long CONNECTING_MS = 60_000;

    /** The screen whose Join is being carried out, to come back to if it fails. */
    private static WaitingForHostScreen joining;
    private static long joiningSince;

    private final UUID world;
    private final String name;
    /** The new host when the world was handed over, or else the one who is gone. */
    private final String host;
    /** Why the connection ended, or null when the world was handed over. */
    private final Component reason;
    /** Openings of the world that are over, though friends' statuses may still show them for a moment. */
    private final Set<String> over;
    /** The friend who was asked to open the world, or null. */
    private final Social.Elsewhere asked;
    /** What the player can do instead of waiting for the friend who was asked. */
    private final Runnable anyway, cancel;
    /** When this computer's copy was made, once known. */
    private Optional<Instant> copy = Optional.empty();
    private int ticks, seconds, nextTry, tries;
    private String shown = "";

    public WaitingForHostScreen(UUID world, String name, String host, Component reason, Set<String> over) {
        this(Component.translatable(reason == null ? "chainlink.moving.title" : "chainlink.gone.title", host), world, name,
                host, reason, over, null, null, null);
        WorldCopies.newest(world).thenAccept(c -> copy = c.map(newest -> newest.madeAt()));
    }

    /** Asks a friend to open the world, to join them and get their version. */
    static WaitingForHostScreen asking(UUID world, Social.Elsewhere friend, Runnable anyway, Runnable cancel) {
        return new WaitingForHostScreen(Component.translatable("chainlink.newer.asking.title", friend.name()), world, "",
                friend.name(), null, Set.of(), friend, anyway, cancel);
    }

    private WaitingForHostScreen(Component title, UUID world, String name, String host, Component reason, Set<String> over,
                                 Social.Elsewhere asked, Runnable anyway, Runnable cancel) {
        super(title);
        this.world = world;
        this.name = name;
        this.host = host;
        this.reason = reason;
        this.over = over;
        this.asked = asked;
        this.anyway = anyway;
        this.cancel = cancel;
    }

    @Override
    public void added() {
        shown = ""; // the text and buttons are made again
        if (joining == this) { // the player pressed Cancel, for example because of different mods
            joining = null;
            tries = MAX_TRIES;
        }
        refresh();
    }

    @Override
    public void tick() {
        if (++ticks % 20 != 0) return;
        seconds++;
        refresh();
        Social social = Social.get();
        if (asked != null && social.hostOf(world, over).isEmpty()) social.askToOpen(asked.friend(), world);
        if (seconds < nextTry || tries >= MAX_TRIES || social.waitingForAnswer()) return;
        social.hostOf(world, over).ifPresent(id -> {
            tries++;
            nextTry = seconds + RETRY_SECONDS;
            joining = this;
            joiningSince = System.currentTimeMillis();
            social.join(id);
        });
    }

    private void refresh() {
        boolean discord = Social.get().ready(), slow = seconds >= LONG_SECONDS;
        boolean canHost = copy.isPresent() && (reason != null || slow);
        String state = discord + "|" + slow + "|" + canHost;
        if (state.equals(shown)) return;
        shown = state;
        if (asked != null) {
            show(Component.translatable(slow ? "chainlink.newer.asking.slow" : "chainlink.newer.asking.about", host),
                    new Choice(Component.translatable("chainlink.newer.anyway"), anyway));
            return;
        }
        var text = reason != null ? Component.translatable("chainlink.gone.about", name, reason)
                : Component.translatable("chainlink.moving.about", name, host);
        if (!discord) text.append(" ").append(Component.translatable("chainlink.moving.no_discord"));
        else if (slow) text.append(" ").append(Component.translatable("chainlink.moving.slow"));
        if (!canHost) {
            show(text);
            return;
        }
        text.append("\n\n").append(Component.translatable("chainlink.gone.copy", CopiesScreen.when(copy.get())));
        show(text, new Choice(Component.translatable("chainlink.gone.take_over"), () -> SharedGateScreen.takeOver(world, this)));
    }

    /** The game is about to show a screen. Returns the one to show instead, if a Join of ours just failed. */
    public static Optional<Screen> insteadOf(Screen next) {
        WaitingForHostScreen waiting = joining;
        if (waiting == null) return Optional.empty();
        boolean failed = next instanceof DisconnectedScreen && Minecraft.getInstance().level == null
                && System.currentTimeMillis() - joiningSince < CONNECTING_MS && waiting.tries < MAX_TRIES;
        // The server list is where Cancel on the connecting screen goes.
        if (next instanceof DisconnectedScreen || next instanceof JoinMultiplayerScreen) joining = null;
        return failed ? Optional.of(waiting) : Optional.empty();
    }

    /** Playing in a world again. */
    public static void joined() {
        joining = null;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    protected Component closeLabel() {
        return Component.translatable(asked != null ? "gui.cancel" : "gui.toTitle");
    }

    @Override
    public void onClose() {
        if (asked != null) cancel.run();
        else minecraft.setScreen(new TitleScreen());
    }
}
