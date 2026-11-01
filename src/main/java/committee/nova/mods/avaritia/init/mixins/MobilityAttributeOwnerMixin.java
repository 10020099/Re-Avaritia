package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.mobility.MobilityWard;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 机动守卫 B3 的所有者登记：{@code AttributeMap} 本身不持有实体引用
 * （只有 attributes / dirtyAttributes / supplier 三个字段），所以实体构造完成后
 * 由 {@link LivingEntity} 构造尾部把自己的全部 {@code AttributeInstance} 登记给守卫。
 */
@Mixin(LivingEntity.class)
public abstract class MobilityAttributeOwnerMixin {

    @Inject(method = "<init>", at = @At("TAIL"))
    private void avaritia$registerAttributes(CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        try {
            AttributeMap map = self.getAttributes();
            if (map instanceof MobilityAttributeMapAccessor accessor) {
                MobilityWard.registerAttributes(accessor.avaritia$attributes().values(), self);
            }
        } catch (Throwable ignored) {
            // 登记失败绝不能影响实体构造
        }
    }
}
