package dev.herebynamed.diorama.mixin;

import dev.diorama.MinimapHud;
import dev.herebynamed.diorama.DioramaTerritoryController;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinimapHud.class)
public abstract class MinimapHudMixin {
    @Shadow(remap = false)
    private int shownLayer;

    @Inject(method = "render", at = @At("TAIL"))
    private void hereby$afterRender(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        int[] bounds = MinimapHud.shown();
        DioramaTerritoryController.onMinimapRender(graphics, deltaTracker.getGameTimeDeltaPartialTick(true), this.shownLayer, bounds);
    }
}
