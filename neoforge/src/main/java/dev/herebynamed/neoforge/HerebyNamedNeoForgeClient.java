package dev.herebynamed.neoforge;

import dev.herebynamed.client.HerebyNamedClient;
import dev.herebynamed.client.MapDependencyGate;
import dev.herebynamed.client.MissingMapModScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;

public final class HerebyNamedNeoForgeClient {
    public static void init(IEventBus modBus) {
        NeoForgeTransport.registerClientReceiver(HerebyNamedClient.REGIONS::receive);
        modBus.addListener(HerebyNamedNeoForgeClient::onRegisterGuiLayers);

        NeoForge.EVENT_BUS.addListener(HerebyNamedNeoForgeClient::onClientTick);
        NeoForge.EVENT_BUS.addListener(HerebyNamedNeoForgeClient::onLoggingIn);
        NeoForge.EVENT_BUS.addListener(HerebyNamedNeoForgeClient::onLoggingOut);

        HerebyNamedClient.initialize();
        if (MapDependencyGate.isMissingSupportedMapMod()) {
            NeoForge.EVENT_BUS.addListener(HerebyNamedNeoForgeClient::onScreenOpening);
        }
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CHAT, ResourceLocation.fromNamespaceAndPath("hereby_named", "titles"),
                (guiGraphics, deltaTracker) -> {
                    if (Minecraft.getInstance().screen == null) {
                        HerebyNamedClient.TITLES.render(guiGraphics, deltaTracker.getGameTimeDeltaPartialTick(false));
                    }
                });
    }

    public static void initMapIntegration() {
        if (net.neoforged.fml.ModList.get().isLoaded("xaeroworldmap")) {
            NeoForgeXaeroHooks.register();
        }
        if (net.neoforged.fml.ModList.get().isLoaded("diorama")) {
            dev.herebynamed.diorama.DioramaIntegration.initialize();
        }
    }

    private static void onScreenOpening(ScreenEvent.Opening event) {
        if (Minecraft.getInstance().isRunning() && !(event.getNewScreen() instanceof MissingMapModScreen)) {
            event.setNewScreen(new MissingMapModScreen(false));
        }
    }

    private static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        HerebyNamedClient.reset();
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        HerebyNamedClient.reset();
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        HerebyNamedClient.tick(Minecraft.getInstance());
    }

    private HerebyNamedNeoForgeClient() {}
}
