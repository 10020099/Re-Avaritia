package committee.nova.mods.avaritia.ward.mobility;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;

/**
 * 机动守卫（MobilityWard）—— 让穿齐<span>无尽四件套</span>的玩家在任何「持续场」里正常移动。
 *
 * <h2>为什么需要一层新的（FieldWard 为什么不够）</h2>
 * <p>{@code FieldWard} 已有坐标恢复 / 移速恢复能力，但它的<b>识别</b>依赖"每 tick 小额掉血"。
 * 无尽套现在把伤害全免了，识别链永不触发——这就是"以前能动、现在动不了"的原因。
 * 本层<b>不依赖任何领域识别</b>，直接认「剥夺机动的行为」本身。</p>
 *
 * <h2>三条不变量（判定全是 vanilla 语义，零 mod 名）</h2>
 * <ol>
 *   <li><b>B1 位置</b>：受保护玩家的位置不该被写回<b>上一 tick 坐标</b>。
 *       玩家正常移动 / 服务器纠正都走 {@code absMoveTo}（字节码核实，不经过
 *       {@code setPos}）；{@code setPos} 写回 {@code (xo,yo,zo)} 且与当前位置不同，
 *       在 vanilla 语义里只有「把实体钉在原地」一种含义。</li>
 *   <li><b>B2 速度</b>：钉住性回拉会顺带把速度清零。用「同 tick 标记跟随」——
 *       只有 B1 刚拦下回拉的同一调用栈里，零向量写入才被拦，撞墙/落地/入水不受影响。</li>
 *   <li><b>B3 属性</b>：移速不该被外力压到 0。拒绝「ADDITION 负值把移速总值压到 ≤0」的
 *       临时修正；缓慢药水（MULTIPLY_TOTAL）/ 重甲减移速（总值为正）不受影响。</li>
 * </ol>
 *
 * <p>开关：无（vc 拍板作为普通生效功能，不提供配置项）。</p>
 */
public final class MobilityWard {

    private MobilityWard() {
    }

    /** 坐标比较容差。 */
    private static final double EPS = 1.0E-6D;

    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("Avaritia/Mobility");

    private static volatile boolean b1Reported;
    private static volatile boolean b3Reported;

    /**
     * 判定对象：<b>四件护甲全部受保护</b>（本体无尽件或 {@code avaritia:ward_protected} 标签，
     * 即本体 + more_avaritia 的"改"系列都算）。
     *
     * <p>★ 不用 {@code InfinityWard.hasFullSet}：那只看本体 {@code InfinityArmorItem} 类，
     * 玩家穿 more 的无尽甲时会判定失败，整层机动守卫静默失效。</p>
     */
    public static boolean isProtectedPlayer(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        net.minecraft.world.entity.player.Inventory inv;
        try {
            inv = player.getInventory();
        } catch (Throwable ignored) {
            return false;
        }
        if (inv == null) {
            return false;
        }
        return committee.nova.mods.avaritia.ward.hold.HoldWard.isProtectedStack(inv.armor.get(0))
                && committee.nova.mods.avaritia.ward.hold.HoldWard.isProtectedStack(inv.armor.get(1))
                && committee.nova.mods.avaritia.ward.hold.HoldWard.isProtectedStack(inv.armor.get(2))
                && committee.nova.mods.avaritia.ward.hold.HoldWard.isProtectedStack(inv.armor.get(3));
    }

    /**
     * 刚被 B1 拦下回拉的玩家（同一调用栈内的 B2 跟随标记）。
     * 存 UUID 而不是引用：ThreadLocal 长期存活，不能钉住玩家对象。
     */
    private static final ThreadLocal<java.util.UUID> PULLBACK_MARK = new ThreadLocal<>();

    // ---------------------------------------------------------------- B1 位置

