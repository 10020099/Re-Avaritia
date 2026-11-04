package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.LifecycleWard;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 存储层移除拦截（一）：{@code ChunkMap.removeEntity}。
 *
 * <p>实体追踪器的摘除点。命中即拦（判定含生命周期窗口与不可信栈，见
 * {@link LifecycleWard#shouldBlockRemoval}）。</p>
 */
@Mixin(ChunkMap.class)
public abstract class InfinityChunkMapWardMixin {

    @Inject(method = "removeEntity(Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$wardRemoveEntity(Entity entity, CallbackInfo ci) {
        if (entity instanceof LivingEntity
                && LifecycleWard.shouldBlockRemoval(entity, entity.getRemovalReason())) {
            ci.cancel();
        }
    }
}
