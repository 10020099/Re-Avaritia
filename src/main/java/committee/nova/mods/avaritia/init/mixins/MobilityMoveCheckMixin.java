package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.mobility.MobilityWard;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 机动守卫 B4：位置校验基准同步（治「moved wrongly 死亡循环」）。
 *
 * <h2>它治的是什么</h2>
 * <p>{@code handleMovePlayer} 的校验链：</p>
 * <pre>
 * delta = 包坐标 - lastGood;
 * player.move(delta);                 // 服务端模拟
 * 偏差 = 包坐标 - player.getX();
 * if (偏差² > 0.0625) 打 "moved wrongly!"
 * // 若玩家没卡在方块里 → 走 teleport 分支（强制同步客户端）
 * // ★ 而 teleport 分支不更新 lastGood
 * </pre>
 * <p>一旦因任何原因（服务端 travel 比客户端慢、跳跃瞬间、疾跑累积偏差）触发一次
 * {@code moved wrongly} 且走了 teleport 分支，{@code lastGood} 就停留在旧值，
 * 下一 tick 基准照旧偏 → 继续判定错误 → <b>每 tick 纠正一次，表现为"一动一卡"</b>。</p>
 *
 * <h2>修法</h2>
 * <p>对受保护玩家，每个移动包处理完后把 {@code lastGood} 同步为玩家实际位置——
 * 即<b>位置基准以客户端为准</b>。这与无尽套"玩家位置自身权威"的既有语义一致
 * （无尽套玩家不靠服务端位置校验防作弊）。</p>
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class MobilityMoveCheckMixin {

    @Shadow
    public ServerPlayer player;

    @Shadow
    private double lastGoodX;

    @Shadow
    private double lastGoodY;

    @Shadow
    private double lastGoodZ;

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void avaritia$syncMovementBaseline(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        try {
            if (MobilityWard.isProtectedPlayer(this.player)) {
                this.lastGoodX = this.player.getX();
                this.lastGoodY = this.player.getY();
                this.lastGoodZ = this.player.getZ();
            }
        } catch (Throwable ignored) {
            // 基准同步失败绝不影响移动包处理
        }
    }
}