    /**
     * B1 判定：是否拦截这次 {@code Entity.setPos}。
     *
     * @param nx/ny/nz 待写入坐标
     * @param xo/yo/zo 实体上一 tick 坐标
     * @param cx/cy/cz 实体当前坐标
     * @return true = 这是把受保护玩家钉回上一 tick 位置的写回，应拒绝
     */
    public static boolean shouldBlockPullback(ServerPlayer player, double nx, double ny, double nz,
                                              double xo, double yo, double zo,
                                              double cx, double cy, double cz) {
        if (!isProtectedPlayer(player)) {
            return false;
        }
        // 1) 新坐标必须精确等于「上一 tick 坐标」
        if (Math.abs(nx - xo) > EPS || Math.abs(ny - yo) > EPS || Math.abs(nz - zo) > EPS) {
            return false;
        }
        // 2) 且当前已经不在那个坐标（排除「写自己当前位置」的无操作调用，如撞墙时的 move）
        if (Math.abs(nx - cx) <= EPS && Math.abs(ny - cy) <= EPS && Math.abs(nz - cz) <= EPS) {
            return false;
        }
        if (!b1Reported) {
            b1Reported = true;
            LOGGER.info("[avaritia] 机动守卫 B1 已触发：位置钉住写入被拒绝。");
        }
        PULLBACK_MARK.set(player.getUUID());
        return true;
    }

    // ---------------------------------------------------------------- B2 速度

    /**
     * B2 判定：是否拦截这次 {@code setDeltaMovement(0, 0, 0)}。
     * 只有同一调用栈里刚被 B1 拦过回拉的玩家才拦（同 tick 标记跟随）。
     */
    public static boolean shouldBlockZeroMotion(ServerPlayer player, double x, double y, double z) {
        if (x != 0.0D || y != 0.0D || z != 0.0D) {
            return false;
        }
        java.util.UUID mark = PULLBACK_MARK.get();
        if (mark == null || !mark.equals(player.getUUID())) {
            return false;
        }
        PULLBACK_MARK.remove(); // 标记一次性消费
        return isProtectedPlayer(player);
    }

    // ---------------------------------------------------------------- B3 属性

    /**
     * AttributeInstance → 所属实体（IdentityHashMap：AttributeInstance 无 equals 覆写，
     * 身份比较即正确语义；登记时清理已回收条目）。
     */
    private static final Map<AttributeInstance, WeakReference<LivingEntity>> ATTRIBUTE_OWNERS =
            Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    /** AttributeMap 构造尾部调用：登记该实体创建的全部 AttributeInstance。 */
    public static void registerAttributes(Iterable<AttributeInstance> instances, LivingEntity owner) {
        if (instances == null || owner == null) {
            return;
        }
        synchronized (ATTRIBUTE_OWNERS) {
            ATTRIBUTE_OWNERS.entrySet().removeIf(e -> e.getValue().get() == null);
            for (AttributeInstance instance : instances) {
                if (instance != null) {
                    ATTRIBUTE_OWNERS.put(instance, new WeakReference<>(owner));
                }
            }
        }
    }

    /**
     * B3 判定：是否拦截这次 {@code addTransientModifier}。
     *
     * <p>只拒绝「移速 + ADDITION + 负值 + 结算后总值 ≤ 0」——这正是"把移速归零"的语义；
     * 其它属性、其它运算、其它方向一律放行。</p>
     */
    public static boolean shouldBlockModifier(AttributeInstance instance, AttributeModifier modifier) {
        if (instance == null || modifier == null) {
            return false;
        }
        if (instance.getAttribute() != Attributes.MOVEMENT_SPEED) {
            return false;
        }
        if (modifier.getOperation() != AttributeModifier.Operation.ADDITION) {
            return false;
        }
        if (!(modifier.getAmount() < 0.0D)) {
            return false;
        }
        // 结算后总值是否被压到 0 或以下
        if (instance.getValue() + modifier.getAmount() > EPS) {
            return false;
        }
        WeakReference<LivingEntity> ref = ATTRIBUTE_OWNERS.get(instance);
        LivingEntity owner = ref == null ? null : ref.get();
        if (owner instanceof ServerPlayer player && isProtectedPlayer(player)) {
            if (!b3Reported) {
                b3Reported = true;
                LOGGER.info("[avaritia] 机动守卫 B3 已触发：移速归零修正被拒绝（当前值 {} + {}）。",
                        instance.getValue(), modifier.getAmount());
            }
            return true;
        }
        return false;
    }
}
