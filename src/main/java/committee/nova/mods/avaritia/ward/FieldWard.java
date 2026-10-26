package committee.nova.mods.avaritia.ward;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 领域防护：对应轮盘模组的 {@code RestraintField}，去掉适应分档后对佩戴者常驻生效。
 *
 * <h3>它防的是什么</h3>
 * <p>有一类攻击不是"打一下"，而是<b>把你关进一个持续生效的场</b>，同时做四件事：</p>
 * <ul>
 *   <li>每 tick 一次<b>小额</b>伤害（实测结界约 35 条伤害源/tick），其中一部分走
 *       {@code EntityActuallyHurt} <b>无视事件取消</b>；</li>
 *   <li>每 tick 把坐标<b>强制拉回</b>锚点（{@code setPos(xo, yo, zo)}）；</li>
 *   <li>压属性：移速归零、击退抗性拉满（临时 ADDITION 修正）；</li>
 *   <li>刷物品冷却：护甲 / Curios / 主手 / 副手全部设 70 tick 冷却，
 *       且直接写 {@code ItemCooldowns} 内部 map，不走 {@code addCooldown}
 *       → 表现为「末影珍珠 / 药水莫名用不了」。</li>
 * </ul>
 *
 * <h3>识别</h3>
 * <p><b>只信血量节奏，不猜位移。</b>每 tick 血量出现一次"小额下降"记一次命中，
 * 滑动窗口（{@value #WINDOW_TICKS} tick）内累计 {@value #HIT_THRESHOLD} 次即判定为领域。
 * 普通生物打人不会每 tick 稳定掉一小截，误判率很低。</p>
 *
 * <p>刻意<b>不用位移做识别</b>：水中、撞墙、吃东西都有小步位移，用位移猜会全局误判。
 * 位移只在领域<b>已确认</b>后参与拦截。</p>
 *
 * <h3>保护（四件）</h3>
 * <ol>
 *   <li>血量锁定：低于进入时的快照就补回去（不看金额，杜绝按数值匹配漏伤）；</li>
 *   <li>坐标回拉拦截：{@code setPos} 精确落回上一 tick 坐标时取消；</li>
 *   <li>属性恢复：把被压制的移速 / 击退抗性拉回进入时的值；</li>
 *   <li>物品冷却清理：清空 {@code ItemCooldowns} 内部表。</li>
 * </ol>
 *
 * <p>3、4 只对玩家生效——女仆没有对应的数据结构。</p>
 */
public final class FieldWard {

    /** 一次确认后保持"领域活跃"的 tick 数。 */
    private static final int FIELD_TICKS = 40;
    /** 滑动窗口长度。 */
    private static final int WINDOW_TICKS = 20;
    /** 窗口内小额伤害达到这个次数即判定为领域。 */
    private static final int HIT_THRESHOLD = 6;
    /** 判定"精确落回"的距离平方阈值。 */
    private static final double POS_EPSILON_SQ = 1.0E-4D;

    /**
     * 诊断开关：输出血量变化轨迹，用来定位"掉血不回血"。
     *
     * <p>只在血量发生变化或发生修复时打印，正常挂机不会刷屏。
     * 确认行为正常后可以把这个常量改回 {@code false}。</p>
     */
    private static final boolean DEBUG = true;

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();

    /** {@code ItemCooldowns.cooldowns}（1.20.1 官方名 / SRG 名）。 */
    private static final Field COOLDOWNS_MAP = findCooldownsMap();

    private FieldWard() {
    }

    private static final class State {
        long lastTick;
        int hitCount;
        long activeUntil;
        float entryHealth;
        boolean entrySet;
        Vec3 lastPos;
        /** 进入领域时的属性基线，用于恢复被压制的属性。 */
        double entrySpeed = Double.NaN;
        double entryKnockback = Double.NaN;
    }

    /**
     * 每 tick 调用一次（END 阶段）。
     *
     * @return true = 本 tick 做过修复
     */
    public static boolean tick(LivingEntity entity) {
        if (!InfinityWard.FIELD_WARD || !InfinityWard.isProtected(entity)) {
            STATES.remove(entity.getUUID());
            return false;
        }
        // 女仆不参与领域层：没有物品冷却表，属性也没有被领域压制的场景
        if (!InfinityWard.usesFieldWard(entity)) {
            return false;
        }

        long now = entity.level().getGameTime();
        State state = STATES.computeIfAbsent(entity.getUUID(), k -> new State());

        float health = entity.getHealth();
        float lastKnown = HealthWard.lastKnown(entity);

        // ---- 识别：小额下降计数（必须连续）----
        float delta = lastKnown - health;
        // 小额上限取「最大生命 0.02%」与 0.5 的较大者；超过这个数视为普通攻击
        float small = Math.max(0.5F, entity.getMaxHealth() * 2.0E-4F);
        // 连续判据：两次下降间隔 ≤2 tick 才算同一节奏。
        // 领域是"每 tick 多条伤害源"，中毒/着火是每 20~25 tick 一次，靠这个能分开。
        boolean continuous = (now - state.lastTick) <= 2L;
        if (delta > 0.0F && delta <= small) {
            if (!continuous) {
                state.hitCount = 0;
            }
            state.hitCount++;
            state.lastTick = now;

            if (state.hitCount >= HIT_THRESHOLD) {
                if (!isActive(state, now)) {
                    // 首次确认：记下进入领域时的血量与属性基线
                    state.entryHealth = Math.max(lastKnown, health);
                    state.entrySet = true;
                    captureAttributes(entity, state);
                }
                state.activeUntil = now + FIELD_TICKS;
            }
        } else if (delta > small) {
            // 普通大伤害：打断节奏计数，但不清除已生效的窗口
            state.hitCount = 0;
        }

        boolean repaired = false;

        // ---- 保护 1：血量锁定 ----
        // ★ 上限取 min(进领域血量, 上一 tick 血量)，只补"本 tick 刚掉的这一截"。
        //   如果直接用 entryHealth，正常回血也会被压回去——表现就是"掉血后永远不回复"。
        float ceiling = Math.min(state.entryHealth, lastKnown);
        if (isActive(state, now) && state.entrySet && entity.getHealth() < ceiling) {
            entity.setHealth(ceiling);
            entity.deathTime = 0;
            entity.hurtTime = 0;
            repaired = true;
        }

        // ---- 诊断日志：只在血量变化或发生修复时输出，量很小 ----
        // 排查"掉血不回血"和"疾跑抖动"用。确认没问题后可以删掉这一段。
        if (DEBUG && (delta != 0.0F || repaired)) {
            System.out.println(String.format(
                    "[avaritia-ward] t=%d name=%s h=%.3f last=%.3f delta=%.3f hits=%d active=%b entry=%.3f ceil=%.3f repaired=%b hurtTime=%d",
                    now, entity.getName().getString(), health, lastKnown, delta,
                    state.hitCount, isActive(state, now), state.entryHealth, ceiling, repaired,
                    entity.hurtTime));
        }

        // ---- 保护 3/4：属性恢复 + 物品冷却清理（仅玩家）----
        if (isActive(state, now) && entity instanceof Player player) {
            boolean attrChanged = restoreAttributes(player, state);
            boolean cdChanged = clearCooldowns(player);
            if (DEBUG && (attrChanged || cdChanged)) {
                System.out.println(String.format(
                        "[avaritia-ward] side-effect name=%s attr=%b cooldown=%b",
                        player.getName().getString(), attrChanged, cdChanged));
            }
            repaired |= attrChanged | cdChanged;
        }

        // ---- 记录坐标，供下一 tick 的"精确落回"判定使用 ----
        state.lastPos = entity.position();
        return repaired;
    }


    /** 领域窗口是否生效。 */
    public static boolean isActive(Entity entity) {
        State state = STATES.get(entity.getUUID());
        return state != null && isActive(state, entity.level().getGameTime());
    }

    private static boolean isActive(State state, long now) {
        return now <= state.activeUntil;
    }

    // ---------------------------------------------------------------- 属性

    private static void captureAttributes(LivingEntity entity, State state) {
        AttributeInstance speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            state.entrySpeed = speed.getBaseValue();
        }
        AttributeInstance knockback = entity.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if (knockback != null) {
            state.entryKnockback = knockback.getBaseValue();
        }
    }

    /**
     * 把被压制的属性拉回进入领域时的值。
     *
     * <p><b>只在"确实被压制"时才写。</b>早先的版本每 tick 无条件 {@code setBaseValue}，
     * 导致客户端的移动预测每 tick 被服务端纠正一次——疾跑撞墙时表现为画面细微快速抖动。
     * 现在只有"移速被压低"或"击退抗性被拉高"这两种单向变化才恢复，
     * 正常疾跑（改的是 modifier，不动 base）永远不会触发。</p>
     */
    private static boolean restoreAttributes(Player player, State state) {
        boolean changed = false;
        AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null && !Double.isNaN(state.entrySpeed)
                && speed.getBaseValue() < state.entrySpeed - 1.0E-4D) {
            speed.setBaseValue(state.entrySpeed);
            changed = true;
        }
        AttributeInstance knockback = player.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if (knockback != null && !Double.isNaN(state.entryKnockback)
                && knockback.getBaseValue() > state.entryKnockback + 1.0E-4D) {
            knockback.setBaseValue(state.entryKnockback);
            changed = true;
        }
        return changed;
    }

    // ------------------------------------------------------------ 物品冷却

    /**
     * 清空玩家物品冷却表。
     *
     * <p>领域是通过 {@code CooldownsManager.setItemCooldowns} 直接 put 内部 map 的，
     * 不走 {@code addCooldown}，所以没有灰条动画、也不发同步包。
     * 这里直接清 map，下一 tick 客户端会跟着服务端状态刷新。</p>
     */
    private static boolean clearCooldowns(Player player) {
        if (COOLDOWNS_MAP == null) {
            return false;
        }
        try {
            Object cooldowns = player.getCooldowns();
            Object map = COOLDOWNS_MAP.get(cooldowns);
            if (map instanceof Map<?, ?> m && !m.isEmpty()) {
                m.clear();
                return true;
            }
        } catch (Throwable ignored) {
            // 反射失败时静默：领域保护不能因为清冷却失败而中断
        }
        return false;
    }

    private static Field findCooldownsMap() {
        try {
            Class<?> cls = Class.forName("net.minecraft.world.item.ItemCooldowns");
            for (String name : new String[]{"cooldowns", "f_186710_"}) {
                try {
                    Field f = cls.getDeclaredField(name);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException ignored) {
                    // 试下一个候选名
                }
            }
        } catch (Throwable ignored) {
            // 类不在（极早期环境）→ 放弃该功能
        }
        return null;
    }

    public static void forget(UUID id) {
        STATES.remove(id);
    }
}
