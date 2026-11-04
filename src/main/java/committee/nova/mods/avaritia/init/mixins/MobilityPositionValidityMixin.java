package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.mobility.MobilityWard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 机动守卫 B0：非法坐标写入拦截（永恒之爱移植）。
 *
 * <p>把受保护玩家写到非有限 / 出世界边界 / Y 越界位置的 {@code setPos} 与
 * {@code setPosRaw} 原地拒绝。与 B1（写回上一 tick 坐标）互补：
 * B1 拦「钉在原地」，B0 拦「扔进虚空」。</p>
 */
@Mixin(Entity.class)
public abstract class MobilityPositionValidityMixin {

    @Inject(method = "setPos(DDD)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockInvalidSetPos(double x, double y, double z, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer player
                && MobilityWard.shouldBlockInvalidPosition(player, x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "setPosRaw", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockInvalidSetPosRaw(double x, double y, double z, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer player
                && MobilityWard.shouldBlockInvalidPosition(player, x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "setPos(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockInvalidSetPosVec(Vec3 pos, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer player && pos != null
                && MobilityWard.shouldBlockInvalidPosition(player, pos.x, pos.y, pos.z)) {
            ci.cancel();
        }
    }
}
