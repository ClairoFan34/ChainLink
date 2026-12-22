package dev.chainlink;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

@Mod(value = ChainLinkMod.MOD_ID, dist = Dist.CLIENT)
public final class ChainLinkMod {
    public static final String MOD_ID = "chainlink";

    public ChainLinkMod(IEventBus modBus, ModContainer container) {
        ChainLinkClient.init();
        modBus.addListener(ChainLinkClient::onRegisterKeys);
        modBus.addListener(dev.chainlink.shared.CopyMessages::register);
    }
}
