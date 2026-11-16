package committee.nova.mods.avaritia.ward;

import net.minecraft.world.entity.LivingEntity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 击杀状态判定器 —— 超级攻击每一层前后都用它回答同一个问题：<b>这事算完了吗</b>。
 *
 * <h2>两档，不是布尔三态</h2>
 * <ul>
 *   <li>{@link #RESOLVED}：实体已在死亡流程（{@code isRemoved / dead / isDeadOrDying / deathTime > 0}），
 *       或已被<b>锁存</b>；</li>
 *   <li>{@link #CONTINUE}：以上都不成立，继续下一层。</li>
 * </ul>
 * <p>刻意<b>不</b>用"血量 ≤ 0"单独判定：血量可能只是表面值（真实血量在对方的容器里），
 * 也可能是"延迟死亡"的中间态。是否真的干掉，由各层的<b>自证</b>（读前写后闭环）给出。</p>
 *
 * <h2>死亡锁存</h2>
 * <p>一旦某层自证成功、或检测到实体已在死亡流程，就按 UUID 锁存 {@value #LATCH_TICKS} tick。
 * 目的：Boss 的死亡演出（尾杀）期间可能回填血量、切换阶段，如果不锁存，会被重新判成
 * "没干掉"→ 后续层开打 → <b>打断演出</b>。锁存只是记账，不碰实体状态。</p>
 */
public enum KillState {

    RESOLVED,
    CONTINUE;

    /** 锁存窗口（tick）。 */
    private static final long LATCH_TICKS = 200L;

    /** UUID → 锁存到期 tick。 */
    private static final Map<UUID, Long> LATCH = new ConcurrentHashMap<>();

    /** 判定当前状态。 */
    public static KillState of(LivingEntity victim) {
        if (victim == null) {
            return RESOLVED;
        }
        // 死亡判定同样可能被「运行期换类」劫持（isDeadOrDying / isAlive 委托到常量）。
        // 这里再兜一次还原，保证判据看到的是真实状态。
        try {
            KlassPointerRestore.restore(victim);
        } catch (Throwable ignored) {
            // 不阻断判定
        }
        if (victim.isRemoved()) {
            return RESOLVED;
        }
        Long until = LATCH.get(victim.getUUID());
        if (until != null) {
            long now = gameTime(victim);
            if (now <= until) {
                return RESOLVED;
            }
            LATCH.remove(victim.getUUID());
        }
        // 死亡流程信号必须配"血量已空"才算解决：有些目标的 dead / deathTime 是常驻状态机，
        // 光是它非零并不代表这一刀已经干掉（否则会误判成"已解决"而跳过全部攻击层）。
        boolean dying = victim.dead || victim.isDeadOrDying() || victim.deathTime > 0;
        if (dying) {
            try {
                if (victim.getHealth() <= 0.0F) {
                    return RESOLVED;
                }
            } catch (Throwable ignored) {
                return RESOLVED;
            }
        }
        return CONTINUE;
    }

    /** 锁存：此后一段时间内该实体一律视为"已解决"。 */
    public static void latch(LivingEntity victim) {
        if (victim == null) {
            return;
        }
        long now = gameTime(victim);
        LATCH.put(victim.getUUID(), now + LATCH_TICKS);
        if (LATCH.size() > 64) {
            LATCH.entrySet().removeIf(e -> e.getValue() < now);
        }
    }

    /** 是否处于锁存窗口内（诊断用）。 */
    public static boolean isLatched(LivingEntity victim) {
        if (victim == null) {
            return false;
        }
        Long until = LATCH.get(victim.getUUID());
        return until != null && gameTime(victim) <= until;
    }

    private static long gameTime(LivingEntity victim) {
        try {
            return victim.level().getGameTime();
        } catch (Throwable ignored) {
            return System.currentTimeMillis() / 50L;
        }
    }
}
