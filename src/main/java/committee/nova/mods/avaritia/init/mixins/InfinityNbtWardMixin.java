package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import committee.nova.mods.avaritia.ward.StackWard;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * NBT 读取拦截（移植自永恒之爱 LivingEntityMixin.readAdditionalSaveData）。
 *
 * <p>模组可以构造一段恶意 NBT 喂给 {@code readAdditionalSaveData}，把实体读成
 * 「0 血 / 已死 / 错误维度」的状态（实体已经在世界里了，读档期放行逻辑不适用）。
 * 不可信栈的读取调用一律取消；原版读档（可信栈）不受影响。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityNbtWardMixin {

    @Inject(method = "readAdditionalSaveData", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardReadAdditional(CompoundTag tag, CallbackInfo ci) {
        if (!InfinityWard.NBT_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        // 读档期（tickCount == 0）放行：那是正常登录流程
        if (self instanceof LivingEntity living && living.tickCount <= 0) {
            return;
        }
        if (LifecycleWard.isProtectedLiving(self) && StackWard.isUntrustedStack()) {
            ci.cancel();
        }
    }
}
