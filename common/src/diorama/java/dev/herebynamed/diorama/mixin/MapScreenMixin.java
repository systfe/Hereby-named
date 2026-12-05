package dev.herebynamed.diorama.mixin;

import dev.diorama.MapScreen;
import dev.herebynamed.diorama.DioramaCameraControl;
import dev.herebynamed.diorama.DioramaTerritoryController;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MapScreen.class)
public abstract class MapScreenMixin implements DioramaCameraControl {
    @Shadow(remap = false)
    private Button drawButton;
    @Shadow(remap = false)
    private double centerU;
    @Shadow(remap = false)
    private double centerV;
    @Shadow(remap = false)
    private boolean following;

    @Override
    public double hereby$centerU() {
        return this.centerU;
    }

    @Override
    public double hereby$centerV() {
        return this.centerV;
    }

    @Override
    public void hereby$setCamera(double u, double v) {
        this.centerU = u;
        this.centerV = v;
        this.following = false;
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void hereby$afterInit(CallbackInfo ci) {
        DioramaTerritoryController.onMapScreenInit((MapScreen) (Object) this, this.drawButton);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void hereby$afterTick(CallbackInfo ci) {
        DioramaTerritoryController.onMapScreenTick((MapScreen) (Object) this);
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void hereby$beforeRender(GuiGraphics graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        DioramaTerritoryController.tickCameraPan((MapScreen) (Object) this);
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Ldev/diorama/MapScreen;placeControls()V", remap = false))
    private void hereby$renderRegions(GuiGraphics graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        DioramaTerritoryController.onMapScreenRenderWorld((MapScreen) (Object) this, graphics, mouseX, mouseY, delta);
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void hereby$afterRender(GuiGraphics graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        DioramaTerritoryController.onMapScreenRenderUi((MapScreen) (Object) this, graphics, mouseX, mouseY, delta, this.drawButton);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void hereby$onMouseClicked(double x, double y, int button, CallbackInfoReturnable<Boolean> cir) {
        if (DioramaTerritoryController.handleMouseClick((MapScreen) (Object) this, x, y, button)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void hereby$onMouseDragged(double x, double y, int button, double dx, double dy, CallbackInfoReturnable<Boolean> cir) {
        if (DioramaTerritoryController.handleMouseDrag((MapScreen) (Object) this, x, y, button)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void hereby$onMouseReleased(double x, double y, int button, CallbackInfoReturnable<Boolean> cir) {
        if (DioramaTerritoryController.handleMouseRelease((MapScreen) (Object) this, x, y, button)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void hereby$onKeyPressed(int key, int scanCode, int modifiers, CallbackInfoReturnable<Boolean> cir) {
        if (DioramaTerritoryController.handleScreenKeyPress((MapScreen) (Object) this, key)) {
            cir.setReturnValue(true);
        }
    }
}
