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
 * {@code LivingEntity.hurt} 硬拦截（移植自永恒之爱 LivingEntityMixin.hurt）。
 *
 * <p>事件层（{@code LivingHurtEvent} 等）能取消「走事件」的伤害，但模组可以直接
 * 调用 {@code living.hurt(source, amount)} 绕过自家事件总线。这里在方法头直接
 * 返回 {@code false}：受保护实体根本不进入原版伤害管线——不掉血、不击退、
 * 不消耗耐久、不触发依赖 hurt 的连锁。{@code Entity.hurt} 侧由
 * {@link InfinityHurtWardMixin} 同步守。</p>
 *
 * <p>原版自己的调用（摔落/溺水/火焰结算）同样被拦——这正是超级防御的语义：
 * 佩戴者对一切伤害免疫，伤害表现由事件层记账。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityLivingHurtWardMixin {

    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardHurt(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (!InfinityWard.HURT_WARD) {
            return;
        }
        if (LifecycleWard.isProtectedLiving((Entity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
