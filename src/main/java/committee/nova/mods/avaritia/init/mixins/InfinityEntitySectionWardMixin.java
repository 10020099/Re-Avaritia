package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.LifecycleWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 存储层移除拦截（五）：{@code EntitySection.remove}。
 */
@Mixin(EntitySection.class)
public abstract class InfinityEntitySectionWardMixin {

    @Inject(method = "remove(Lnet/minecraft/world/level/entity/EntityAccess;)Z",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$wardRemove(EntityAccess access, CallbackInfoReturnable<Boolean> cir) {
        if (access instanceof LivingEntity living
                && LifecycleWard.shouldBlockRemoval((Entity) living, living.getRemovalReason())) {
            cir.setReturnValue(false);
        }
    }
}
