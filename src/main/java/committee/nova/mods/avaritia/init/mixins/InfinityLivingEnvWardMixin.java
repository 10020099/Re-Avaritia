package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import committee.nova.mods.avaritia.ward.StackWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link LivingEntity} 级环境拦截（二）：击退 + 摩擦丢弃。
 *
 * <p>{@code knockback} 与 {@code setDiscardFriction} 都是 {@link LivingEntity} 的方法
 * （不在 {@link Entity} 上），单独成类：</p>
 * <ul>
 *   <li><b>击退</b>：命中即拦——受保护实体不被任何外力击退（爆炸冲击、攻击附魔、模组推力）；</li>
 *   <li><b>摩擦丢弃</b>：只对不可信栈拦截（原版载具/滑行流程的可信写入放行）。</li>
 * </ul>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityLivingEnvWardMixin {

    @Inject(method = "knockback", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardKnockback(double strength, double x, double z, CallbackInfo ci) {
        if (!InfinityWard.ENV_WARD) {
            return;
        }
        if (LifecycleWard.isProtectedLiving((Entity) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "setDiscardFriction", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardDiscardFriction(boolean discard, CallbackInfo ci) {
        if (!InfinityWard.ENV_WARD || !discard) {
            return;
        }
        if (LifecycleWard.isProtectedLiving((Entity) (Object) this)
                && StackWard.isUntrustedStack()) {
            ci.cancel();
        }
    }
}
