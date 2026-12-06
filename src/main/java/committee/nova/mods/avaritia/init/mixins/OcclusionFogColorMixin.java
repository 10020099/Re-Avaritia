package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.client.OcclusionWard;
import net.minecraftforge.client.event.ViewportEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep the environment's initial fog color; extra event mutations are optional screen effects. */
@Mixin(value = ViewportEvent.ComputeFogColor.class, remap = false)
public abstract class OcclusionFogColorMixin {
    @Unique
    private boolean avaritia$occlusionReady;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void avaritia$finishFogColorInitialization(CallbackInfo ci) {
        avaritia$occlusionReady = true;
    }

    @Inject(method = {"setRed", "setGreen", "setBlue"}, at = @At("HEAD"), cancellable = true)
    private void avaritia$guardFogColor(float value, CallbackInfo ci) {
        if (avaritia$occlusionReady
                && OcclusionWard.blockFogMutation(((ViewportEvent) (Object) this).getCamera())) {
            ci.cancel();
        }
    }
}
