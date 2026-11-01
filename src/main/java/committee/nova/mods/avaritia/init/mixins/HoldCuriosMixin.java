package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.hold.HoldWard;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 饰品栏写守卫（Curios 软依赖）。
 *
 * <p>{@code DynamicStackHandler.setStackInSlot} 是 Curios 饰品槽的<b>唯一</b>写入口
 * （RevelationFix 4.8 收缴饰品走的就是它）。判定同背包侧：
 * 旧值受保护 + 新值 EMPTY + 非玩家点击 → 拒绝。</p>
 *
 * <p>{@code @Pseudo} + {@code require = 0}：Curios 缺席时 mixin 静默跳过（Re 现有
 * 第三方目标的既有做法）。</p>
 */
@Pseudo
@Mixin(targets = "top.theillusivec4.curios.common.inventory.DynamicStackHandler", remap = false)
public abstract class HoldCuriosMixin {

    @Inject(method = "setStackInSlot", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void avaritia$guardSetStack(int slot, ItemStack stack, CallbackInfo ci) {
        try {
            ItemStack old = ((top.theillusivec4.curios.api.type.inventory.IDynamicStackHandler) (Object) this)
                    .getStackInSlot(slot);
            if (HoldWard.shouldBlockCurio(old, stack)) {
                ci.cancel();
            }
        } catch (Throwable ignored) {
            // Curios 内部结构变化时静默降级，绝不因守卫异常影响饰品系统
        }
    }
}
