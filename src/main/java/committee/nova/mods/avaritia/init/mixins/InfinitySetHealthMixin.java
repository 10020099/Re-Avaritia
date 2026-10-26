package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.HealthWard;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 守 {@code LivingEntity.setHealth(float)} 入口。
 *
 * <p>覆盖「绕过伤害管线直接调 setHealth」的一类处决链。只在新值 ≤0 时介入，
 * 正常伤害、治疗、回血完全不受影响，因此<b>不会覆盖已有的四个伤害事件处理器</b>。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinitySetHealthMixin {

    @Inject(method = "setHealth", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardSetHealth(float health, CallbackInfo ci) {
        if (HealthWard.shouldBlockSetHealth((LivingEntity) (Object) this, health)) {
            ci.cancel();
        }
    }
}
