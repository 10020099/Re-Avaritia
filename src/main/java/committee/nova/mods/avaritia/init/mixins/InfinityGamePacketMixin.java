package committee.nova.mods.avaritia.init.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import committee.nova.mods.avaritia.ward.KickWard;
import committee.nova.mods.avaritia.ward.PlayerLogoutContext;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundDisconnectPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 防踢主闸：拦 {@code ServerGamePacketListenerImpl} 上的三条路径。
 *
 * <p>这是踢人最集中的地方——`/kick`、`/ban`、心跳超时、服务器关停、以及绝大多数模组的
 * 踢人实现，最终都会走到这里的 {@code disconnect(Component)}。</p>
 *
 * <p>另外两条：</p>
 * <ul>
 *   <li>{@code send(Packet)} 里拦 {@link ClientboundDisconnectPacket}——
 *       有些模组不发 disconnect 而直接塞断开包，客户端收到就掉线；</li>
 *   <li>{@code onDisconnect(Component)} 只用来<b>放行主动退出</b>，
 *       在这里打标记，随后 {@code PlayerList.remove} 放行。</li>
 * </ul>
 *
 * <p><b>描述符必须写全</b>：{@code send} 有两个重载（带/不带 {@code PacketSendListener}），
 * 只写方法名会挑错重载并抛出 {@code Invalid descriptor} → 启动 FATAL。</p>
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class InfinityGamePacketMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(method = "disconnect", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockKick(Component reason, CallbackInfo ci) {
        String text = reason == null ? "<null>" : reason.getString();
        if (KickWard.shouldBlock(this.player, text)) {
            ci.cancel();
        }
    }

    @Inject(
            method = "send(Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void avaritia$blockDisconnectPacket(Packet<?> packet, CallbackInfo ci) {
        if (packet instanceof ClientboundDisconnectPacket
                && KickWard.shouldBlock(this.player, "ClientboundDisconnectPacket")) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "onDisconnect", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;remove(Lnet/minecraft/server/level/ServerPlayer;)V"),
            require = 1, allow = 1)
    private void avaritia$logoutPlayerList(PlayerList list, ServerPlayer target, Operation<Void> original) {
        if (target != this.player) {
            original.call(list, target);
            return;
        }
        PlayerLogoutContext.removeDisconnectedPlayer(list, target, () -> original.call(list, target));
    }

    @Inject(method = "onDisconnect", at = @At("HEAD"))
    private void avaritia$markExiting(Component reason, CallbackInfo ci) {
        // 主动退出会走这里，打标后让 PlayerList.remove 放行
        KickWard.markExiting(this.player);
    }
}
