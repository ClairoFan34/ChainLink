package dev.chainlink.shared;

import dev.chainlink.ChainLinkClient;
import dev.chainlink.core.drive.DriveClient.DriveFileId;
import dev.chainlink.shared.CopyMessages.DriveAnswer;
import dev.chainlink.shared.CopyMessages.DriveAsk;
import dev.chainlink.shared.CopyMessages.InDrive;
import dev.chainlink.sync.GoogleAccount;
import dev.chainlink.sync.SharedCloud;
import dev.chainlink.ui.JoinDriveScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/** A member's side of a shared world that's in a friend's Google Drive: hears about it and asks to use it too. Client thread. */
public final class DriveInvite {
    /** The world we're playing in at a friend's, or null. */
    private static InDrive here;
    /** Files already mentioned since the game started. */
    private static final Set<String> MENTIONED = new HashSet<>();
    private static Consumer<Boolean> waiting;

    private DriveInvite() {}

    static void onInDrive(InDrive m) {
        if (Minecraft.getInstance().getSingleplayerServer() != null || !GoogleAccount.available()) return;
        InDrive safe;
        try {
            safe = new InDrive(m.world(), new DriveFileId(m.file()).id(), WorldCopies.clean(m.keeper()));
        } catch (IllegalArgumentException notAnId) {
            return;
        }
        here = safe;
        if (SharedCloud.link(safe.world()).filter(l -> l.file().equals(safe.file())).isPresent()) return;
        if (MENTIONED.add(safe.file())) ChainLinkClient.offerDrive(safe.keeper());
    }

    /** The player pressed the text in chat. */
    public static void open() {
        if (here == null) ChainLinkClient.say(Component.translatable("chainlink.cloud.not_here"));
        else Minecraft.getInstance().setScreen(new JoinDriveScreen(here.world(), here.file(), here.keeper()));
    }

    /** Asks the host to share the file with this account. */
    public static void ask(java.util.UUID world, String address, Consumer<Boolean> then) {
        waiting = then;
        WorldCopies.send(new DriveAsk(world, address));
    }

    static void onAnswer(DriveAnswer m) {
        Consumer<Boolean> then = waiting;
        waiting = null;
        if (then != null) then.accept(m.shared());
    }

    static void onDisconnected() {
        here = null;
        waiting = null;
    }
}
