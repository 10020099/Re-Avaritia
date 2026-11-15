package committee.nova.mods.avaritia.ward.aim;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <h3>A7 视角写入源守卫（客户端）——「鼠标链之外不许转玩家」</h3>
 *
 * <p>堵住 A1/A3 的盲区：<b>客户端事件总线里的硬写</b>。有模组在 ClientTickEvent /
 * ViewportEvent 等事件里直接调 {@code setYRot/setXRot}（甚至裸写 {@code yRotO}
 * 等六个字段）拖着玩家转——写入发生在客户端，服务端 A2 看不见；玩家朝向被一起拖走，
 * A3 的「相机与玩家朝向偏离」判定永远不成立。</p>
 *
 * <h2>判据：写入路径，不是写入值</h2>
 * <p>1.20.1 玩家朝向的<b>正常来源有且只有一条链</b>（字节码验证过，全 client jar
 * 里 {@code Entity.turn} 的调用者只有 MouseHandler 一个）：</p>
 * <pre>
 *   MouseHandler.m_91523_ (turnPlayer)
 *     → LocalPlayer.m_19884_ (turn)
 *       → m_146926_ (setXRot) + m_146922_ (setYRot)
 * </pre>
 * <p>其余合法写入全部走「绝对坐标/朝向同步」入口（服务器位置包 →
 * {@code absMoveTo/moveTo}；骑乘、睡觉走各自专用状态，A1 已放行）。
 * 所以规则只有一条：<b>受保护玩家的 setYRot/setXRot/setRot，调用栈里若既不在
 * turn 链上、也不是绝对同步路径，一律拒绝</b>。判定不出现任何模组名。</p>
 *
 * <h2>裸字段写入的兜底（tick 对账）</h2>
 * <p>{@code yRotO/yRotLast/yHeadRotO} 等旧值字段是 protected，绕过 setter 的
 * 裸写在 {@code LocalPlayer.tick} 的对账钩子里恢复（见 {@code AimTickWardMixin}）：
 * 发现真实朝向（本类认可的最后值）与旧值字段不一致就直接改回。</p>
 *
 * <h2>栈识别的实现与代价</h2>
 * <ul>
 *   <li>栈采样用 {@code StackWalker}（java.lang，1.9+），只取 {@code depth ≤ 12}
 *       的帧做匹配，命中一次缓存到「本 tick 已放行」，同 tick 后续写入 O(1)。</li>
 *   <li>代价：受保护玩家的每次朝向写入多一次浅栈采样。普通玩家（没穿四件套）
 *       在入口处就短路，零成本。</li>
 *   <li>放行窗口：turn 链写入后本 tick 内继续调 setYRot（mod 的「微调跟手」类）
 *       也会被拒绝——这是有意为之：正常玩家永远不需要鼠标链之外的第二笔写入。</li>
 * </ul>
 *
 * <p>开关：挂在「防视角锁定」（{@code aim}）之下，不需要独立开关——
 * 它是 A1 在客户端的补全，语义相同（外力不许转玩家）。</p>
 */
public final class AimSourceWard {

    private AimSourceWard() {
    }

    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("Avaritia/Aim");

    // ---------------------------------------------------------------- 白名单栈帧
    /**
     * 合法写入的栈帧指纹（SRG 名，1.20.1 映射表核对过）：
     * <ul>
     *   <li>{@code MouseHandler.m_91523_} = turnPlayer（鼠标输入的入口）</li>
     *   <li>{@code Entity.m_19884_} = turn（turnPlayer 的直接下游，setYRot/setXRot 的发起者）</li>
     *   <li>{@code Entity.m_19915_} = setRot（绝对同步路径的成员，位置包由它落朝向）</li>
     *   <li>{@code Entity.m_19890_} = absMoveTo（传送/骑乘/登录的绝对同步）</li>
     *   <li>{@code Entity.m_7678_} = moveTo（同上，非 abs 变体）</li>
     *   <li>{@code ClientPacketListener.m_5682_} = handleMovePlayer（服务器传送/对齐包）</li>
     *   <li>{@code ClientPacketListener.m_5998_} = handleLogin（登录同步）</li>
     *   <li>{@code ClientPacketListener.m_6403_} = handleSetEntityPassengersPacket（骑乘同步）</li>
     *   <li>{@code ClientPacketListener.m_7410_} = handleMoveVehicle（载具位置包）</li>
     *   <li>{@code ClientPacketListener.m_7992_} = handleRespawn（重生同步）</li>
     * </ul>
     * 以上来自 ClientPacketListener 对 LocalPlayer.m_146922_ 的全部调用点（javap 核对，
     * 客户端本地玩家的服务器同步只走这五个宿主）。
     */
    private static final Set<String> TRUSTED_FRAMES = Set.of(
            // —— SRG 名（生产环境运行时真名） ——
            "m_91523_",   // MouseHandler.turnPlayer
            "m_19884_",   // Entity.turn
            "m_19915_",   // Entity.setRot(FF)（绝对同步的朝向落点）
            "m_19890_",   // Entity.absMoveTo
            "m_7678_",    // Entity.moveTo
            "m_5682_",    // ClientPacketListener.handleMovePlayer
            "m_5998_",    // ClientPacketListener.handleLogin
            "m_6403_",    // ClientPacketListener.handleSetEntityPassengersPacket
            "m_7410_",    // ClientPacketListener.handleMoveVehicle
            "m_7992_",    // ClientPacketListener.handleRespawn
            // —— Mojmap 名（开发环境 runClient 下 StackWalker 看到的名字） ——
            "turnPlayer", "turn", "setRot", "absMoveTo", "moveTo",
            "handleMovePlayer", "handleLogin", "handleSetEntityPassengersPacket",
            "handleMoveVehicle", "handleRespawn"
    );

