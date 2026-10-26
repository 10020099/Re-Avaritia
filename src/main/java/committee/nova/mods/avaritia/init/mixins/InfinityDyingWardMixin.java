package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 死亡态判定守卫：让佩戴者<b>永远不被认为处于死亡过程中</b>。
 *
 * <h3>为什么需要它</h3>
 * <p>1.20.1 里 {@code isDeadOrDying()} 就是 {@code getHealth() <= 0 || dead}。
 * 而 {@code LivingEntity.tick()} 里有：</p>
 * <pre>
 * if (isDeadOrDying()) tickDeath();
 * </pre>
 * <p>{@code tickDeath()} 每 tick 累加 {@code deathTime}，到 20 就 {@code remove(KILLED)}。
 * 于是只要有一帧读到 0 血（哪怕服务端下一 tick 就修好了），客户端就会
 * 「删掉自己 → 下一批包又加回来」地闪，0.5 秒一轮。</p>
 *
 * <h3>为什么双端都拦</h3>
 * <p>服务端也要拦：{@code tickDeath} 在服务端同样会把实体移到「正在死」的流程里，
 * 后续 {@code remove(KILLED)} 虽然能被清除层挡住，但每 tick 都在重试，白白刷日志与开销。</p>
 *
 * <p>拦下之后血量由 {@code HealthWard.floor} 每 tick 回补，因此不会卡在 0 血。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityDyingWardMixin {

    @Inject(method = "isDeadOrDying", at = @At("HEAD"), cancellable = true)
    private void avaritia$neverDying(CallbackInfoReturnable<Boolean> cir) {
        if (!InfinityWard.DYING_WARD) {
            return;
        }
        if (InfinityWard.hasFullSet((LivingEntity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
