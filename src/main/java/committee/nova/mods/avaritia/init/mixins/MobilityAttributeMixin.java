package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.mobility.MobilityWard;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 机动守卫 B3：移速归零修正的当场拒绝。
 *
 * <p>只拒绝「受保护玩家 + 移速 + ADDITION 负值 + 结算后总值 ≤0」的临时修正；
 * 缓慢药水（MULTIPLY_TOTAL）、重甲减移速（总值为正）、其它属性一律放行。</p>
 */
@Mixin(AttributeInstance.class)
public abstract class MobilityAttributeMixin {

    @Inject(method = "addTransientModifier", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockSpeedZero(AttributeModifier modifier, CallbackInfo ci) {
        if (MobilityWard.shouldBlockModifier((AttributeInstance) (Object) this, modifier)) {
            ci.cancel();
        }
    }
}
