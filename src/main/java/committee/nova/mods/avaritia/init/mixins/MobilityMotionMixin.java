package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.mobility.MobilityWard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 机动守卫 B2：钉住性回拉顺手清速度时的跟随拦截。
 *
 * <p>只拦「同一调用栈里刚被 B1 拦过回拉」的玩家写入的零向量；撞墙、落地、入水等
 * 合法置零不经过 B1 标记，不受影响。</p>
 */
@Mixin(Entity.class)
public abstract class MobilityMotionMixin {

    @Inject(method = "setDeltaMovement(DDD)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockZeroMotion(double x, double y, double z, CallbackInfo ci) {
        if (!((Object) this instanceof ServerPlayer player)) {
            return;
        }
        if (MobilityWard.shouldBlockZeroMotion(player, x, y, z)) {
            ci.cancel();
        }
    }
}
