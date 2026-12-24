package dev.chainlink.mods;

import dev.chainlink.ChainLinkMod;
import dev.chainlink.core.mods.ModSet;
import dev.chainlink.core.mods.ModSet.Need;
import dev.chainlink.core.mods.StatusMods;
import dev.chainlink.mixin.NetworkInstanceAccessor;
import dev.chainlink.mixin.NetworkRegistryAccessor;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.registries.DataPackRegistriesHooks;
import net.minecraftforge.registries.RegistryManager;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.locating.IModFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The mods this game is running, and which of them the other side needs, worked out from what Forge itself
 * checks when a player connects: registered content, network channels and synced data. Mods that only change your
 * own game, like minimaps and shaders, come out as not needed.
 */
public final class LocalMods {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/mods");
    private static final Set<String> BUILT_IN = Set.of("minecraft", "forge", "fml");
    private static ModSet mods;
    private static String encoded;

    private LocalMods() {}

    /** Doesn't change while the game runs. */
    public static synchronized ModSet get() {
        if (mods == null) mods = read();
        return mods;
    }

    /**
     * The world's server list answer with the needed mods added. From {@code ServerStatusPacketListenerImplMixin}, on
     * a network thread. Never throws.
     *
     * @param json the answer as text, or null when it hasn't been written out yet
     */
    public static String addTo(ServerStatus status, String json) {
        try {
            String text = json != null ? json
                    : new com.google.gson.Gson().toJson(net.minecraft.Util.getOrThrow(ServerStatus.CODEC.encodeStart(
                            com.mojang.serialization.JsonOps.INSTANCE, status), IllegalStateException::new));
            synchronized (LocalMods.class) {
                if (encoded == null) encoded = get().forOthers().encode();
            }
            return StatusMods.add(text, encoded);
        } catch (Throwable t) {
            LOG.debug("Couldn't add the mod list (ignored)", t);
            return json;
        }
    }

    private static ModSet read() {
        Set<String> mutual = new HashSet<>(), optional = new HashSet<>();
        Set<String> needed = new HashSet<>();
        quietly("network channels", () -> NetworkRegistryAccessor.chainlink$instances().forEach((id, channel) -> {
            // Forge asks each side what it thinks of the other side not having the channel.
            String absent = NetworkRegistry.ABSENT.version();
            NetworkInstanceAccessor c = (NetworkInstanceAccessor) channel;
            boolean guestNeedsHost = !c.chainlink$clientAccepts().test(absent);
            boolean hostNeedsGuest = !c.chainlink$serverAccepts().test(absent);
            (guestNeedsHost ? mutual : hostNeedsGuest ? needed : optional).add(id.getNamespace());
        }));
        quietly("registries", () -> {
            for (ResourceLocation name : RegistryManager.getRegistryNamesForSyncToClient()) {
                for (ResourceLocation id : RegistryManager.ACTIVE.getRegistry(name).getKeys()) needed.add(id.getNamespace());
            }
        });
        quietly("data pack registries", () -> DataPackRegistriesHooks.getSyncedCustomRegistries()
                .forEach(key -> needed.add(key.location().getNamespace())));

        Set<String> mutualIds = modIds(mutual), neededIds = modIds(needed), optionalIds = modIds(optional);
        List<ModSet.Mod> out = new ArrayList<>();
        for (IModInfo m : ModList.get().getMods()) {
            String id = m.getModId();
            // Chain Link's own messages are optional on both sides, so friends never need the same version.
            if (BUILT_IN.contains(id) || id.equals(ChainLinkMod.MOD_ID)) continue;
            Need need = mutualIds.contains(id) ? Need.BOTH_SIDES : neededIds.contains(id) ? Need.TO_JOIN
                    : optionalIds.contains(id) ? Need.MAYBE : Need.NO;
            out.add(new ModSet.Mod(id, m.getDisplayName(), m.getVersion().toString(), need, container(m)));
        }
        ModSet set = new ModSet(out);
        LOG.info("{} of {} mods matter to friends who join", set.forOthers().all().size(), out.size());
        return set;
    }

    /** Which mods own these namespaces. Usually the mod's own id, else the mod whose file has assets or data for it. */
    private static Set<String> modIds(Set<String> namespaces) {
        Set<String> ids = new HashSet<>();
        for (String ns : namespaces) {
            if (BUILT_IN.contains(ns)) continue;
            if (ModList.get().isLoaded(ns)) {
                ids.add(ns);
                continue;
            }
            for (IModFileInfo file : ModList.get().getModFiles()) {
                if (file.getMods().isEmpty() || BUILT_IN.contains(file.getMods().get(0).getModId())) continue;
                if (has(file.getFile(), "assets", ns) || has(file.getFile(), "data", ns)) {
                    ids.add(file.getMods().get(0).getModId());
                    break;
                }
            }
        }
        return ids;
    }

    private static boolean has(IModFile file, String folder, String namespace) {
        try {
            return Files.isDirectory(file.findResource(folder, namespace));
        } catch (Throwable t) {
            return false;
        }
    }

    /** The id of the outermost mod whose jar contains this mod's jar, or its own id. */
    private static String container(IModInfo mod) {
        String id = mod.getModId();
        try {
            // Forge doesn't say it, but the place of a jar inside another jar starts with the outer one's.
            String place = place(mod.getOwningFile().getFile());
            String outer = null;
            for (IModFileInfo file : ModList.get().getModFiles()) {
                String other = place(file.getFile());
                if (file.getMods().isEmpty() || !place.startsWith(other + "/") || outer != null && other.length() >= outer.length()) continue;
                outer = other;
                id = file.getMods().get(0).getModId();
            }
        } catch (Throwable t) {
            LOG.debug("Couldn't tell which file {} ships in", mod.getModId());
        }
        return id;
    }

    private static String place(IModFile file) {
        return file.getFilePath().toUri().toString();
    }

    /** Forge's internals may change: then that part is left out, and Forge's own check still runs on joining. */
    private static void quietly(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            LOG.warn("Mod check can't read {}: {}", what, t.toString());
        }
    }
}