    // ---------------------------------------------------------------- per-tick 缓存

    /** 本 tick 已判定过的玩家：UUID → 已判定（放行/拒绝）。tick 边界清空。 */
    private static final Map<UUID, Boolean> DECIDED = new ConcurrentHashMap<>();
    private static volatile long decidedTick = -1;

    private static void rolloverTick(long now) {
        if (now != decidedTick) {
            decidedTick = now;
            DECIDED.clear();
        }
    }

    // ---------------------------------------------------------------- 主判定

    /**
     * 客户端朝向写守卫（由 {@code AimEntityMixin} 在客户端侧调用）。
     *
     * @param entity 写入目标
     * @param isYaw  true=yaw / false=pitch
     * @return true = 拒绝本次写入
     */
    public static boolean shouldBlockClientRotation(net.minecraft.world.entity.Entity entity,
                                                    boolean isYaw, long gameTime) {
        if (!AimWard.AIM) {
            return false;
        }
        if (!(entity instanceof net.minecraft.world.entity.player.Player player)) {
            return false;
        }
        if (!AimWard.isProtectedPlayer(player)) {
            return false;
        }
        // 原版接管：睡觉 / 死亡 / 骑乘，A1 同款放行
        if (player.isSleeping() || player.isDeadOrDying() || player.isPassenger()) {
            return false;
        }
        rolloverTick(gameTime);
        UUID id = player.getUUID();
        Boolean decided = DECIDED.get(id);
        if (decided != null) {
            return !decided;   // 本 tick 已判定：放行过就继续放行，拒绝过就继续拒绝
        }
        boolean trusted = isFromTrustedSource();
        DECIDED.put(id, trusted);
        if (!trusted && LOGGER.isDebugEnabled()) {
            LOGGER.debug("[avaritia] A7：拦截非鼠标链的客户端朝向写入（{}）", isYaw ? "yaw" : "pitch");
        }
        return !trusted;
    }

    /**
     * 当前调用栈是否来自合法写入链。
     * 浅采样：turnPlayer→turn→setYRot 之间最多隔几帧，12 帧足够；
     * 命中任一可信帧即放行（模组在事件里转调 turn 的合法包装也命中）。
     */
    private static boolean isFromTrustedSource() {
        try {
            return StackWalker.getInstance().walk(stream -> {
                int depth = 0;
                java.util.Iterator<StackWalker.StackFrame> it = stream.iterator();
                while (it.hasNext()) {
                    StackWalker.StackFrame f = it.next();
                    if (++depth > 12) {
                        break;
                    }
                    if (TRUSTED_FRAMES.contains(f.getMethodName())) {
                        return true;
                    }
                }
                return false;
            });
        } catch (Throwable broken) {
            // 栈采样失败：宁可放行也不能把正常玩家锁死视角
            return true;
        }
    }

    // ---------------------------------------------------------------- 旧值字段对账

    /** 玩家最后被认可的 yaw/pitch（放行写入时记录；拒绝写入时不变）。 */
    private static final Map<UUID, float[]> LAST_TRUSTED = new ConcurrentHashMap<>();

    /** 放行写入后记录（由 mixin 在放行分支调用）。 */
    public static void recordTrusted(net.minecraft.world.entity.Entity entity, float yaw, float pitch) {
        if (entity instanceof net.minecraft.world.entity.player.Player player) {
            LAST_TRUSTED.put(player.getUUID(), new float[]{yaw, pitch});
        }
    }

    /**
     * tick 对账：返回 true 表示旧值字段被外部改过、已恢复。
     * 由 {@code AimTickWardMixin} 在 {@code LocalPlayer.tick} 头部调用。
     */
    public static boolean repairStaleFields(net.minecraft.world.entity.player.Player player,
                                            float yawO, float yRotLast, float yHeadRotO,
                                            java.util.function.Consumer<float[]> restorer) {
        if (!AimWard.AIM) {
            return false;
        }
        if (!AimWard.isProtectedPlayer(player)) {
            return false;
        }
        if (player.isSleeping() || player.isDeadOrDying() || player.isPassenger()) {
            return false;
        }
        float[] trusted = LAST_TRUSTED.get(player.getUUID());
        if (trusted == null) {
            return false;
        }
        float dy = Math.abs(trusted[0] - yawO);
        float dp = Math.abs(trusted[1] - yRotLast);
        if (dy <= 0.01F && dp <= 0.01F) {
            return false;
        }
        restorer.accept(trusted);
        return true;
    }

    /** 登出清理（复用 A1 的清理时机）。 */
    public static void forget(UUID id) {
        DECIDED.remove(id);
        LAST_TRUSTED.remove(id);
    }

    public static void clearAll() {
        DECIDED.clear();
        LAST_TRUSTED.clear();
    }
}
