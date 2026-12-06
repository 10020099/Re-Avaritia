package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimRotationAccess;
import committee.nova.mods.avaritia.ward.aim.AimSourceWard;
import committee.nova.mods.avaritia.ward.aim.AimWard;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Common entry guards; no client class is referenced on the dedicated-server path. */
@Mixin(Entity.class)
public abstract class AimEntityMixin implements AimRotationAccess {
    @Shadow private float yRot;
    @Shadow private float xRot;
    @Shadow public float yRotO;
    @Shadow public float xRotO;

    @Override public void avaritia$restoreAim(float yaw, float pitch, float yawOld, float pitchOld) {
        yRot = yaw; xRot = pitch; yRotO = yawOld; xRotO = pitchOld;
    }

    private static boolean avaritia$decideBasicClient(Entity self, float yaw, float pitch) {
        Minecraft minecraft = Minecraft.getInstance();
        long gameTime = minecraft != null && minecraft.level != null ? minecraft.level.getGameTime() : 0L;
        boolean blockYaw = AimSourceWard.shouldBlockClientRotation(self, true, gameTime);
        boolean blockPitch = AimSourceWard.shouldBlockClientRotation(self, false, gameTime);
        if (!blockYaw && !blockPitch) AimSourceWard.recordTrusted(self, yaw, pitch);
        return blockYaw || blockPitch;
    }

    private static boolean avaritia$blockClientWrite(Entity self, float yaw, float pitch) {
        if (AimSourceWard.shouldBlockAdvancedClientRotation(self)) return true;
        return AimWard.AIM && avaritia$decideBasicClient(self, yaw, pitch);
    }

    @Inject(method = "setYRot(F)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardYaw(float yaw, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self instanceof net.minecraft.world.entity.player.Player && self.level() != null && self.level().isClientSide()) {
            if (avaritia$blockClientWrite(self, yaw, self.getXRot())) ci.cancel();
            return;
        }
        if (AimWard.shouldBlockRotation(self, yaw, true)) ci.cancel();
    }

    @Inject(method = "setXRot(F)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardPitch(float pitch, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self instanceof net.minecraft.world.entity.player.Player && self.level() != null && self.level().isClientSide()) {
            if (avaritia$blockClientWrite(self, self.getYRot(), pitch)) ci.cancel();
            return;
        }
        if (AimWard.shouldBlockRotation(self, pitch, false)) ci.cancel();
    }

    @Inject(method = "setRot(FF)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardRot(float yaw, float pitch, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self instanceof net.minecraft.world.entity.player.Player && self.level() != null && self.level().isClientSide()) {
            if (avaritia$blockClientWrite(self, yaw, pitch)) ci.cancel();
            return;
        }
        if (AimWard.shouldBlockRotation(self, yaw, true) || AimWard.shouldBlockRotation(self, pitch, false)) ci.cancel();
    }

    @Inject(method = "setYRot", at = @At("TAIL"))
    private void avaritia$acceptYaw(float value, CallbackInfo ci) {
        AimSourceWard.accepted((Entity) (Object) this, yRot, true);
    }

    @Inject(method = "setXRot", at = @At("TAIL"))
    private void avaritia$acceptPitch(float value, CallbackInfo ci) {
        AimSourceWard.accepted((Entity) (Object) this, xRot, false);
    }

    @Inject(method = "lookAt(Lnet/minecraft/commands/arguments/EntityAnchorArgument$Anchor;Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardLook(EntityAnchorArgument.Anchor anchor, Vec3 target, CallbackInfo ci) {
        if (AimSourceWard.blockLookAt((Entity) (Object) this)) ci.cancel();
    }

}
