package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code Entity.hurt} 硬拦截（{@code /kill} 与模组直调的入口侧）。
 * 见 {@link InfinityLivingHurtWardMixin} 的完整说明。
 */
@Mixin(Entity.class)
public abstract class InfinityHurtWardMixin {

    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardHurt(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (!InfinityWard.HURT_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (self instanceof LivingEntity && LifecycleWard.isProtectedLiving(self)) {
            cir.setReturnValue(false);
        }
    }
}
