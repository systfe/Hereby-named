package dev.herebynamed.fabric;

import dev.herebynamed.client.XaeroIntegration;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;

final class FabricXaeroHooks {
    static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!XaeroIntegration.onScreenInit(screen)) return;
            ScreenEvents.afterRender(screen).register((s, context, mx, my, delta) -> XaeroIntegration.onScreenRender(s, context, mx, my));
            ScreenEvents.afterTick(screen).register(XaeroIntegration::onScreenTick);
            ScreenMouseEvents.allowMouseClick(screen).register((s, x, y, button) -> XaeroIntegration.allowMouseClick(s, x, y, button));
            ScreenMouseEvents.allowMouseRelease(screen).register((s, x, y, button) -> XaeroIntegration.allowMouseRelease(s, x, y, button));
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, key, scan, mods) -> XaeroIntegration.allowKeyPress(s, key, mods));
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> XaeroIntegration.onClientTick(client, false));
    }

    private FabricXaeroHooks() {}
}
