package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.client.event.ViewportEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Constrains event writes and exposes only the accepted angles to GameRenderer. */
@Mixin(value = ViewportEvent.ComputeCameraAngles.class, remap = false)
public abstract class AimViewportMixin {
    @Unique
    private ViewportEvent.ComputeCameraAngles avaritia$self() {
        return (ViewportEvent.ComputeCameraAngles) (Object) this;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void avaritia$begin(GameRenderer renderer, Camera camera, double partialTick,
                                float yaw, float pitch, float roll, CallbackInfo ci) {
        AimCameraWard.beginViewport(avaritia$self());
    }

    @Inject(method = "setYaw", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardYaw(float value, CallbackInfo ci) {
        if (AimCameraWard.blockViewport(avaritia$self())) ci.cancel();
    }

    @Inject(method = "setYaw", at = @At("TAIL"))
    private void avaritia$acceptYaw(float value, CallbackInfo ci) {
        AimCameraWard.acceptViewportSetter(avaritia$self(), 0, value);
    }

    @Inject(method = "setPitch", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardPitch(float value, CallbackInfo ci) {
        if (AimCameraWard.blockViewport(avaritia$self())) ci.cancel();
    }

    @Inject(method = "setPitch", at = @At("TAIL"))
    private void avaritia$acceptPitch(float value, CallbackInfo ci) {
        AimCameraWard.acceptViewportSetter(avaritia$self(), 1, value);
    }

    @Inject(method = "setRoll", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardRoll(float value, CallbackInfo ci) {
        if (AimCameraWard.blockViewport(avaritia$self())) ci.cancel();
    }

    @Inject(method = "setRoll", at = @At("TAIL"))
    private void avaritia$acceptRoll(float value, CallbackInfo ci) {
        AimCameraWard.acceptViewportSetter(avaritia$self(), 2, value);
    }

    @Inject(method = "getYaw", at = @At("RETURN"), cancellable = true)
    private void avaritia$finalYaw(CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(AimCameraWard.viewportAngle(avaritia$self(), 0, cir.getReturnValue()));
    }

    @Inject(method = "getPitch", at = @At("RETURN"), cancellable = true)
    private void avaritia$finalPitch(CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(AimCameraWard.viewportAngle(avaritia$self(), 1, cir.getReturnValue()));
    }

    @Inject(method = "getRoll", at = @At("RETURN"), cancellable = true)
    private void avaritia$finalRoll(CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(AimCameraWard.viewportAngle(avaritia$self(), 2, cir.getReturnValue()));
    }
}
