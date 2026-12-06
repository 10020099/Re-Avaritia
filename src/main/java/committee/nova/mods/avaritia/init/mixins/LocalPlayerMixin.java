package committee.nova.mods.avaritia.init.mixins;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import committee.nova.mods.avaritia.common.item.tools.infinity.InfinityShieldItem;
import committee.nova.mods.avaritia.ward.aim.AimSourceWard;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
    @Inject(method = "aiStep", at = @At("HEAD"))
    private void avaritia$advancedInputTickHead(CallbackInfo ci) {
        if (committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA)
            AimSourceWard.beginTick((LocalPlayer) (Object) this);
    }

    @Inject(method = "aiStep", at = @At("TAIL"))
    private void avaritia$advancedInputTickTail(CallbackInfo ci) {
        if (committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA)
            AimSourceWard.endTick((LocalPlayer) (Object) this);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void avaritia$advancedTickTail(CallbackInfo ci) {
        if (committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA)
            AimSourceWard.resyncAfterTick((LocalPlayer) (Object) this);
    }
    @Inject(method = "getViewYRot", at = @At("RETURN"), cancellable = true)
    private void avaritia$acceptedViewYaw(float partialTick, CallbackInfoReturnable<Float> cir) {
        if (committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA)
            cir.setReturnValue(AimSourceWard.view((LocalPlayer) (Object) this, partialTick, true, cir.getReturnValue()));
    }

    @Inject(method = "getViewXRot", at = @At("RETURN"), cancellable = true)
    private void avaritia$acceptedViewPitch(float partialTick, CallbackInfoReturnable<Float> cir) {
        if (committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA)
            cir.setReturnValue(AimSourceWard.view((LocalPlayer) (Object) this, partialTick, false, cir.getReturnValue()));
    }
    // Compose with other mods' movement/sprint checks without changing actual item-use state.
    @ModifyExpressionValue(method = {"aiStep", "canStartSprinting"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z"))
    private boolean avaritia$shieldDoesNotSlowMovement(boolean usingItem) {
        return usingItem && !(((LocalPlayer) (Object) this).getUseItem().getItem() instanceof InfinityShieldItem);
    }
}
