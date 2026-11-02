package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 视角守卫 A3（客户端）：相机偏离校正 —— 对应开关「防锁定增强」，默认关。
 *
 * <p>对付"不改朝向字段、只改相机/视角读取"的实现：相机朝向与玩家真实朝向偏离
 * 超过 25° 且连续 5 帧成立 → 用玩家朝向覆盖相机。</p>
 */
@Mixin(Camera.class)
public abstract class AimCameraMixin {

    @Inject(method = "setup", at = @At("TAIL"))
    private void avaritia$correctCamera(BlockGetter level, Entity entity, boolean detached,
                                        boolean thirdPerson, float partialTick, CallbackInfo ci) {
        AimCameraWard.correct((Camera) (Object) this, entity, partialTick);
    }
}
