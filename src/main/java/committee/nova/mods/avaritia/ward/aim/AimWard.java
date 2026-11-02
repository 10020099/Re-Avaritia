package committee.nova.mods.avaritia.ward.aim;

import committee.nova.mods.avaritia.init.config.ModConfig;
import committee.nova.mods.avaritia.ward.hold.HoldWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 视角守卫（AimWard）—— 拦住「外力替玩家转视角 / 固定视角」。
 *
 * <h2>判据：锁定指纹，不是来源白名单</h2>
 * <p>不按"谁调的"放行/拒绝（那需要往网络类注入，风险高且总会漏），而是认<b>行为特征</b>：</p>
 * <ul>
 *   <li><b>单次朝向变化</b> → 放行。传送、重生、登录、骑乘、位置包同步、鼠标输入，
 *       都是"写完就停在玩家自己要的角度"，不会连续重复同一值；</li>
 *   <li><b>连续 3 次写入同一个朝向</b> → 判定为锁定 → 拒绝。这才是"固定视角"的指纹。</li>
 * </ul>
 * <p>代价：前 2 次写入会生效（约 0.1 秒被扳一下），第 3 次起彻底拒绝。
 * 好处：<b>不注入任何网络/输入类，正常转向零风险</b>——玩家鼠标转向每次朝向都不同，
 * 永远不会触发计数。</p>
 *
 * <h2>两个开关（vc 拍板）</h2>
 * <ul>
 *   <li>{@code ward_switch.aim}「防视角锁定」= 朝向写守卫（A1 客户端 + A2 服务端）
 *       + 受伤镜头抖动 / 视野摆动抑制 + 极端 FOV 钳制，<b>默认开</b>；</li>
 *   <li>{@code ward_switch.aim_camera}「防锁定增强」= 相机层偏离校正（A3），<b>默认关</b>
 *       （自由相机 / 过场动画类 mod 会被误伤）。</li>
 * </ul>
 */
public final class AimWard {

    private AimWard() {
    }

    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("Avaritia/Aim");

    private static boolean flag(String key, boolean def) {
        String v = System.getProperty("avaritia.ward." + key);
        if (v != null) {
            return Boolean.parseBoolean(v.trim());
        }
        Boolean configured = ModConfig.wardSwitch(key);
        if (configured != null) {
            return configured;
        }
        return def;
    }

    /** 防视角锁定（朝向写守卫 + 画面抖动抑制 + 极端 FOV 钳制），默认开。 */
    public static boolean AIM = flag("aim", true);
    /** 防锁定增强（相机层偏离校正），默认关。 */
    public static boolean AIM_CAMERA = flag("aim_camera", false);

    public static void refresh() {
        AIM = flag("aim", true);
        AIM_CAMERA = flag("aim_camera", false);
    }

    // ---------------------------------------------------------------- 判定对象

    /** 判定对象：四件护甲全部受保护（本体无尽件或 ward_protected 标签）。 */
    public static boolean isProtectedPlayer(Player player) {
        if (player == null) {
            return false;
        }
        try {
            if (player.getInventory() == null) {
                return false;
            }
            for (int i = 0; i < 4; i++) {
                if (!HoldWard.isProtectedStack(player.getInventory().armor.get(i))) {
                    return false;
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ---------------------------------------------------------------- 锁定指纹

    /** 判定"同一朝向"的容差（度）。 */
    private static final float SAME_EPS = 0.05F;
    /** 连续多少次写入同一值判定为锁定。 */
    private static final int LOCK_THRESHOLD = 3;

    private static final class Tracker {
        float yaw = Float.NaN;
        int yawCount;
        float pitch = Float.NaN;
        int pitchCount;
    }

    private static final Map<UUID, Tracker> TRACKERS = new ConcurrentHashMap<>();

    private static Tracker tracker(Player player) {
        Tracker t = TRACKERS.get(player.getUUID());
        if (t == null) {
            t = new Tracker();
            TRACKERS.put(player.getUUID(), t);
        }
        return t;
    }

    private static boolean trackSame(Tracker t, float value, boolean isYaw) {
        if (isYaw) {
            if (!Float.isNaN(t.yaw) && Math.abs(t.yaw - value) <= SAME_EPS) {
                t.yawCount++;
                return t.yawCount >= LOCK_THRESHOLD;
            }
            t.yaw = value;
            t.yawCount = 1;
            return false;
        }
        if (!Float.isNaN(t.pitch) && Math.abs(t.pitch - value) <= SAME_EPS) {
            t.pitchCount++;
            return t.pitchCount >= LOCK_THRESHOLD;
        }
        t.pitch = value;
        t.pitchCount = 1;
        return false;
    }

    private static volatile boolean reportedOnce;

    /**
     * 是否拒绝这次朝向写入（yaw 或 pitch 之一）。
     *
     * <p>只拦 Player；怪物/NPC 的 AI 转向完全不受影响。</p>
     */
    public static boolean shouldBlockRotation(Entity entity, float value, boolean isYaw) {
        if (!AIM) {
            return false;
        }
        if (!(entity instanceof Player player)) {
            return false;
        }
        if (!isProtectedPlayer(player)) {
            return false;
        }
        // 原版接管的特殊状态：睡觉（床朝向）、死亡（死亡视角）、骑乘（载具朝向）
        if (player.isSleeping() || player.isDeadOrDying() || player.isPassenger()) {
            return false;
        }
        if (!trackSame(tracker(player), value, isYaw)) {
            return false;
        }
        if (!reportedOnce) {
            reportedOnce = true;
            LOGGER.info("[avaritia] 防视角锁定已触发：连续写同一朝向被判定为锁定，已拒绝。");
        }
        return true;
    }
}
