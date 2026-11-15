package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <h3>补位复活截断闸（RespawnGateWard）</h3>
 *
 * <p>截断「管理器按 tick 重造实体」这一类复活。与 {@link PersistPurge}（同 UUID
 * 从存档快照重现）互补：补位型复活产生的是<b>崭新 UUID</b> 的新实体，持久层
 * 抹除对它无效——真正的闸门在「实体进入世界」这一步。</p>
 *
 * <h3>机制</h3>
 * <ol>
 *   <li><b>登记</b>：{@link KillSettlement} 判死成功时调用 {@link #record}，
 *       记一条 {@code (实体类型, 维度, 到期 gameTime)}。到期时间在<b>登记那一刻</b>
 *       按当时的窗口配置算好并固化——之后改配置只影响新登记的条目，
 *       不影响已登记的（例：A 按 3600s 登记，中途改成 1s，A 仍然是 3600s）。</li>
 *   <li><b>拦截</b>：{@code EntityJoinLevelEvent}（服务端）里调 {@link #shouldBlock}——
 *       同类型 + 同维度 + 窗口期内 → 拦下。补位的替身进不了世界。</li>
 *   <li><b>自愈</b>：条目到期自动失效（查询时顺手清过期），窗口一过正常生成恢复，
 *       不会永久压制某类实体。</li>
 * </ol>
 *
 * <h3>边界</h3>
 * <ul>
 *   <li>只拦「进世界」这一个动作，不碰模组自己的会话状态（Boss 条/音乐/标签残留
 *       由模组自己处理，玩家退出重进或离开维度会自然失效）。</li>
 *   <li>登记按「类型+维度」聚合，不绑玩家：补位 Boss 通常对全房间可见，
 *       A 杀掉的 Boss，B 也看不到第二只。</li>
 *   <li>登记表条目极少（每次判死一条、带 TTL），查询和清理都是 O(n) 小常数。</li>
 * </ul>
 *
 * <p>开关：{@link InfinityWard#RESPAWN_GATE_WARD}（默认关；跟随超级防御总闸，
 * JVM 参数 {@code -Davaritia.ward.respawn_gate=true} 可单独开）。
 * 窗口秒数：{@code ModConfig.respawnGateWindowSeconds}（1 ~ 86400）。</p>
 */
public final class RespawnGateWard {

    private static final String TAG = "[RespawnGate]";

    /** 一条登记：实体类型 + 维度 → 固化的到期 gameTime。 */
    private record Key(EntityType<?> type, ResourceKey<Level> dimension) {}

    private static final Map<Key, Long> REGISTERED = new ConcurrentHashMap<>();

    private RespawnGateWard() {
    }

    /**
     * 判死成功后的登记入口（由 {@link KillSettlement} 调用）。
     *
     * <p><b>到期时间在这里固化</b>：读当前窗口配置 ×20 换算成 game time，
     * 之后改配置不影响这条已登记的条目。</p>
     *
     * @param level 维度（取 registry key 做聚合键）
     * @param type  被判死实体的类型
     * @param now   当前 gameTime（tick）
     */
    public static void record(Level level, EntityType<?> type, long now) {
        if (level == null || type == null || !InfinityWard.RESPAWN_GATE_WARD) {
            return;
        }
        long windowTicks = windowTicks();
        if (windowTicks <= 0L) {
            return;
        }
        Key key = new Key(type, level.dimension());
        REGISTERED.put(key, now + windowTicks);
        Const.LOGGER.debug("{}: 登记 {}/{} 拦截窗口 {} tick（{} 秒）",
                TAG, type, level.dimension(), windowTicks, windowTicks / 20);
    }

    /**
     * 实体加入世界的拦截判定（由 {@code EntityJoinLevelEvent} 订阅调用）。
     *
     * @return true = 这是一次补位复活，应拦截
     */
    public static boolean shouldBlock(EntityType<?> type, ResourceKey<Level> dimension, long now) {
        if (!InfinityWard.RESPAWN_GATE_WARD || REGISTERED.isEmpty()) {
            return false;
        }
        Long expire = REGISTERED.get(new Key(type, dimension));
        if (expire == null) {
            return false;
        }
        if (now > expire) {
            // 过期自愈：顺手清掉，窗口一过正常生成恢复
            REGISTERED.remove(new Key(type, dimension));
            Const.LOGGER.debug("{}: {}/{} 拦截窗口已过，恢复正常生成", TAG, type, dimension);
            return false;
        }
        return true;
    }

    /** 当前窗口换算成 tick。读实时配置；配置未加载/异常时回落到默认 60 秒。 */
    private static long windowTicks() {
        try {
            int seconds = committee.nova.mods.avaritia.init.config.ModConfig.respawnGateWindowSeconds.get();
            return Math.max(0L, (long) seconds * 20L);
        } catch (Throwable notLoaded) {
            return 60L * 20L;
        }
    }

    /** 服务器停止/世界卸载时清空（避免跨存档残留）。 */
    public static void clear() {
        REGISTERED.clear();
    }

    /** 诊断用。 */
    public static int size() {
        return REGISTERED.size();
    }
}
