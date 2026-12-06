package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stops unrequested camera-entity replacement without changing spectator or vanilla login setup. */
@Mixin(Minecraft.class)
public abstract class AimObserverMixin {
    @Inject(method = "setCameraEntity", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardObserver(Entity next, CallbackInfo ci) {
        if (committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA
                && !AimCameraWard.allowObserverChange(next)) ci.cancel();
    }
}
