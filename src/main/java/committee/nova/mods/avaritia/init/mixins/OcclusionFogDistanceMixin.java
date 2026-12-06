package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.client.OcclusionWard;
import com.mojang.blaze3d.shaders.FogShape;
import net.minecraftforge.client.event.ViewportEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Protect the current frame's environment-derived fog planes, not a fixed maximum distance. */
@Mixin(value = ViewportEvent.RenderFog.class, remap = false)
public abstract class OcclusionFogDistanceMixin {
    @Unique
    private boolean avaritia$occlusionReady;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void avaritia$finishFogDistanceInitialization(CallbackInfo ci) {
        avaritia$occlusionReady = true;
    }

    @Inject(method = {"setNearPlaneDistance", "setFarPlaneDistance",
            "scaleNearPlaneDistance", "scaleFarPlaneDistance"}, at = @At("HEAD"), cancellable = true)
    private void avaritia$guardFogPlane(float value, CallbackInfo ci) {
        if (avaritia$occlusionReady
                && OcclusionWard.blockFogMutation(((ViewportEvent) (Object) this).getCamera())) {
            ci.cancel();
        }
    }

    @Inject(method = "setFogShape", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardFogShape(FogShape shape, CallbackInfo ci) {
        if (avaritia$occlusionReady
                && OcclusionWard.blockFogMutation(((ViewportEvent) (Object) this).getCamera())) {
            ci.cancel();
        }
    }
}
