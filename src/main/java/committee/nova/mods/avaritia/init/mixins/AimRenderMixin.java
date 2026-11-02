package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 视角守卫 A4/A5/A6（客户端）：画面骚扰抑制 —— 归入「防视角锁定」开关（默认开）。
 *
 * <ul>
 *   <li><b>A4</b> {@code bobHurt}：受伤时的镜头抖动；</li>
 *   <li><b>A5</b> {@code bobView}：走路时的视野摆动；</li>
 *   <li><b>A6</b> {@code getFov}：只钳制极端值（偏离玩家设定值 ±50% 以上），
 *       冲刺/水下的平滑变化保留。</li>
 * </ul>
 * <p>这三项都是渲染层每帧计算，与药水效果表无关——清 buff 清不掉，只能在这里拦。</p>
 */
@Mixin(GameRenderer.class)
public abstract class AimRenderMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
    private void avaritia$noHurtBob(PoseStack pose, float partialTick, CallbackInfo ci) {
        if (AimCameraWard.shouldSuppressScreenShake(this.minecraft.player)) {
            ci.cancel();
        }
    }

    @Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
    private void avaritia$noViewBob(PoseStack pose, float partialTick, CallbackInfo ci) {
        if (AimCameraWard.shouldSuppressScreenShake(this.minecraft.player)) {
            ci.cancel();
        }
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void avaritia$clampFov(Camera camera, float partialTick, boolean useFovSetting,
                                   CallbackInfoReturnable<Double> cir) {
        Double clamped = AimCameraWard.clampFov(this.minecraft, cir.getReturnValue());
        if (clamped != null) {
            cir.setReturnValue(clamped);
        }
    }
}
