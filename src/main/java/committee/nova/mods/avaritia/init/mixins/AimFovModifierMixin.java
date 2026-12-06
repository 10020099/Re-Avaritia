package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import net.minecraftforge.client.event.ComputeFovModifierEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps vanilla FOV setup and blocks unapproved modifier changes for protected local players. */
@Mixin(value = ComputeFovModifierEvent.class, remap = false)
public abstract class AimFovModifierMixin {
    @Inject(method = "setNewFovModifier", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardFov(float value, CallbackInfo ci) {
        ComputeFovModifierEvent event = (ComputeFovModifierEvent) (Object) this;
        if (committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA
                && !AimCameraWard.allowFovMutation(event.getPlayer())) ci.cancel();
    }

    @Inject(method = "setNewFovModifier", at = @At("TAIL"))
    private void avaritia$recordAllowedFov(float value, CallbackInfo ci) {
        ComputeFovModifierEvent event = (ComputeFovModifierEvent) (Object) this;
        AimCameraWard.acceptedFovModifier(event.getPlayer());
    }
}
