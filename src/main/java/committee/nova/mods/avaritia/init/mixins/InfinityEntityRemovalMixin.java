package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.ErasureWard;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 实体清除防护 L1：在三个公开移除入口上取消。
 *
 * <p>{@code setRemoved} / {@code remove} / {@code discard} 是绝大多数"抹除实体"的必经之路。
 * 在这里取消，实体的 {@code removalReason} 与 {@code dead} 都不会被写，等于什么都没发生。</p>
 *
 * <p><b>风险提示</b>：这三条同时也是原版正常移除（换维度、退出、被清理）的路径。
 * 因此判定必须是「服务端 + 四件套穿齐的玩家」，且被拦下后由 {@code ErasureWard.maintain}
 * 每 tick 检查状态是否健康；如果玩家确实要离开世界（例如切维度），
 * 应通过配置 {@code InfinityWard.ERASURE_WARD = false} 关闭本层。</p>
 */
@Mixin(Entity.class)
public abstract class InfinityEntityRemovalMixin {

    @Inject(method = "setRemoved", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardSetRemoved(Entity.RemovalReason reason, CallbackInfo ci) {
        if (ErasureWard.shouldWardRemoval((Entity) (Object) this, reason, "setRemoved")) {
            ci.cancel();
        }
    }

    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardRemove(Entity.RemovalReason reason, CallbackInfo ci) {
        if (ErasureWard.shouldWardRemoval((Entity) (Object) this, reason, "remove")) {
            ci.cancel();
        }
    }

    @Inject(method = "discard", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardDiscard(CallbackInfo ci) {
        if (ErasureWard.shouldWardRemoval((Entity) (Object) this,
                Entity.RemovalReason.DISCARDED, "discard")) {
            ci.cancel();
        }
    }
}
