package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.HealthWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 读侧守卫：只在<b>客户端</b>把佩戴者的血量读数抬到 ≥1。
 *
 * <p>服务端刻意不拦。原因：如果服务端 {@code getHealth()} 永远返回 1，
 * 血量地板（{@link HealthWard#floor}）看到 1 就以为没事，再也不去修存储里被直写成 0 的值，
 * 客户端拿到的同步值仍是 0，画面里就是"假死"。判断要不要修必须看原始值。</p>
 *
 * <p>客户端拦截只影响渲染与本地预测，不参与任何权威判定，所以是安全的。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityHealthReadMixin {

    @Inject(method = "getHealth", at = @At("RETURN"), cancellable = true)
    private void avaritia$readFloor(CallbackInfoReturnable<Float> cir) {
        if (!InfinityWard.HEALTH_READ_WARD) {
            return;
        }
        if (cir.getReturnValue() > 0.0F) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        if (!self.level().isClientSide()) {
            return;
        }
        if (!InfinityWard.hasFullSet(self)) {
            return;
        }
        cir.setReturnValue(HealthWard.readFloor());
    }
}
