package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.hold.HoldWard;
import net.minecraft.core.NonNullList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 防缴械的<b>写出口封口</b>。
 *
 * <p>{@link NonNullList} 的修改面只有两个方法（1.20.1 字节码核实）：</p>
 * <pre>
 * set(int, E)   —— 委托 delegate.set   ★ RevelationFix 4.8 的 items.set(slot, EMPTY) 命中点
 * remove(int)   —— 委托 delegate.remove
 * clear()       —— defaultValue != null（Inventory 三表即 withSize）走 this.set(i, default)
 *                —— 否则 super.clear() → AbstractList 迭代 → this.remove(i)
 * </pre>
 * <p>{@code removeIf} / {@code iterator.remove} 全部回落到 {@code remove(int)}，
 * delegate 是 private final 无泄漏。因此守住这两个 HEAD，即封死背包三表的全部
 * 「减少」路径——不管收缴方走 API、字段直写还是反射。</p>
 *
 * <p>判定与放行规则全部在 {@link HoldWard#shouldBlockWrite}，本类只做转接。</p>
 */
@Mixin(NonNullList.class)
public abstract class HoldNonNullListMixin {

    @Inject(method = "set", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardSet(int index, Object value, CallbackInfoReturnable<Object> cir) {
        NonNullList<?> self = (NonNullList<?>) (Object) this;
        if (HoldWard.shouldBlockWrite(self, index, value, false)) {
            // 拒绝写入：返回「被替换的旧值」语义，槽位原样保留
            cir.setReturnValue(index >= 0 && index < self.size() ? self.get(index) : null);
        }
    }

    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardRemove(int index, CallbackInfoReturnable<Object> cir) {
        NonNullList<?> self = (NonNullList<?>) (Object) this;
        if (HoldWard.shouldBlockWrite(self, index, null, true)) {
            // 拒绝移除：表现成「移除了、但槽位没动」，调用方的清空循环不会因此死循环
            cir.setReturnValue(index >= 0 && index < self.size() ? self.get(index) : null);
        }
    }
}
