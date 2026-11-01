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
 * 机动守卫 B4/B5：位置校验基准同步 + 模拟移动后位置对正（治「moved wrongly 死循环」）。
 *
 * <h2>它治的是什么</h2>
 * <p>{@code handleMovePlayer} 的校验链：</p>
 * <pre>
 * delta = 包坐标 - lastGood;
 * player.move(delta);                 // 服务端模拟移动（受碰撞限制）
 * 偏差 = 包坐标 - player.getX();
 * if (偏差² > 0.0625) 打 "moved wrongly!"
 * // 若玩家没卡在方块里 → 走 teleport 分支（强制同步客户端）
 * // ★ 而 teleport 分支不更新 lastGood → 一次误判即进入每 tick 纠正的永久循环
 * </pre>
 *
 * <p><b>B5（根因修复）</b>：模拟移动之后，把受保护玩家的位置对正到包坐标——
 * 服务端的碰撞副作用（踩压力板、落地判定）照常发生，但位置差异归零，
 * 偏差判定永远不会触发，也就不会有 teleport 循环。语义 = 无尽套玩家的
 * 「位置以客户端为准」（本来就不依赖服务端位置校验）。</p>
 *
 * <p><b>B4（兜底）</b>：包处理完后同步 {@code lastGood}，即使其它路径改了位置也不会
 * 让基准长期漂移。</p>
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class MobilityMoveCheckMixin {

    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("Avaritia/Mobility");

    private static volatile boolean b5Reported;

    @Shadow
    public ServerPlayer player;

    @Shadow
    private double lastGoodX;

    @Shadow
    private double lastGoodY;

    @Shadow
    private double lastGoodZ;

    /** B5：模拟移动后把位置对正到包坐标（handleMovePlayer 内唯一一处 player.move）。 */
    @Inject(method = "handleMovePlayer",
            at = @At(value = "INVOKE", shift = At.Shift.AFTER,
                    target = "Lnet/minecraft/world/entity/Entity;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"))
    private void avaritia$alignToPacket(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        try {
            if (!MobilityWard.isProtectedPlayer(this.player)) {
                return;
            }
            // 无位置字段的包（仅转向）用当前值兜底
            double tx = packet.getX(this.player.getX());
            double ty = packet.getY(this.player.getY());
            double tz = packet.getZ(this.player.getZ());
            if (!b5Reported) {
                b5Reported = true;
                LOGGER.info("[avaritia] 机动守卫 B5 已触发：位置对正（模拟移动偏差 dx={} dy={} dz={}）",
                        tx - this.player.getX(), ty - this.player.getY(), tz - this.player.getZ());
            }
            this.player.absMoveTo(tx, ty, tz,
                    packet.getYRot(this.player.getYRot()), packet.getXRot(this.player.getXRot()));
        } catch (Throwable ignored) {
            // 对正失败不影响移动包处理
        }
    }

    /** B4：包处理完后同步位置校验基准。 */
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
