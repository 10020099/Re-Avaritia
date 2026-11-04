package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import committee.nova.mods.avaritia.ward.StackWard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 服务端重生流程硬拦截（移植自永恒之爱 PlayerListMixin）。
 *
 * <p>{@code PlayerList.respawn} 会把旧实体移除、造新实体、传送出生点——
 * 对手强制你走重生流程时，穿的就是这条路。对受保护玩家：
 * 调用栈来自第三方模组时直接 {@code setReturnValue(原实体)}，重生根本不发生；
 * 原版流程（玩家点重生按钮、{@code /respawn} 类命令）调用栈可信，照常放行。</p>
 *
 * <p>与既有 {@code InfinityRespawnGuardMixin}（网络包层「放行但纠偏」）互补：
 * 这里拦的是模组直接调用 API 的路径。</p>
 */
@Mixin(PlayerList.class)
public abstract class InfinityPlayerListRespawnMixin {

    @Inject(method = "respawn", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockModRespawn(ServerPlayer player, boolean keepEverything,
                                          CallbackInfoReturnable<ServerPlayer> cir) {
        if (!InfinityWard.RESPAWN_BLOCK_WARD) {
            return;
        }
        if (player == null || !InfinityWard.hasFullSet(player)) {
            return;
        }
        if (StackWard.isUntrustedStack()) {
            cir.setReturnValue(player);
        }
    }
}
