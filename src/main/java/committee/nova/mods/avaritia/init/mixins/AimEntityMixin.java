package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimWard;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 视角守卫 A1/A2：玩家朝向写守卫。
 *
 * <p>不注入任何网络/输入类做白名单（那是启动卡死过的雷区）——判据是<b>行为</b>：
 * 连续 3 次写入同一朝向 = 锁定 → 拒绝；单次朝向变化（传送、重生、位置包、鼠标输入）
 * 一律放行。详见 {@link AimWard}。</p>
 *
 * <p>只拦 {@code Player}；怪物/NPC 的 AI 转向不受影响。</p>
 */
@Mixin(Entity.class)
public abstract class AimEntityMixin {

    @Inject(method = "setYRot(F)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardYaw(float yaw, CallbackInfo ci) {
        if (AimWard.shouldBlockRotation((Entity) (Object) this, yaw, true)) {
            ci.cancel();
        }
    }

    @Inject(method = "setXRot(F)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardPitch(float pitch, CallbackInfo ci) {
        if (AimWard.shouldBlockRotation((Entity) (Object) this, pitch, false)) {
            ci.cancel();
        }
    }

    @Inject(method = "setRot(FF)V", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardRot(float yaw, float pitch, CallbackInfo ci) {
        // setRot 一次写两个值：任一方向判定为锁定即拒绝整次写入
        if (AimWard.shouldBlockRotation((Entity) (Object) this, yaw, true)
                || AimWard.shouldBlockRotation((Entity) (Object) this, pitch, false)) {
            ci.cancel();
        }
    }
}
