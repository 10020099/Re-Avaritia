package committee.nova.mods.avaritia.ward;

/**
 * 死亡演出观测策略 —— 纯函数，无 Minecraft 依赖，可直接桩测。
 *
 * <h2>要解决的问题</h2>
 * <p>旧收尾按“判死后固定 25 tick”强制移除。普通生物原版 20 tick 就自己走了，
 * 所以看起来正常；但带死亡演出的 Boss（自爆、长啸、阶段收尾）演出常达 60–400 tick，
 * 第 25 tick 被摘掉，表现就是“演到一半人没了”。</p>
 *
 * <h2>判据改成“有没有在推进”</h2>
 * <ul>
 *   <li>只要目标自己还在死亡流程（{@code dead} / {@code deathTime > 0}）且
 *       {@code deathTime} 在增长，就无限期等待 —— 末影龙 200 tick 也不会被切；</li>
 *   <li>{@code dead} 但 {@code deathTime} 恒 0 的脚本式演出，给一个固定的长窗口
 *       （{@link #SCRIPT_GRACE}）；</li>
 *   <li>{@code deathTime} 停在某个值不动，超过 {@link #STALL_GRACE} 才认定演出卡死；</li>
 *   <li>实体根本没在 tick（区块未加载/被冻结）时不做任何判定，继续等；</li>
 *   <li>一律受 {@link #HARD_CAP} 绝对上限约束，防“永远递增 deathTime”的僵尸体。</li>
 * </ul>
 *
 * <p>回血/复活（血 &gt; 0 且不在死亡流程）直接放弃收尾，尊重目标自己的复活语义。</p>
 */
public final class DeathWatchPolicy {

    /** 登记后先给原版 tickDeath 起步的时间。 */
    public static final int INITIAL_GRACE = 40;
    /** deathTime 停止增长后，再等这么久才认定演出卡死。 */
    public static final int STALL_GRACE = 200;
    /** dead 但 deathTime 恒 0 的脚本式演出窗口。 */
    public static final int SCRIPT_GRACE = 600;
    /** 从判死起算的绝对上限，超过后即使 deathTime 仍在涨也收尾。 */
    public static final int HARD_CAP = 1200;

    public enum Action { REMOVED, REVIVED, WAIT, FINISH }

    public enum Reason {
        /** 已不在世界。 */                       REMOVED,
        /** 检测到回血且已离开死亡流程。 */           REVIVED,
        /** 实体本 tick 没有 tickCount 增长。 */      NOT_TICKING,
        /** 演出/deathTime 仍在推进。 */              PROGRESSING,
        /** 脚本死亡窗口内。 */                       SCRIPTED,
        /** 未到截止时间。 */                         WAITING,
        /** deathTime 停滞超时。 */                   STALLED,
        /** 脚本死亡超过窗口。 */                     SCRIPT_TIMEOUT,
        /** 血空但没有进入死亡流程。 */               REFUSED,
        /** 绝对上限。 */                             HARD_CAP
    }

    public record Decision(Action action, Reason reason, long deadline,
                           int lastDeathTime, int lastTickCount) { }

    private DeathWatchPolicy() { }

    /**
     * 每个服务端 tick 对单个待收尾目标求值。
     *
     * @param removed       实体是否已从世界移除
     * @param dead          {@code LivingEntity.dead}
     * @param dying         {@code isDeadOrDying()}（可能被覆写，调用方需容错）
     * @param health        当前血量；读取失败传 {@link Float#NaN}
     * @param deathTime     当前死亡计时
     * @param lastDeathTime 上一次观测到的死亡计时
     * @param tickCount     当前实体 tick 计数
     * @param lastTickCount 上一次观测到的 tick 计数
     * @param now           当前游戏时间
     * @param deadline      当前滑动截止时间
     * @param hardDeadline  绝对截止时间
     */
    public static Decision decide(boolean removed, boolean dead, boolean dying, float health,
                                  int deathTime, int lastDeathTime,
                                  int tickCount, int lastTickCount,
                                  long now, long deadline, long hardDeadline) {
        if (removed) {
            return new Decision(Action.REMOVED, Reason.REMOVED, deadline, lastDeathTime, lastTickCount);
        }
        if (!dead && !dying && health > 0.0F) {
            return new Decision(Action.REVIVED, Reason.REVIVED, deadline, lastDeathTime, lastTickCount);
        }
        // 没 tick 就没有“演出进度”可言：区块未加载/实体被冻结时移除会凭空删掉演出。
        if (tickCount == lastTickCount) {
            return new Decision(Action.WAIT, Reason.NOT_TICKING, deadline, lastDeathTime, tickCount);
        }

        long next = deadline;
        int last = lastDeathTime;
        if (deathTime > lastDeathTime) {
            last = deathTime;
            // 只要还在推进就不断续期：长演出永远不会被时间切掉。
            next = Math.min(now + STALL_GRACE, hardDeadline);
        }

        if (now >= hardDeadline) {
            return new Decision(Action.FINISH, Reason.HARD_CAP, next, last, tickCount);
        }
        if (now < next) {
            Reason reason = dead && deathTime == 0 ? Reason.SCRIPTED : Reason.PROGRESSING;
            return new Decision(Action.WAIT, reason, next, last, tickCount);
        }
        if (!dead) {
            // 血量已空却连 dead 都没置位：目标自己拒绝进入死亡流程。
            return new Decision(Action.FINISH, Reason.REFUSED, next, last, tickCount);
        }
        Reason reason = deathTime == 0 ? Reason.SCRIPT_TIMEOUT : Reason.STALLED;
        return new Decision(Action.FINISH, reason, next, last, tickCount);
    }
}
