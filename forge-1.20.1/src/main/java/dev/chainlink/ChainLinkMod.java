package dev.chainlink;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

@Mod(ChainLinkMod.MOD_ID)
public final class ChainLinkMod {
    public static final String MOD_ID = "chainlink";

    public ChainLinkMod() {
        // Forge 1.20.1 also loads client mods on dedicated servers, where there's nothing for Chain Link to do.
        if (FMLEnvironment.dist == Dist.CLIENT) Client.start();
    }

    /** Apart, so a dedicated server never loads client classes. */
    private static final class Client {
        static void start() {
            ChainLinkClient.init();
            FMLJavaModLoadingContext.get().getModEventBus().addListener(ChainLinkClient::onRegisterKeys);
            dev.chainlink.shared.CopyMessages.register();
        }
    }
}
