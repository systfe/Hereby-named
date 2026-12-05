package dev.herebynamed.diorama.mixin;

import dev.diorama.drawing.DrawMode;
import dev.diorama.render.MapViewport;
import dev.herebynamed.diorama.DioramaTerritoryController;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = DrawMode.class, remap = false)
public abstract class DrawModeMixin {
    @Shadow
    private static DrawMode.Tool tool;

    @Shadow
    private boolean active;

    @Shadow
    private boolean paletteOpen;

    @Shadow
    private void commitNote() {}

    @Shadow
    private void cancel() {}

    @Inject(method = "pick", at = @At("HEAD"), cancellable = true, remap = false)
    private void hereby$onPick(DrawMode.Tool picked, CallbackInfo ci) {
        if (picked == DrawMode.Tool.AREA || picked == DrawMode.Tool.ERASE) {
            this.commitNote();
            this.cancel();
            tool = picked;
            this.paletteOpen = false;
            DioramaTerritoryController.onSelectDrawTool(picked == DrawMode.Tool.AREA);
            ci.cancel();
            return;
        }
        DioramaTerritoryController.onSelectNativeDrawTool();
    }

    @Inject(method = "help", at = @At("HEAD"), cancellable = true, remap = false)
    private void hereby$onHelp(CallbackInfoReturnable<Component> cir) {
        if (tool == DrawMode.Tool.AREA) {
            cir.setReturnValue(Component.literal("疆域创建与涂抹：左键涂抹 / Shift 框选 / Ctrl 长按群系填充 / 上方点“+”新建区域"));
        } else if (tool == DrawMode.Tool.ERASE) {
            cir.setReturnValue(Component.literal("疆域擦除：左键或 Shift 框选 / Ctrl 长按擦除区域区块"));
        }
    }

    @Inject(method = "toggle", at = @At("RETURN"), remap = false)
    private void hereby$onToggle(CallbackInfo ci) {
        DioramaTerritoryController.onDrawModeToggled(this.active, tool == DrawMode.Tool.AREA, tool == DrawMode.Tool.ERASE);
    }

    @Inject(method = "stop", at = @At("RETURN"), remap = false)
    private void hereby$onStop(CallbackInfo ci) {
        DioramaTerritoryController.onDrawModeToggled(false, false, false);
    }

    @Inject(method = "close", at = @At("RETURN"), remap = false)
    private void hereby$onClose(CallbackInfo ci) {
        DioramaTerritoryController.onDrawModeClosed();
    }

    @Inject(method = "onControls", at = @At("RETURN"), cancellable = true, remap = false)
    private void hereby$onControls(double x, double y, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() && DioramaTerritoryController.isOnTerritoryControls(x, y)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "pans", at = @At("HEAD"), cancellable = true, remap = false)
    private void hereby$onPans(int button, CallbackInfoReturnable<Boolean> cir) {
        if (DioramaTerritoryController.isTerritoryInteractive()) {
            cir.setReturnValue(DioramaTerritoryController.shouldPanInDrawMode(
                    true, DioramaTerritoryController.isSelectionModifierDown(), button));
        }
    }

    @Inject(method = "press", at = @At("HEAD"), cancellable = true, remap = false)
    private void hereby$onPress(MapViewport.View view, Font font, String dimension, double x, double y, int button, CallbackInfoReturnable<Boolean> cir) {
        if (!this.paletteOpen && (tool == DrawMode.Tool.AREA || tool == DrawMode.Tool.ERASE)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "drag", at = @At("HEAD"), cancellable = true, remap = false)
    private void hereby$onDrag(MapViewport.View view, Font font, String dimension, double x, double y, CallbackInfoReturnable<Boolean> cir) {
        if (tool == DrawMode.Tool.AREA || tool == DrawMode.Tool.ERASE) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "release", at = @At("HEAD"), cancellable = true, remap = false)
    private void hereby$onRelease(MapViewport.View view, Font font, String dimension, double x, double y, int button, boolean outside, CallbackInfoReturnable<Boolean> cir) {
        if (tool == DrawMode.Tool.AREA || tool == DrawMode.Tool.ERASE) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "key", at = @At("HEAD"), cancellable = true, remap = false)
    private void hereby$onKey(int key, String dimension, CallbackInfoReturnable<Boolean> cir) {
        if (DioramaTerritoryController.handleKeyPress(key, dimension)) {
            cir.setReturnValue(true);
        }
    }
}
