package dev.chainlink.mods;

import dev.chainlink.ChainLinkMod;
import com.mojang.serialization.JsonOps;
import dev.chainlink.core.mods.ModSet;
import dev.chainlink.core.mods.ModSet.Need;
import dev.chainlink.core.mods.StatusMods;
import dev.chainlink.mixin.NetworkRegistryAccessor;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.registries.DataPackRegistriesHooks;
import net.neoforged.neoforge.registries.RegistryManager;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import net.neoforged.neoforgespi.locating.IModFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The mods this game is running, and which of them the other side needs, worked out from what NeoForge itself
 * checks when a player connects: registered content, network channels and synced data. Mods that only change your
 * own game, like minimaps and shaders, come out as not needed.
 */
public final class LocalMods {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/mods");
    private static final Set<String> BUILT_IN = Set.of("minecraft", "neoforge", "c");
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
                    : ServerStatus.CODEC.encodeStart(JsonOps.INSTANCE, status).getOrThrow().toString();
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
        quietly("network channels", () -> NetworkRegistryAccessor.chainlink$registrations().values().forEach(byId ->
                byId.forEach((id, channel) -> {
                    (channel.optional() ? optional : mutual).add(id.getNamespace());
                })));
        quietly("data maps", () -> RegistryManager.getDataMaps().values().forEach(byId -> byId.forEach((id, type) -> {
            if (type.mandatorySync()) mutual.add(id.getNamespace());
        })));

        Set<String> needed = new HashSet<>();
        quietly("registries", () -> {
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                if (!registry.doesSync()) continue;
                for (ResourceLocation id : registry.keySet()) needed.add(id.getNamespace());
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
            IModFile file = mod.getOwningFile().getFile();
            for (int depth = 0; depth < 16; depth++) {
                file = file.getDiscoveryAttributes().parent();
                if (file == null) break;
                if (!file.getModInfos().isEmpty()) id = file.getModInfos().get(0).getModId();
            }
        } catch (Throwable t) {
            LOG.debug("Couldn't tell which file {} ships in", mod.getModId());
        }
        return id;
    }

    /** NeoForge's internals may change: then that part is left out, and NeoForge's own check still runs on joining. */
    private static void quietly(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            LOG.warn("Mod check can't read {}: {}", what, t.toString());
        }
    }
}
