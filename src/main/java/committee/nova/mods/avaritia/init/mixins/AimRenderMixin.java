package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import committee.nova.mods.avaritia.ward.aim.AimWard;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Base shake suppression and final accepted-view/FOV protection. */
@Mixin(GameRenderer.class)
public abstract class AimRenderMixin {
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private Camera mainCamera;

    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
    private void avaritia$noHurtBob(PoseStack pose, float partialTick, CallbackInfo ci) {
        if ((AimWard.AIM && AimCameraWard.shouldSuppressScreenShake(minecraft.player))
                || (AimWard.AIM_CAMERA && AimCameraWard.shouldSuppressAdvancedScreenShake(minecraft.player))) ci.cancel();
    }

    @Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
    private void avaritia$noViewBob(PoseStack pose, float partialTick, CallbackInfo ci) {
        if ((AimWard.AIM && AimCameraWard.shouldSuppressScreenShake(minecraft.player))
                || (AimWard.AIM_CAMERA && AimCameraWard.shouldSuppressAdvancedScreenShake(minecraft.player))) ci.cancel();
    }

    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;)V",
            shift = At.Shift.BEFORE))
    private void avaritia$guardFinalCamera(float partialTick, long finishTimeNano, PoseStack poseStack, CallbackInfo ci) {
        AimCameraWard.restore(mainCamera);
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void avaritia$clampFov(Camera camera, float partialTick, boolean useFovSetting,
                                   CallbackInfoReturnable<Double> cir) {
        Double safe = AimCameraWard.clampFov(minecraft, camera, cir.getReturnValue());
        if (safe != null) cir.setReturnValue(safe);
    }
}
