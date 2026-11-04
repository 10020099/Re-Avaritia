package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 有害效果添加入口拦截（移植自永恒之爱 LivingEntityMixin.addEffect / onEffectAdded）。
 *
 * <p>既有的「每 tick 清非增益效果」是事后清理——效果已经触发过
 * {@code onEffectAdded} 回调（音效、粒子、首次结算）。这里在添加入口直接拒掉
 * {@code MobEffectCategory.HARMFUL} 效果：根本不进实体，首次回调也不发生。
 * 有益 / 中性效果（含隐身药水）不受影响。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityEffectWardMixin {

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$wardAddEffectWithSource(MobEffectInstance instance, Entity source,
                                                  CallbackInfoReturnable<Boolean> cir) {
        if (shouldBlock(instance)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;)Z",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$wardAddEffect(MobEffectInstance instance, CallbackInfoReturnable<Boolean> cir) {
        if (shouldBlock(instance)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "onEffectAdded", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardOnEffectAdded(MobEffectInstance instance, Entity source, CallbackInfo ci) {
        if (shouldBlock(instance)) {
            ci.cancel();
        }
    }

    private boolean shouldBlock(MobEffectInstance instance) {
        if (!InfinityWard.EFFECT_WARD || instance == null) {
            return false;
        }
        if (instance.getEffect().getCategory() != MobEffectCategory.HARMFUL) {
            return false;
        }
        return LifecycleWard.isProtectedLiving((Entity) (Object) this);
    }
}
