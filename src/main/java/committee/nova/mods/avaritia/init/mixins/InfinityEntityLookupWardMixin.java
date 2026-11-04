package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.LifecycleWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 存储层移除拦截（四）：{@code EntityLookup.remove}。
 */
@Mixin(EntityLookup.class)
public abstract class InfinityEntityLookupWardMixin {

    @Inject(method = "remove(Lnet/minecraft/world/level/entity/EntityAccess;)V",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$wardRemove(EntityAccess access, CallbackInfo ci) {
        if (access instanceof LivingEntity living
                && LifecycleWard.shouldBlockRemoval((Entity) living, living.getRemovalReason())) {
            ci.cancel();
        }
    }
}
