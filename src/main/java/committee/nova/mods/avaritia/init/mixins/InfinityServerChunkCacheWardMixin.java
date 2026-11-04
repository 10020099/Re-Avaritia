package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.LifecycleWard;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 存储层移除拦截（二）：{@code ServerChunkCache.removeEntity}。
 */
@Mixin(ServerChunkCache.class)
public abstract class InfinityServerChunkCacheWardMixin {

    @Inject(method = "removeEntity(Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$wardRemoveEntity(Entity entity, CallbackInfo ci) {
        if (entity instanceof LivingEntity
                && LifecycleWard.shouldBlockRemoval(entity, entity.getRemovalReason())) {
            ci.cancel();
        }
    }
}
