package committee.nova.mods.avaritia.ward.aim;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * 视角守卫的<b>客户端专用</b>部分：相机偏离校正（A3）+ 画面骚扰抑制（A4/A5/A6）。
 *
 * <p>本类引用 {@code Camera}/{@code Minecraft}，只能由客户端 mixin 调用；
 * 双端判定全部在 {@link AimWard}。</p>
 *
 * <h2>A4/A5 画面抖动</h2>
 * <p>{@code GameRenderer.bobHurt}（受伤镜头抖动）与 {@code bobView}（走路视野摆动）
 * 是<b>渲染层每帧计算</b>的，与药水效果无关——清 buff 清不掉，这里直接对受保护玩家跳过。</p>
 *
 * <h2>A6 FOV 突变</h2>
 * <p>只钳制<b>极端值</b>：返回值偏离玩家设定值超过 ±50% 时拉回设定值；
 * 冲刺/水下/药水造成的平滑变化照常保留。</p>
 */
public final class AimCameraWard {

    private AimCameraWard() {
    }

    // ---------------------------------------------------------------- A3 相机偏离

    private static final float MAX_DEVIATION = 25.0F;
    private static final int CONFIRM_FRAMES = 5;
    private static int deviationFrames;

    /** A3：相机朝向与玩家真实朝向偏离过大且持续时，用玩家朝向覆盖相机。 */
    public static void correct(Camera camera, Entity entity, float partialTick) {
        if (!AimWard.AIM_CAMERA || !(entity instanceof Player player) || !AimWard.isProtectedPlayer(player)) {
            deviationFrames = 0;
            return;
        }
        float targetYaw = player.getYRot();
        float targetPitch = player.getXRot();
        float dYaw = Math.abs(Mth.wrapDegrees(camera.getYRot() - targetYaw));
        float dPitch = Math.abs(camera.getXRot() - targetPitch);
        if (dYaw > MAX_DEVIATION || dPitch > MAX_DEVIATION) {
            if (++deviationFrames >= CONFIRM_FRAMES) {
                // Camera.setRotation 是 protected，走 @Invoker 桥接（它同时更新旋转矩阵）
                ((committee.nova.mods.avaritia.init.mixins.CameraRotationInvoker) camera)
                        .avaritia$setRotation(targetYaw, targetPitch);
                deviationFrames = 0;
            }
        } else {
            deviationFrames = 0;
        }
    }

    // ---------------------------------------------------------------- A4/A5 画面抖动

    /** A4/A5：是否抑制镜头抖动 / 视野摆动（防视角锁定开关内，默认开）。 */
    public static boolean shouldSuppressScreenShake(Player player) {
        return AimWard.AIM && player != null && !player.isDeadOrDying() && AimWard.isProtectedPlayer(player);
    }

    // ---------------------------------------------------------------- A6 FOV

    /**
     * A6：钳制极端 FOV。
     *
     * @return null 表示不修改；否则为要写回的 FOV
     */
    public static Double clampFov(Minecraft minecraft, double fov) {
        if (!AimWard.AIM || minecraft == null || minecraft.player == null) {
            return null;
        }
        if (minecraft.player.isDeadOrDying() || !AimWard.isProtectedPlayer(minecraft.player)) {
            return null;
        }
        int base = minecraft.options.fov().get();
        if (base <= 0) {
            return null;
        }
        double lower = base * 0.5D;
        double upper = base * 1.5D;
        if (fov < lower || fov > upper) {
            return (double) base;
        }
        return null;
    }
}
