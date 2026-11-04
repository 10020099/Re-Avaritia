package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.ErasureWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 客户端移除拦截：{@code ClientLevel.removeEntity}。
 *
 * <p>对手在客户端语义下把玩家「移除」时，走的就是这里（或其改写后的等价入口）。
 * 对受保护的本地玩家，服务端没下发移除（{@code ErasureWard} 服务端已拦），
 * 一切本地移除调用一律取消。维度切换等正常流程由服务端包驱动，
 * 此时实体已不在本维度 / 已被替换，判定自然不成立。</p>
 */
@Mixin(ClientLevel.class)
public abstract class InfinityClientLevelWardMixin {

    @Inject(method = "removeEntity(ILnet/minecraft/world/entity/Entity$RemovalReason;)V",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$wardRemoveEntity(int entityId, Entity.RemovalReason reason, CallbackInfo ci) {
        if (!InfinityWard.ERASURE_WARD) {
            return;
        }
        Entity entity = ((ClientLevel) (Object) this).getEntity(entityId);
        if (entity == Minecraft.getInstance().player
                && entity != null
                && ErasureWard.shouldWardRemoval(entity, reason, "client-level.removeEntity")) {
            ci.cancel();
        }
    }
}
