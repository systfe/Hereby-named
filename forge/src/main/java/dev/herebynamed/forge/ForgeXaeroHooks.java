package dev.herebynamed.forge;

import dev.herebynamed.client.XaeroIntegration;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;

final class ForgeXaeroHooks {
    static void register() {
        MinecraftForge.EVENT_BUS.addListener(ForgeXaeroHooks::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(ForgeXaeroHooks::onScreenInit);
        MinecraftForge.EVENT_BUS.addListener(ForgeXaeroHooks::onScreenRender);
        MinecraftForge.EVENT_BUS.addListener(ForgeXaeroHooks::onScreenMouseClick);
        MinecraftForge.EVENT_BUS.addListener(ForgeXaeroHooks::onScreenMouseRelease);
        MinecraftForge.EVENT_BUS.addListener(ForgeXaeroHooks::onScreenKeyPressed);
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            XaeroIntegration.onClientTick(Minecraft.getInstance(), true);
        }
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

    private ForgeXaeroHooks() {}
}
