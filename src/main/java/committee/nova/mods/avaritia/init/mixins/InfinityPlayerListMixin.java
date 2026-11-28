package committee.nova.mods.avaritia.init.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import committee.nova.mods.avaritia.ward.KickWard;
import committee.nova.mods.avaritia.ward.PlayerLogoutContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 防踢第二道：拦 {@code PlayerList.remove(ServerPlayer)}。
 *
 * <p>有些实现不走 {@code disconnect}，而是直接把玩家从玩家列表摘掉——连接会在之后超时断开，
 * 表现是「进度卡住几秒后掉线」，比直接踢更难排查。</p>
 *
 * <p>必须放行主动退出：玩家点"退出游戏"时 {@code onDisconnect} 会先触发，
 * {@link KickWard#markExiting} 打上标记，这里就放行。否则玩家退不出游戏。</p>
 */
@Mixin(PlayerList.class)
public abstract class InfinityPlayerListMixin {

    @WrapOperation(method = "remove(Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerLevel;removePlayerImmediately(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/entity/Entity$RemovalReason;)V"),
            require = 1, allow = 1)
    private void avaritia$logoutEntity(ServerLevel level, ServerPlayer player, Entity.RemovalReason reason,
                                       Operation<Void> original) {
        PlayerLogoutContext.removePlayerEntity(level, player, reason,
                () -> original.call(level, player, reason));
    }

    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockRemove(ServerPlayer player, CallbackInfo ci) {
        if (KickWard.shouldBlock(player, "PlayerList.remove")) {
            ci.cancel();
        }
    }
}
