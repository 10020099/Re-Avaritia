package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.hold.ClickContext;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 玩家点击窗口：给 {@code AbstractContainerMenu.clicked} 套上深度计数。
 *
 * <p>这是服务端处理玩家手工操作容器的唯一入口（客户端预测同路径）。窗口内的
 * 物品写入一律视为玩家亲手操作，{@link committee.nova.mods.avaritia.ward.hold.HoldWard}
 * 会放行；窗口外才可能是收缴。</p>
 */
@Mixin(AbstractContainerMenu.class)
public abstract class HoldClickContextMixin {

    @Inject(method = "clicked", at = @At("HEAD"))
    private void avaritia$pushClick(int slotId, int button, ClickType clickType,
                                    Player player, CallbackInfo ci) {
        ClickContext.push();
    }

    @Inject(method = "clicked", at = @At("RETURN"))
    private void avaritia$popClick(int slotId, int button, ClickType clickType,
                                   Player player, CallbackInfo ci) {
        ClickContext.pop();
    }
}
