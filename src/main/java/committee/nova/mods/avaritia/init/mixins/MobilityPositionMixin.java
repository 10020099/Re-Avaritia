package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.mobility.MobilityWard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 机动守卫 B1：位置钉住拦截。
 *
 * <p>把受保护玩家「写回上一 tick 坐标」的 {@link Entity#setPos} 原地拒绝。
 * 玩家正常移动与服务器纠正都不经过 setPos（走 {@code absMoveTo}，字节码核实过），
 * 因此该判据在 vanilla 语义里只有"钉住实体"一种含义。</p>
 */
@Mixin(Entity.class)
public abstract class MobilityPositionMixin {

    @Inject(method = "setPos(DDD)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockPullback(double x, double y, double z, CallbackInfo ci) {
        if (!((Object) this instanceof ServerPlayer player)) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (MobilityWard.shouldBlockPullback(player, x, y, z,
                self.xo, self.yo, self.zo,
                self.getX(), self.getY(), self.getZ())) {
            ci.cancel();
        }
    }
}
