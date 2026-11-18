package committee.nova.mods.avaritia.ward;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 血量层防护：受保护实体的血量由本模组<b>裁定</b>。
 *
 * <h3>两种工作模式</h3>
 * <table border="1">
 *   <caption>由 {@link InfinityWard#HEALTH_AUTHORITY} 切换</caption>
 *   <tr><th>模式</th><th>语义</th><th>适用</th></tr>
 *   <tr><td><b>权威（默认）</b></td>
 *       <td>血量恒等于本模组维护的真相值；外部「写低」在入口就被拒绝，残余脏值下一 tick 抹平。
 *           判断依据<b>不读 {@code getHealth()}</b>，因为它可能被覆写成常量。</td>
 *       <td>四件套佩戴者</td></tr>
 *   <tr><td>地板（旧）</td>
 *       <td>允许掉血，只在血量 ≤0 时回补到上一 tick 快照。</td>
 *       <td>关闭权威时的回落路径</td></tr>
 * </table>
 *
 * <h3>为什么必须换掉「读 {@code getHealth()}」</h3>
 * <p>旧实现用 {@code entity.getHealth()} 判断「现在血量是否健康」：</p>
 * <pre>
 * float health = entity.getHealth();
 * if (health > 0.0F) { LAST_HEALTH.put(id, health); return false; }   // 刷新快照
 * </pre>
 * <p>一旦有模组把 {@code getHealth()} 覆写成恒返回 {@code 0}（不改字段，只改读数），
 * 这个分支<b>永远进不来</b>，快照从此冻结在上一次的正常值。之后快照一旦被
 * {@link #forget} 清掉，回补目标退化成 {@code max(MIN_HEALTH, getMaxHealth())}，
 * 表现就是「血量卡在 1 点、像半颗心，怎么治都上不去」。</p>
 *
 * <p>所以本类一律从<b>同步槽的存储值</b>（{@link SyncedDataAccess#storedFloat}）取原始血量——
 * 那才是真正会被同步给客户端、会被渲染的值。</p>
 *
 * <h3>三层分工（沿用原有设计）</h3>
 * <ul>
 *   <li>{@link #shouldBlockSetHealth} —— 守 {@code LivingEntity.setHealth(float)} 入口；</li>
 *   <li>{@link #shouldBlockHealthSlot} —— 守 {@code SynchedEntityData.set(...)} 血量同步槽；</li>
 *   <li>{@link #floor} —— 每 tick 驱动：权威模式下抹平脏值，地板模式下事后回补。</li>
 * </ul>
 */
public final class HealthWard {

    /** 快照下限：即便快照丢失，也不会回补成 0。 */
    private static final float MIN_HEALTH = 1.0F;

    /** 上一 tick 的正常血量快照，只在血量健康时刷新。 */
    private static final Map<UUID, Float> LAST_HEALTH = new ConcurrentHashMap<>();

    /**
     * 权威血量：受保护实体的「真相」。
     *
     * <p>只有本类会写它。外部写入既不读也不信——它们只会在下一 tick 被抹平。</p>
     */
    private static final Map<UUID, Float> SHADOW = new ConcurrentHashMap<>();

    /**
     * Only the trusted repair path may pass our own write guards. The owner identity
     * prevents one entity's repair from becoming a general write bypass.
     */
    private static final ThreadLocal<LivingEntity> TRUSTED_WRITER = new ThreadLocal<>();
    private static final ThreadLocal<Integer> TRUSTED_DEPTH = ThreadLocal.withInitial(() -> 0);

    private HealthWard() {
    }

    static void runTrustedWrite(LivingEntity owner, Runnable write) {
        int depth = TRUSTED_DEPTH.get();
        LivingEntity previous = TRUSTED_WRITER.get();
        TRUSTED_DEPTH.set(depth + 1);
        TRUSTED_WRITER.set(owner);
        try {
            write.run();
        } finally {
            if (depth == 0) {
                TRUSTED_WRITER.remove();
                TRUSTED_DEPTH.remove();
            } else {
                TRUSTED_DEPTH.set(depth);
                TRUSTED_WRITER.set(previous);
            }
        }
    }

    private static boolean isTrustedWrite(LivingEntity owner) {
        return TRUSTED_DEPTH.get() > 0 && TRUSTED_WRITER.get() == owner
                && InfinityWard.isProtected(owner);
    }

    // ------------------------------------------------------------------ 写入守卫

    /**
     * 是否拦下这次 {@code setHealth} 写入。
     *
     * <p>拦下后血量保持原值 —— 这是「已适应档」的语义，与压到 1 点的「未适应档」不同。</p>
     *
     * <p><b>读档期间必须放行。</b>{@code Entity.load(CompoundTag)} →
     * {@code LivingEntity.readAdditionalSaveData} 里会调 {@code setHealth}。
     * 此时实体刚刚从 NBT 造出来，{@code tickCount == 0}，背包/连接都还没建好。
     * 如果这里拦下，玩家就会以 0 血进入登录流程，后续任何事件监听器拿到未初始化对象就抛异常：</p>
     * <pre>
     * ReportedException: Loading entity NBT
     *   at Entity.m_20258_(load) → PlayerList.m_11224_
     * → Couldn't place player in world（连接丢失）
     * </pre>
     * <p>放行之后血量确实是 0，但进入世界的第一个 tick {@link #floor} 会把它抬到
     * 权威值（此时还没有快照），所以不会卡死在 0 血。</p>
     */
    public static boolean shouldBlockSetHealth(LivingEntity entity, float newHealth) {
        if (isTrustedWrite(entity)) {
            return false;
        }
        // A5 治疗抑制：优先级最高，且只拦「正向」写入。
        // 被寰宇剑砍过的目标在 3 秒内任何补血都会被拒绝，但掉血不受影响，
        // 不会变成打不死的怪。放在最前面是因为它针对的是"外部模组事后救场"。
        if (newHealth > entity.getHealth() && InfinityStrike.isHealingSuppressed(entity)) {
            return true;
        }
        // 权威 + 满血锁：受保护实体不接受任何「把血量写低」的写入。
        //
        // 这是权威模式的支点：不是事后回补，而是当场拒绝。
        // 必须排在下面 `HEALTH_WARD` 与 `newHealth > 0` 两道旧闸之前，
        // 否则降血写入会先被 `newHealth > 0.0F` 放行掉。
        //
        // 用 `< getMaxHealth()` 而不是 `< 当前血量`：上限才是权威值。
        // 上限为 0（被别的模组压过）时不拦，交给 guardMaxHealth 先修上限。
        if (InfinityWard.HEALTH_AUTHORITY && InfinityWard.HEALTH_FULL_LOCK
                && entity.tickCount > 0
                && newHealth < entity.getMaxHealth()
                && InfinityWard.isProtected(entity)) {
            return true;
        }
        if (!InfinityWard.HEALTH_WARD) {
            return false;
        }
        // 只拦致死写入。正常掉血、治疗、脱战回血一律放行。
        if (newHealth > 0.0F) {
            return false;
        }
        // 读档 / 构造期：tickCount == 0，一律放行（见方法注释）
        if (entity.tickCount <= 0) {
            return false;
        }
        return InfinityWard.isProtected(entity);
    }

    /**
     * 是否是"把血量写成 0"的同步槽写入。
     *
     * <p>不用 accessor 常量比对，改用<b>值匹配</b>：写入前旧值等于实体当前血量
     * → 该槽就是血量槽。这样不依赖 {@code DATA_HEALTH_ID} 的访问权限，也不会误伤其它 Float 同步数据。</p>
     */
    public static boolean shouldBlockHealthSlot(LivingEntity owner, float oldValue, float newValue) {
        if (isTrustedWrite(owner)) {
            return false;
        }
        // A5 治疗抑制：只拦正向写入（这里没有 entity.getHealth() 可用，
        // 用 oldValue 作为"写入前血量"的等价量）。
        if (newValue > oldValue && InfinityStrike.isHealingSuppressed(owner)) {
            return true;
        }
        // 权威 + 满血锁（同步槽版本）。
        //
        // 判据刻意不碰 `owner.getHealth()`：那个读数可能整个是个谎。
        // 改判「槽里当前装的就是上限，而这次要把它写低」——
        // 只有血量槽会同时满足这两条，其它 Float 同步数据不会。
        if (InfinityWard.HEALTH_AUTHORITY && InfinityWard.HEALTH_FULL_LOCK
                && owner.tickCount > 0
                && newValue < owner.getMaxHealth()
                && Math.abs(oldValue - owner.getMaxHealth()) <= 1.0E-4F
                && InfinityWard.isProtected(owner)) {
            return true;
        }
        if (!InfinityWard.HEALTH_WARD) {
            return false;
        }
        if (newValue > 0.0F) {
            return false;
        }
        // 读档 / 构造期同样放行
        if (owner.tickCount <= 0) {
            return false;
        }
        if (Math.abs(oldValue - owner.getHealth()) > 1.0E-4F) {
            return false;
        }
        return InfinityWard.isProtected(owner);
    }

    // ------------------------------------------------------------------ 每 tick 驱动

    /**
     * 每 tick 对佩戴者调用一次。
     *
     * <p>权威模式下走 {@link #heartbeat}；否则回落成旧的地板逻辑。</p>
     *
     * @return true = 本 tick 写过血量
     */
    public static boolean floor(LivingEntity entity) {
        if (!InfinityWard.isProtected(entity)) {
            // 不是佩戴者：顺手清掉快照，避免 UUID 长期驻留
            LAST_HEALTH.remove(entity.getUUID());
            SHADOW.remove(entity.getUUID());
            return false;
        }

        if (InfinityWard.HEALTH_AUTHORITY) {
            return heartbeat(entity);
        }

        // ---- 以下为关闭权威时的回落路径 ----
        if (!InfinityWard.HEALTH_FLOOR) {
            return false;
        }

        // 读源已修正：用同步槽的原始值，而不是可能撒谎的 getHealth()
        float health = rawHealth(entity);
        if (health > 0.0F) {
            LAST_HEALTH.put(entity.getUUID(), health);
            return false;
        }

        Float last = LAST_HEALTH.get(entity.getUUID());
        float target = last == null
                ? Math.max(MIN_HEALTH, entity.getMaxHealth())
                : Math.max(MIN_HEALTH, last);
        entity.setHealth(target);
        entity.deathTime = 0;
        entity.hurtTime = 0;
        return true;
    }

    /**
     * 心泵：把权威血量写回实体。
     *
     * <p>与旧地板的本质差别：</p>
     * <ul>
     *   <li>数据来源是我们自己的 {@link #SHADOW}，不是实体的自报值；</li>
     *   <li>外部写入不会被"接受 → 修回来"，而是下一 tick 直接覆盖，<b>不累积</b>；</li>
     *   <li>回补值恒等于真相值，不会退化成 {@code MIN_HEALTH}，所以不会出现「半颗心」。</li>
     * </ul>
     */
    private static boolean heartbeat(LivingEntity entity) {
        UUID id = entity.getUUID();
        float max = entity.getMaxHealth();
        // 上限还没修好（被压到 ≤0）时写血量没有意义，交给 guardMaxHealth 先修
        if (!(max > 0.0F)) {
            return false;
        }

        float target;
        if (InfinityWard.HEALTH_FULL_LOCK) {
            target = max;
        } else {
            // 非满血锁：沿用快照，但夹在 [MIN_HEALTH, max] 之间
            Float prev = SHADOW.get(id);
            target = prev == null ? Math.max(MIN_HEALTH, max)
                                  : Math.max(MIN_HEALTH, Math.min(prev, max));
        }

        SHADOW.put(id, target);
        // 兼容 FieldWard.lastKnown / 旧的降幅计算
        LAST_HEALTH.put(id, target);

        // setHealth can be rejected by this class's own guards (and direct field writes
        // never go through it). Always repair the physical synced value and verify it.
        if (!HealthConsistency.forceStore(entity, target)) {
            entity.setHealth(target);
        }
        // 死亡动画起步的状态一并清掉，否则客户端仍会播死亡动作
        entity.deathTime = 0;
        entity.hurtTime = 0;
        return true;
    }

    /**
     * 读「原始血量」。
     *
     * <p>优先读同步槽的存储值（{@code DataItem.value}），因为那才是真正会被同步、
     * 会被客户端渲染的值。读不到才退回 {@code getHealth()}。</p>
     *
     * <p><b>这个方法存在的唯一理由</b>：{@code getHealth()} 是虚方法，可能被覆写成常量；
     * 而同步槽是字段，覆写不了。</p>
     */
    public static float rawHealth(LivingEntity entity) {
        try {
            Float stored = SyncedDataAccess.storedFloat(entity.getEntityData(), LivingEntity.DATA_HEALTH_ID);
            if (stored != null) {
                return stored;
            }
        } catch (Throwable ignored) {
            // 反射失败不影响主流程
        }
        return entity.getHealth();
    }

    // ------------------------------------------------------------------ 主动回血

    /**
     * 主动回血（轮盘模组"反转再生"的同款做法）。
     *
     * <h3>为什么不依赖原版饱食度回血</h3>
     * <p>原版 {@code FoodData.tick} 要求 {@code player.isHurt()}（即 {@code hurtTime > 0}）才回血。
     * 而本模组为了消除"零伤害却红屏"，在 {@code InfinityHandler.onLivingDamage} 里把
     * {@code hurtTime} 清零，于是穿戴者永远不满足这个条件——饱食度回血彻底不触发。
     * 与其改上游的受击表现，不如自己补一条独立的回血通道。</p>
     *
     * <p>四个参数全部可在「模组配置 → 无尽套防护」里改，也支持 JVM 参数覆盖：</p>
     * <ul>
     *   <li>{@code ward_regen_enabled} —— 总开关</li>
     *   <li>{@code ward_regen_interval} —— 间隔 tick，1 = 每 tick 都回（最快就是每 tick 回满）</li>
     *   <li>{@code ward_regen_amount} —— 固定模式下每次回多少点</li>
     *   <li>{@code ward_regen_use_percent} + {@code ward_regen_percent} —— 按最大血量百分比回</li>
     * </ul>
     *
     * @return true = 本 tick 回了血
     */
    public static boolean regenerate(LivingEntity entity) {
        if (!committee.nova.mods.avaritia.init.config.ModConfig.wardRegenEnabled.get()) {
            return false;
        }
        if (!InfinityWard.isProtected(entity)) {
            return false;
        }
        float max = entity.getMaxHealth();
        float current = rawHealth(entity);
        // 已经死了（≤0）交给地板层，这里只负责"活着往上补"
        if (current <= 0.0F || current >= max) {
            return false;
        }
        int interval = Math.max(1, committee.nova.mods.avaritia.init.config.ModConfig.wardRegenInterval.get());
        if (entity.tickCount % interval != 0) {
            return false;
        }
        float amount;
        if (committee.nova.mods.avaritia.init.config.ModConfig.wardRegenUsePercent.get()) {
            amount = (float) (max
                    * committee.nova.mods.avaritia.init.config.ModConfig.wardRegenPercent.get() / 100.0D);
        } else {
            amount = (float) (double) committee.nova.mods.avaritia.init.config.ModConfig.wardRegenAmount.get();
        }
        if (amount <= 0.0F) {
            return false;
        }
        entity.heal(amount);
        return true;
    }

    /** 供领域防护读取：权威血量优先，其次上一 tick 快照。 */
    public static float lastKnown(LivingEntity entity) {
        Float shadow = SHADOW.get(entity.getUUID());
        if (shadow != null) {
            return shadow;
        }
        Float last = LAST_HEALTH.get(entity.getUUID());
        return last == null ? rawHealth(entity) : last;
    }

    /** 供权威判定读取：当前真相值；没有则返回 -1。 */
    public static float shadowOf(LivingEntity entity) {
        Float v = SHADOW.get(entity.getUUID());
        return v == null ? -1.0F : v;
    }

    // ---------------------------------------------------------- 最大血量防护

    /** 最大血量基线（{@code Attributes.MAX_HEALTH} 的 baseValue）。 */
    private static final Map<UUID, Double> MAX_HEALTH_BASE = new ConcurrentHashMap<>();

    /**
     * 最大血量防护：<b>降低的拦、增加（提升）的放行</b>。
     *
     * <p>为什么要单独一层：血量地板只能把当前血量拉回来，如果 {@code MAX_HEALTH} 被压成 1，
     * 地板补到 1 就等于满血，整条防护链白做。恶意模组把上限写到 0/1 是最省事的做法。</p>
     *
     * <p>语义与轮盘一致：</p>
     * <ul>
     *   <li>上限<b>升高</b>（装备套装加成、药水、命令）→ 接受并刷新基线，正常玩法不受影响；</li>
     *   <li>上限<b>降低</b> → 恢复到基线。</li>
     * </ul>
     *
     * <p>只改 {@code baseValue}，不动 modifier —— 避免误伤护甲韧性和其它来源的加成。</p>
     *
     * @return true = 本 tick 做过恢复
     */
    public static boolean guardMaxHealth(LivingEntity entity) {
        if (!InfinityWard.MAX_HEALTH_WARD) {
            return false;
        }
        if (!InfinityWard.isProtected(entity)) {
            MAX_HEALTH_BASE.remove(entity.getUUID());
            return false;
        }
        AttributeInstance attr = entity.getAttribute(Attributes.MAX_HEALTH);
        if (attr == null) {
            return false;
        }
        double base = attr.getBaseValue();
        Double snapshot = MAX_HEALTH_BASE.get(entity.getUUID());
        if (snapshot == null || base > snapshot + 1.0E-4D) {
            // 首次记录，或上限被提升 → 放行并刷新基线
            MAX_HEALTH_BASE.put(entity.getUUID(), base);
            return false;
        }
        if (base < snapshot - 1.0E-4D) {
            // 上限被压低 → 恢复
            attr.setBaseValue(snapshot);
            return true;
        }
        return false;
    }

    /** 供读侧守卫使用：读数下限。 */
    public static float readFloor() {
        return MIN_HEALTH;
    }

    /** 玩家下线时清理。 */
    public static void forget(UUID id) {
        LAST_HEALTH.remove(id);
        SHADOW.remove(id);
        MAX_HEALTH_BASE.remove(id);
    }
}
