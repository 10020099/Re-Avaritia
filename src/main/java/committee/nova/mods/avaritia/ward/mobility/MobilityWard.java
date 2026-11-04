package committee.nova.mods.avaritia.ward.mobility;

import committee.nova.mods.avaritia.init.config.ModConfig;
import committee.nova.mods.avaritia.ward.hold.HoldWard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;

/**
 * 机动守卫（MobilityWard）—— 让穿齐无尽套的玩家在任何「持续场」里正常移动。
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
 * <h2>开关（vc 拍板：默认关闭）</h2>
 * <p>这三层能解决"被外力固定在原地、动不了"的问题，但会让服务端位置校验频繁打 {@code moved wrongly}
 * （疾跑一卡一卡）。在更好的位置校验修复落地之前，本层<b>默认关闭</b>，
 * 需要时在 O 键 GUI 或 {@code ward_switch.mobility} 里手动开启。
 * 优先级：{@code -Davaritia.ward.mobility=true} &gt; 配置文件 &gt; 默认 false。</p>
 */
public final class MobilityWard {

    private MobilityWard() {
    }

    /** 坐标比较容差。 */
    private static final double EPS = 1.0E-6D;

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

    /** 机动守卫总闸：默认 <b>关闭</b>（见类文档：开启后会因服务端位置校验出现疾跑卡顿）。 */
    public static boolean MOBILITY = flag("mobility", false);

    /** 配置加载 / 热重载后刷新（由 {@code WardConfigSync} 统一调用）。 */
    public static void refresh() {
        MOBILITY = flag("mobility", false);
    }

    /**
     * 判定对象：<b>四件护甲全部受保护</b>（本体无尽件或 {@code avaritia:ward_protected} 标签，
     * 本体 + more_avaritia 的"改"系列都算）。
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
        return HoldWard.isProtectedStack(inv.armor.get(0))
                && HoldWard.isProtectedStack(inv.armor.get(1))
                && HoldWard.isProtectedStack(inv.armor.get(2))
                && HoldWard.isProtectedStack(inv.armor.get(3));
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
        if (!MOBILITY) {
            return false;
        }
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
        PULLBACK_MARK.set(player.getUUID());
        return true;
    }

    // ---------------------------------------------------------------- B2 速度

    /**
     * B2 判定：是否拦截这次 {@code setDeltaMovement(0, 0, 0)}。
     * 只有同一调用栈里刚被 B1 拦过回拉的玩家才拦（同 tick 标记跟随）。
     */
    public static boolean shouldBlockZeroMotion(ServerPlayer player, double x, double y, double z) {
        if (!MOBILITY) {
            return false;
        }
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
        if (!MOBILITY) {
            return false;
        }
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
        return owner instanceof ServerPlayer player && isProtectedPlayer(player);
    }

    // ---------------------------------------------------------------- B0 位置合法性（永恒之爱移植）

    /** 世界边界（与原版传送门/反作弊一致的量级）。 */
    private static final double COORD_LIMIT = 3.0E7D;
    /** Y 合法性余量。 */
    private static final double Y_MARGIN = 64.0D;

    /**
     * B0 判定：是否拦截这次把实体写到「非法坐标」的 {@code setPos / setPosRaw}。
     *
     * <p>非有限值 / 超出世界边界 / Y 越界的位置一律拒绝（原版自身从不写非法坐标；
     * 唯一写它们的场景就是传送篡改与坐标污染）。{@code level == null}（构造期）
     * 一律放行。</p>
     *
     * <p>移植自永恒之爱 EntityMixin.setPosRaw / setPos 合法性校验。</p>
     */
    public static boolean shouldBlockInvalidPosition(ServerPlayer player, double x, double y, double z) {
        if (!MOBILITY) {
            return false;
        }
        if (!isProtectedPlayer(player)) {
            return false;
        }
        var level = player.level();
        if (level == null) {
            return false;
        }
        if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Math.abs(x) < COORD_LIMIT && Math.abs(z) < COORD_LIMIT
                && y >= level.getMinBuildHeight() - Y_MARGIN
                && y <= level.getMaxBuildHeight() + Y_MARGIN) {
            return false;
        }
        return true;
    }
}
