package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.hold.HoldWard;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 冷却所有者登记：Player 构造完成后把 {@code getCooldowns()} 登记给 {@link HoldWard}，
 * 供 {@code HoldCooldownsMixin} 反查「这份冷却表属于哪个玩家」。
 *
 * <p>{@code method = "<init>"} 会匹配 Player 的全部构造器（含 ServerPlayer 继承链的
 * super 调用），重复登记同一对象只是覆盖，无副作用。</p>
 */
@Mixin(Player.class)
public abstract class HoldCooldownOwnerMixin {

    @Inject(method = "<init>", at = @At("TAIL"))
    private void avaritia$registerCooldowns(CallbackInfo ci) {
        Player self = (Player) (Object) this;
        HoldWard.registerCooldowns(self.getCooldowns(), self);
    }
}
