package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import net.minecraft.client.Camera;
import net.minecraftforge.client.event.ViewportEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Guards the final Forge viewport FOV override while preserving constructor initialization. */
@Mixin(value = ViewportEvent.ComputeFov.class, remap = false)
public abstract class AimViewportFovMixin {
    @Inject(method = "setFOV", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardFov(double value, CallbackInfo ci) {
        ViewportEvent.ComputeFov event = (ViewportEvent.ComputeFov) (Object) this;
        if (committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA
                && !AimCameraWard.allowViewportFovMutation(event.getCamera())) ci.cancel();
    }

    @Inject(method = "setFOV", at = @At("TAIL"))
    private void avaritia$acceptFov(double value, CallbackInfo ci) {
        ViewportEvent.ComputeFov event = (ViewportEvent.ComputeFov) (Object) this;
        AimCameraWard.allowViewportFov(event.getCamera());
    }
}
