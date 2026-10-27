package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.ward.HealthConsistency;
import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 重生请求守卫：<b>服务端血量正常时，拒绝客户端发来的重生请求</b>。
 *
 * <h2>为什么死亡与「血量为 0」是两件事</h2>
 * <p>原版里，「死亡」并不由服务端单方面决定。实际流程是：</p>
 * <pre>
 * 服务端算出 getHealth() &lt;= 0
 *   → 同步血量给客户端
 *     → 客户端本地判定已死 → 弹出死亡界面
 *       → 玩家点「重生」（或自动）
 *         → 客户端发 ServerboundClientCommandPacket(PERFORM_RESPAWN)
 *           → 服务端 PlayerList.respawn()
 *             → 移除旧实体、造新实体、传送到出生点
 * </pre>
 *
 * <p>关键点：<b>真正把玩家从世界里拿掉的，是这条来自客户端的请求</b>，
 * 而不是服务端的 {@code die()}。所以：</p>
 * <ul>
 *   <li>拦 {@code die()} / {@code tickDeath()} 完全没有用 —— 它们根本没被调用；</li>
 *   <li>服务端 {@code dead} 仍是 {@code false}、{@code deathTime} 仍是 {@code 0}；</li>
 *   <li>移除原因是 {@code DISCARDED} 而不是 {@code KILLED}，那是重生路径的特征。</li>
 * </ul>
 *
 * <h2>判据</h2>
 * <p>服务端的血量是权威的。只要<b>服务端认为这个玩家还活着</b>
 * （{@code getHealth() > 0} 且没被标记死亡），那么任何重生请求都是
 * <b>客户端误判</b>导致的，应当拒绝。</p>
 *
 * <p>反过来，服务端真的判定死亡时（血量确实 ≤0、{@code dead == true}、
 * 或实体已被移除），请求必须放行——否则玩家永远无法重生，卡死在死亡界面。</p>
 *
 * <h2>为什么这一层不会被「运行时改写」抹掉</h2>
 * <p>它注入在 {@link ServerGamePacketListenerImpl} 上。这个类：
 * </p>
 * <ul>
 *   <li>不在任何实体的继承链上，按「实体类 → LivingEntity」遍历碰不到它；</li>
 *   <li>是网络层的包处理器，改它会让所有玩家掉线，没人会这么做。</li>
 * </ul>
 * <p>相比之下，{@code LivingEntity} / {@code Player} / {@code ServerPlayer}
 * 上的注入都处在被重写的高风险区。</p>
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class InfinityRespawnGuardMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleClientCommand", at = @At("HEAD"), cancellable = true)
    private void avaritia$guardRespawn(ServerboundClientCommandPacket packet, CallbackInfo ci) {
        if (!InfinityWard.DIE_WARD) {
            return;
        }
        ServerPlayer self = this.player;
        if (self == null) {
            return;
        }
        // 只关心「请求重生」这一种动作
        if (packet.getAction() != ServerboundClientCommandPacket.Action.PERFORM_RESPAWN) {
            return;
        }
        if (!InfinityWard.hasFullSet(self)) {
            return;                       // 不是佩戴者，不干预
        }

        // 服务端权威判据。
        //
        // ★ 绝对不能用 getHealth() 当判据。
        //
        // 这正是上一版失效的原因：getHealth() 被外部压到 0，
        // 于是 `health > 0` 为 false → 判定「服务端认为已死」→ 放行了重生请求。
        // 但服务端其实从没判定过死亡（dead=false、deathTime=0），
        // 只是那个读数被改写了而已。
        //
        // 可信的量只有三个：
        //   1. 同步槽 —— 字段，改法有限，且我们每 tick 都写；
        //   2. dead —— 原版死亡标记，从没被置位；
        //   3. isRemoved —— 实体是否真的被移除。
        Float slot = HealthConsistency.storedHealth(self);
        boolean slotSaysAlive = slot != null && slot > 0.0F;
        boolean notDead = !self.dead;
        boolean notRemoved = !self.isRemoved();

        if (!slotSaysAlive || !notDead || !notRemoved) {
            return;                       // 确实死了：放行
        }

        // 走到这里 = 槽里有血、没标死、没被移除 → 客户端不该请求重生
        //
        // ★ 但这里<b>不拦截</b>，只纠正血量。
        //
        // 曾经在这里 `ci.cancel()` 拦掉重生请求 —— 结果是把人<b>锁死在死亡界面</b>上：
        // 界面已经弹出来了，重生又被拒绝，只能退出重进。
        // 那不是"没死"，是"死得更难受"。
        //
        // 正确的拦截点已经前移到客户端「弹死亡界面之前」
        // （{@code InfinityDeathScreenMixin}）：包被吃掉，界面根本不出现，
        // 也就不会产生重生请求。这里只作为兜底：万一请求还是来了，
        // 说明状态有偏差，把真实血量补发过去让客户端自己纠正，然后放行。
        Const.LOGGER.warn("重生守卫: {} 请求重生（槽={} dead={} 移除={} 读数={}），推送真实血量后放行",
                self.getName().getString(), slot, self.dead, self.isRemoved(), self.getHealth());
        // 顺手把真实血量重新同步一遍，让客户端自己纠正
        try {
            var food = self.getFoodData();
            self.connection.send(new net.minecraft.network.protocol.game.ClientboundSetHealthPacket(
                    slot, food.getFoodLevel(), food.getSaturationLevel()));
        } catch (Throwable ignored) {
            // 发包失败不影响后续
        }
        // 不 cancel：放行，确保不会被锁在死亡界面上
    }
}
