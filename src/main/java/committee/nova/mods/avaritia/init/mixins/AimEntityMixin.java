package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimSourceWard;
import committee.nova.mods.avaritia.ward.aim.AimWard;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 视角守卫 A1/A2/A7：玩家朝向写守卫。
 *
 * <p><b>服务端</b>（A2）：走 {@link AimWard#shouldBlockRotation} —— 连续 3 次同一朝向
 * = 锁定指纹 → 拒绝（不改判据，保持既有语义）。</p>
 *
 * <p><b>客户端</b>（A1 + A7）：客户端上「连续同值」判据抓不住"拖着玩家慢慢转"的实现
 * （每次写入值都不同），所以客户端改用 {@link AimSourceWard#shouldBlockClientRotation}
 * 的<b>写入源判定</b>——只在 MouseHandler.turnPlayer → Entity.turn 鼠标链上的写入放行，
 * 事件总线里的硬写（venominus TheBloodbathCameraEvent 式）直接拒绝。</p>
 *
 * <p>只拦 {@code Player}；怪物/NPC 的 AI 转向不受影响。</p>
 */
@Mixin(Entity.class)
public abstract class AimEntityMixin {

    /**
     * 客户端判定入口：按源放行/拒绝，放行时记录「最后被认可的朝向」。
     *
     * @return true = 拒绝本次写入
     */
    private static boolean avaritia$decideClient(Entity self, float yaw, float pitch) {
        Minecraft minecraft = Minecraft.getInstance();
        long gameTime = minecraft != null && minecraft.level != null
                ? minecraft.level.getGameTime() : 0L;
        boolean blockYaw = AimSourceWard.shouldBlockClientRotation(self, true, gameTime);
        boolean blockPitch = AimSourceWard.shouldBlockClientRotation(self, false, gameTime);
        if (!blockYaw && !blockPitch) {
            // 放行：记录认可值（供 tick 对账恢复旧值字段）
            AimSourceWard.recordTrusted(self, yaw, pitch);
        }
        return blockYaw || blockPitch;
    }

    private boolean avaritia$isClientPlayer(float yaw, float pitch) {
        Entity self = (Entity) (Object) this;
        if (!(self instanceof net.minecraft.world.entity.player.Player)) {
            return false;
        }
        if (!self.level().isClientSide()) {
            return false;
        }
        return avaritia$decideClient(self, yaw, pitch);
    }

    @Inject(method = "setYRot(F)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardYaw(float yaw, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self instanceof net.minecraft.world.entity.player.Player
                && self.level() != null && self.level().isClientSide()) {
            if (avaritia$isClientPlayer(yaw, self.getXRot())) {
                ci.cancel();
            }
            return;
        }
        if (AimWard.shouldBlockRotation(self, yaw, true)) {
            ci.cancel();
        }
    }

    @Inject(method = "setXRot(F)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardPitch(float pitch, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self instanceof net.minecraft.world.entity.player.Player
                && self.level() != null && self.level().isClientSide()) {
            if (avaritia$isClientPlayer(self.getYRot(), pitch)) {
                ci.cancel();
            }
            return;
        }
        if (AimWard.shouldBlockRotation(self, pitch, false)) {
            ci.cancel();
        }
    }

    @Inject(method = "setRot(FF)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardRot(float yaw, float pitch, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self instanceof net.minecraft.world.entity.player.Player
                && self.level() != null && self.level().isClientSide()) {
            if (avaritia$isClientPlayer(yaw, pitch)) {
                ci.cancel();
            }
            return;
        }
        // setRot 一次写两个值：任一方向判定为锁定即拒绝整次写入（服务端沿用旧判据）
        if (AimWard.shouldBlockRotation(self, yaw, true)
                || AimWard.shouldBlockRotation(self, pitch, false)) {
            ci.cancel();
        }
    }
}
