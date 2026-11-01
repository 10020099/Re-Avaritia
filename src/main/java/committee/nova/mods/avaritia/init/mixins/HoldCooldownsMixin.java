package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.hold.HoldWard;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemCooldowns;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 冷却掐断：受保护玩家（身上带 {@code avaritia:ward_protected} 物品）的
 * {@link ItemCooldowns} 写入一律拒绝——冷却对该玩家完全不存在。
 *
 * <p>收缴方收走物品时常顺手塞冷却（RevelationFix 的 70t）以"锁住"被缴物品。
 * 冷却的唯一写入口就是 {@code addCooldown}，源头掐断后，收缴即使仍在跑
 * （只有幽灵副本 / 诱饵这类残余），玩家侧也不会被冷却卡住。</p>
 *
 * <p>不区分客户端服务端：两端都会发生 {@code addCooldown}，判定保持一致，
 * 客户端不会显示服务端并不存在的冷却。</p>
 */
@Mixin(ItemCooldowns.class)
public abstract class HoldCooldownsMixin {

    @Inject(method = "addCooldown", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockCooldown(Item item, int ticks, CallbackInfo ci) {
        if (HoldWard.shouldBlockCooldown((ItemCooldowns) (Object) this)) {
            ci.cancel();
        }
    }
}
