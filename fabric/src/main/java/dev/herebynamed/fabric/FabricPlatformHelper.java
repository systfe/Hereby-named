package dev.herebynamed.fabric;

import dev.herebynamed.platform.PlatformHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;

public final class FabricPlatformHelper implements PlatformHelper {
    @Override
    public Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    @Override
    public boolean isFabric1211() {
        return FabricLoader.getInstance().getModContainer("minecraft")
                .map(c -> c.getMetadata().getVersion().getFriendlyString().startsWith("1.21.1"))
                .orElse(false);
    }

    @Override
    public boolean canSendToServer() {
        return dev.herebynamed.client.ClientTransport.canSend();
    }

    @Override
    public void sendToServer(FriendlyByteBuf packet) {
        dev.herebynamed.client.ClientTransport.send(packet);
    }

    @Override
    public boolean canSendToPlayer(ServerPlayer player) {
        return dev.herebynamed.net.ServerTransport.canSend(player);
    }

    @Override
    public void sendToPlayer(ServerPlayer player, FriendlyByteBuf packet) {
        dev.herebynamed.net.ServerTransport.send(player, packet);
    }

    @Override
    public void renderBackground(net.minecraft.client.gui.screens.Screen screen, net.minecraft.client.gui.GuiGraphics context, int mouseX, int mouseY, float delta) {
        dev.herebynamed.client.ClientUi.background(screen, context, mouseX, mouseY, delta);
    }

    @Override
    public void registerTitles(dev.herebynamed.client.RegionTitles titles) {
        dev.herebynamed.client.ClientUi.registerTitles(titles);
    }

    @Override
    public void initMapIntegration() {
        if (isModLoaded("xaeroworldmap")) {
            FabricXaeroHooks.register();
        }
        if (isModLoaded("diorama")) {
            dev.herebynamed.diorama.DioramaIntegration.initialize();
        }
    }
}
