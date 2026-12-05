package dev.herebynamed.fabric;

import dev.herebynamed.client.ClientTransport;
import dev.herebynamed.client.HerebyNamedClient;
import dev.herebynamed.client.MapDependencyGate;
import dev.herebynamed.client.MissingMapModScreen;
import dev.herebynamed.platform.PlatformHelper;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;

public final class HerebyNamedFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        PlatformHelper.init(new FabricPlatformHelper());
        ClientTransport.initialize(HerebyNamedClient.REGIONS::receive);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> HerebyNamedClient.reset());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> HerebyNamedClient.reset());
        ClientTickEvents.END_CLIENT_TICK.register(HerebyNamedClient::tick);
        PlatformHelper.get().registerTitles(HerebyNamedClient.TITLES);
        HerebyNamedClient.initialize();
        if (MapDependencyGate.isMissingSupportedMapMod()) {
            boolean fabric1211 = PlatformHelper.get().isFabric1211();
            ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
                if (client.isRunning() && !(screen instanceof MissingMapModScreen)) {
                    client.setScreen(new MissingMapModScreen(fabric1211));
                }
            });
        }
    }
}
