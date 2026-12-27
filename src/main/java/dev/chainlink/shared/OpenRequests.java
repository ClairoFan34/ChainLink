package dev.chainlink.shared;

import dev.chainlink.core.safety.SafetyCheck;
import dev.chainlink.discord.Social;
import dev.chainlink.ui.OreToast;
import dev.chainlink.ui.SharedGateScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Friends who have an older version of a shared world and would like ours. Opening the world to them is enough: they join
 * by themselves and get the copy like any member does. Client thread.
 */
public final class OpenRequests {
    /** Shown again after this long while the friend is still asking. */
    private static final long AGAIN_MS = TimeUnit.MINUTES.toMillis(1);
    private static final Map<String, Long> SHOWN = new HashMap<>();

    private OpenRequests() {}

    /** Every second from the client tick. */
    public static void tick() {
        for (LastPlayed.World world : LastPlayed.all()) {
            UUID id = world.version().world();
            for (Social.Asker friend : Social.get().askingFor(id)) {
                String name = SafetyCheck.nameKey(friend.minecraftName());
                if (world.members().values().stream().noneMatch(m -> SafetyCheck.nameKey(m).equals(name))) continue;
                boolean here = SharedWorld.world().filter(id::equals).isPresent();
                IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
                if (here && server != null && server.isPublished()) continue; // they join in a moment
                long now = System.currentTimeMillis();
                Long before = SHOWN.get(friend.id() + "/" + id);
                if (before != null && now - before < AGAIN_MS) continue;
                SHOWN.put(friend.id() + "/" + id, now);
                OreToast.wanted(friend.id(), friend.name(), world.name(), here || inMenus() ? () -> open(id) : null);
            }
        }
    }

    private static boolean inMenus() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null && mc.getSingleplayerServer() == null && mc.getConnection() == null;
    }

    private static void open(UUID world) {
        Minecraft mc = Minecraft.getInstance();
        if (inMenus()) SharedGateScreen.takeOver(world, mc.screen);
        else if (SharedWorld.world().filter(world::equals).isPresent()) HostSwitch.openToFriends(mc.getSingleplayerServer());
    }
}
