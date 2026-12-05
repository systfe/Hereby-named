package dev.herebynamed.neoforge;

import dev.herebynamed.client.XaeroIntegration;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

final class NeoForgeXaeroHooks {
    static void register() {
        NeoForge.EVENT_BUS.addListener(NeoForgeXaeroHooks::onClientTick);
        NeoForge.EVENT_BUS.addListener(NeoForgeXaeroHooks::onScreenInit);
        NeoForge.EVENT_BUS.addListener(NeoForgeXaeroHooks::onScreenRender);
        NeoForge.EVENT_BUS.addListener(NeoForgeXaeroHooks::onScreenMouseClick);
        NeoForge.EVENT_BUS.addListener(NeoForgeXaeroHooks::onScreenMouseRelease);
        NeoForge.EVENT_BUS.addListener(NeoForgeXaeroHooks::onScreenKeyPressed);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        XaeroIntegration.onClientTick(Minecraft.getInstance(), true);
    }

    private static void onScreenInit(ScreenEvent.Init.Post event) {
        XaeroIntegration.onScreenInit(event.getScreen());
    }

    private static void onScreenRender(ScreenEvent.Render.Post event) {
        XaeroIntegration.onScreenRender(event.getScreen(), event.getGuiGraphics(), event.getMouseX(), event.getMouseY());
    }

    private static void onScreenMouseClick(ScreenEvent.MouseButtonPressed.Pre event) {
        if (!XaeroIntegration.allowMouseClick(event.getScreen(), event.getMouseX(), event.getMouseY(), event.getButton())) {
            event.setCanceled(true);
        }
    }

    private static void onScreenMouseRelease(ScreenEvent.MouseButtonReleased.Pre event) {
        if (!XaeroIntegration.allowMouseRelease(event.getScreen(), event.getMouseX(), event.getMouseY(), event.getButton())) {
            event.setCanceled(true);
        }
    }

    private static void onScreenKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        if (!XaeroIntegration.allowKeyPress(event.getScreen(), event.getKeyCode(), event.getModifiers())) {
            event.setCanceled(true);
        }
    }

    private NeoForgeXaeroHooks() {}
}
