package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.hold.GuardedStackList;
import committee.nova.mods.avaritia.ward.hold.HoldWard;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 防缴械：物品栏三表的<b>构造期替换 + 所有者登记</b>。
 *
 * <ul>
 *   <li>{@link Redirect}：把 {@code Inventory} 构造器里三次
 *       {@code NonNullList.withSize(...)} 的返回值换成 {@link GuardedStackList}——
 *       守卫直接长在列表的方法体里，<b>不依赖 NonNullList 自身的 mixin 是否生效</b>
 *       （核心类可能在 mixin 配置就绪前就已加载，这在 Forge 环境是真实风险）。</li>
 *   <li>{@link Inject} TAIL：把三表登记给 {@link HoldWard} 的所有者表，
 *       供 NonNullList mixin 那条防线反查玩家。</li>
 * </ul>
 */
@Mixin(Inventory.class)
public abstract class HoldInventoryMixin {

    /**
     * 构造期替换三表。
     *
     * <p>★ 必须是<b>实例方法</b>（不能 static）：Mixin 要求 {@code @Redirect} 的 handler
     * 修饰符与「注入位置所在的方法」一致，而 {@code Inventory.<init>} 是实例构造器。
     * 写成 static 会抛 {@code InvalidInjectionException}，且因配置 {@code required:false}
     * 被静默跳过——整个 mixin 类连带 TAIL 注入一起失效（踩过）。</p>
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    @Redirect(
            method = "<init>",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/core/NonNullList;withSize(ILjava/lang/Object;)Lnet/minecraft/core/NonNullList;"))
    private NonNullList<Object> avaritia$guardedLists(int size, Object defaultValue) {
        if (defaultValue instanceof ItemStack stack) {
            return (NonNullList) (NonNullList<?>) new GuardedStackList(size, stack);
        }
        return NonNullList.withSize(size, defaultValue);
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void avaritia$registerOwner(Player player, CallbackInfo ci) {
        Inventory self = (Inventory) (Object) this;
        HoldWard.registerInventory(self.items, player);
        HoldWard.registerInventory(self.armor, player);
        HoldWard.registerInventory(self.offhand, player);
    }
}
