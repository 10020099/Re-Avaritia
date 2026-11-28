package committee.nova.mods.avaritia.init.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import committee.nova.mods.avaritia.ward.EntitySectionMoveContext;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 服务端和客户端的正常区段迁移都必须先移出旧区段，防止范围查询重复返回同一实体。
 * 仅包住 onMove 中该次调用，不放行 onRemove 或其它来源的区段移除。
 */
@Mixin(targets = {
        "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback",
        "net.minecraft.world.level.entity.TransientEntitySectionManager$Callback"
})
public abstract class InfinityEntitySectionMoveMixin {

    @WrapOperation(method = "onMove", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/entity/EntitySection;remove(Lnet/minecraft/world/level/entity/EntityAccess;)Z"),
            require = 1, allow = 1)
    private boolean avaritia$moveBetweenSections(EntitySection<?> section, EntityAccess entity,
                                                  Operation<Boolean> original) {
        return EntitySectionMoveContext.removeForMove(section, entity,
                () -> original.call(section, entity));
    }
}
