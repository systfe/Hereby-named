package dev.herebynamed.forge;

import dev.herebynamed.client.HerebyNamedClient;
import dev.herebynamed.client.MapDependencyGate;
import dev.herebynamed.client.MissingMapModScreen;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;

public final class HerebyNamedForgeClient {
    public static void init() {
        ForgeTransport.registerClientReceiver(HerebyNamedClient.REGIONS::receive);
        MinecraftForge.EVENT_BUS.addListener(HerebyNamedForgeClient::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(HerebyNamedForgeClient::onLoggingIn);
        MinecraftForge.EVENT_BUS.addListener(HerebyNamedForgeClient::onLoggingOut);
        MinecraftForge.EVENT_BUS.addListener(HerebyNamedForgeClient::onRenderOverlay);

        HerebyNamedClient.initialize();
        if (MapDependencyGate.isMissingSupportedMapMod()) {
            MinecraftForge.EVENT_BUS.addListener(HerebyNamedForgeClient::onScreenOpening);
        }
    }

    public static void initMapIntegration() {
        if (net.minecraftforge.fml.ModList.get().isLoaded("xaeroworldmap")) {
            ForgeXaeroHooks.register();
        }
        if (net.minecraftforge.fml.ModList.get().isLoaded("diorama")) {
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

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            HerebyNamedClient.tick(Minecraft.getInstance());
        }
    }

    private static void onRenderOverlay(RenderGuiOverlayEvent.Post event) {
        if (Minecraft.getInstance().screen == null && VanillaGuiOverlay.CHAT_PANEL.id().equals(event.getOverlay().id())) {
            HerebyNamedClient.TITLES.render(event.getGuiGraphics(), event.getPartialTick());
        }
    }

    private HerebyNamedForgeClient() {}
}
