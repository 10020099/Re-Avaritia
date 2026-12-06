package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records the vanilla camera after player yaw/pitch, perspective and collision calculations. */
@Mixin(Camera.class)
public abstract class AimCameraMixin {
    @Inject(method = "setRotation", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardCameraRotation(float yaw, float pitch, CallbackInfo ci) {
        if (!AimCameraWard.allowCameraWrite((Camera) (Object) this)) ci.cancel();
    }

    @Inject(method = "setPosition(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardCameraPosition(Vec3 position, CallbackInfo ci) {
        if (!AimCameraWard.allowCameraWrite((Camera) (Object) this)) ci.cancel();
    }

    @Inject(method = "setPosition(DDD)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardCameraPosition(double x, double y, double z, CallbackInfo ci) {
        if (!AimCameraWard.allowCameraWrite((Camera) (Object) this)) ci.cancel();
    }

    @Inject(method = "setAnglesInternal(FF)V", remap = false, at = @At("HEAD"), cancellable = true)
    private void avaritia$guardInternalAngles(float yaw, float pitch, CallbackInfo ci) {
        if (!AimCameraWard.allowRotation((Camera) (Object) this, yaw, pitch)) ci.cancel();
    }

    @Inject(method = "setup", at = @At("TAIL"))
    private void avaritia$cameraSetup(BlockGetter level, Entity entity, boolean detached,
                                      boolean thirdPerson, float partialTick, CallbackInfo ci) {
        AimCameraWard.correct((Camera) (Object) this, entity, level, detached, thirdPerson, partialTick);
    }
}
