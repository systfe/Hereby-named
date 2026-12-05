package dev.herebynamed.diorama.mixin;

import dev.diorama.MinimapHud;
import dev.herebynamed.diorama.DioramaTerritoryController;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MinimapHud.class, remap = false)
public abstract class MinimapHudMixin {
    @Shadow
    private int shownLayer;

    @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;F)V", at = @At("TAIL"), remap = false)
    private void hereby$afterRender(GuiGraphics graphics, float partialTick, CallbackInfo ci) {
        int[] bounds = MinimapHud.shown();
        DioramaTerritoryController.onMinimapRender(graphics, partialTick, this.shownLayer, bounds);
    }
}
