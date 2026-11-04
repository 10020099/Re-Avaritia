package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.LifecycleWard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 存储层移除拦截（三）：{@code ServerLevel.removePlayerImmediately}。
 *
 * <p>原版重生流程用非销毁原因走这里（可信栈，放行）；模组强制移除（不可信栈）拦。</p>
 */
@Mixin(ServerLevel.class)
public abstract class InfinityServerLevelWardMixin {

    @Inject(method = "removePlayerImmediately", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardRemovePlayer(ServerPlayer player, Entity.RemovalReason reason,
                                           CallbackInfo ci) {
        if (LifecycleWard.shouldBlockRemoval(player, reason)) {
            ci.cancel();
        }
    }
}
