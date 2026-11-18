package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 血量读数一致性守卫：保证 {@code getHealth()} 和同步槽说的是同一件事。
 *
 * <h2>守什么问题</h2>
 * <p>有些实现会让 {@code getHealth()} <b>恒定地</b>返回一个被外部记录、只减不增的值，
 * 而不是同步槽里真正的血量。常见做法：</p>
 * <ol>
 *   <li>运行时改写 {@code getHealth()} 的字节码，在 {@code freturn} 前插入
 *       {@code Math.min(原返回值, 外部表里的值)}；</li>
 *   <li>把 {@code getHealth()} 覆写成读某个静态 Map；</li>
 *   <li>直接把 {@code getHealth()} 写成返回常量。</li>
 * </ol>
 * <p>后果一致：往同步槽写满血<b>看起来成功</b>，但所有读 {@code getHealth()} 的逻辑
 * （AI 目标筛选、死亡判定、客户端渲染、我们自己的心跳）拿到的仍是被压低的旧值，
 * 血量上限被锁在一个永远不回弹的数字上。</p>
 *
 * <h2>怎么守</h2>
 * <p>不猜对方用哪种做法，只做一件事：</p>
 * <blockquote>
 *   每 tick 读一次<b>同步槽的存储值</b>（{@code DataItem.value}，字段，覆写不了），
 *   与 {@code getHealth()} 比对。读数明显低于槽值 → 判定读数在撒谎 → 以槽值为真值纠正。
 * </blockquote>
 *
 * <p>同步槽才是「这个实体还有多少血」的权威：它会被同步给客户端、被渲染、被存档。
 * {@code getHealth()} 只是个读取器。</p>
 *
 * <p>判据只有一条：<b>槽值与读数不一致</b>。任何让读数撒谎的实现都命中，
 * 正常实现永远一致所以永不命中。不含任何模组名、类名、字段名。</p>
 */
public final class HealthConsistency {

    /** 判定不一致的容差。浮点槽经过一次编码/解码，留一点余量。 */
    private static final float EPS = 1.0E-3F;

    /** 连续不一致多少 tick 之后才干预，避免正常的瞬时误差。 */
    private static final int TOLERANCE_TICKS = 3;

    /** 实体 UUID → 连续不一致的 tick 数。 */
    private static final Map<UUID, Integer> DRIFT = new ConcurrentHashMap<>();

    /** 已告警过的实体，避免每 tick 刷屏。 */
    private static final Map<UUID, Boolean> REPORTED = new ConcurrentHashMap<>();

    /** 诊断开关：系统属性 {@code -Davaritia.ward.diag=true} 打开。 */
    private static final boolean DIAG = Boolean.getBoolean("avaritia.ward.diag");

    /** 诊断日志节流。 */
    private static final Map<UUID, Long> DIAG_LAST = new ConcurrentHashMap<>();

    // ---- 反射字段（静态初始化时解析一次）----
    private static final Field ITEMS_BY_ID;
    private static final Field DATA_ITEM_VALUE;
    private static final Field DATA_ITEM_DIRTY;
    private static final Field DATA_IS_DIRTY;

    static {
        ITEMS_BY_ID = findField(SynchedEntityData.class, "itemsById", "f_135345_");
        DATA_IS_DIRTY = findField(SynchedEntityData.class, "isDirty", "f_135348_");

        Class<?> dataItem = null;
        try {
            for (Class<?> inner : SynchedEntityData.class.getDeclaredClasses()) {
                if (inner.getSimpleName().equals("DataItem")) {
                    dataItem = inner;
                    break;
                }
            }
        } catch (Throwable ignored) {
            // 保持 null
        }
        DATA_ITEM_VALUE = dataItem == null ? null : findField(dataItem, "value", "f_135397_");
        DATA_ITEM_DIRTY = dataItem == null ? null : findField(dataItem, "dirty", "f_135398_");
    }

    private HealthConsistency() {
    }

    /**
     * 找字段。
     *
     * <p>字段名从 {@code .class} 字节里解析（见 {@link ReflectAccess#fieldsOf}），
     * 不经 {@code Class} 的反射缓存——那个缓存可以被替换成空数组，
     * 之后 {@code getDeclaredField} 全部失败且不报错。</p>
     */
    private static Field findField(Class<?> owner, String... names) {
        for (ReflectAccess.FieldInfo fi : ReflectAccess.fieldsOf(owner)) {
            for (String n : names) {
                if (fi.name().equals(n)) {
                    try {
                        Field f = owner.getDeclaredField(n);
                        f.setAccessible(true);
                        return f;
                    } catch (Throwable ignored) {
                        // 拿不到 Field 对象就跳过（public 字段下面的直接读也能成功）
                    }
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 对外入口

    /**
     * 每 tick 对受保护实体调用一次。
     *
     * @return true = 检测到读数撒谎并已纠正
     */
    public static boolean verify(LivingEntity entity) {
        if (!InfinityWard.HEALTH_AUTHORITY || entity == null) {
            return false;
        }
        if (entity.level().isClientSide()) {
            return false;
        }
        UUID id = entity.getUUID();
        if (!InfinityWard.isProtected(entity)) {
            DRIFT.remove(id);
            REPORTED.remove(id);
            return false;
        }

        Float stored = storedHealth(entity);
        float reported = entity.getHealth();
        float max = entity.getMaxHealth();

        // ---- 诊断：每 tick 打一次真实数值（仅在调试开关打开且值异常时）----
        if (DIAG && (reported < max - 0.01F || stored == null || stored < max - 0.01F)) {
            Long last = DIAG_LAST.get(id);
            long now = entity.level().getGameTime();
            if (last == null || now - last >= 20L) {
                DIAG_LAST.put(id, now);
                Const.LOGGER.debug("[尾杀诊断] {} 读数={} 槽={} 上限={} deathTime={} dead={} 移除={} tickCount={}",
                        entity.getName().getString(), reported, stored, max,
                        entity.deathTime, entity.dead, entity.isRemoved(), entity.tickCount);
            }
        }

        boolean collapsed = reported < max * 0.5F && max > 0.0F;
        boolean mismatch = stored != null && stored - reported > EPS;

        // Full-lock semantics: a lower external value is never allowed to persist while
        // waiting for a tolerance window. Full lock means zero accepted degradation.
        if (InfinityWard.HEALTH_FULL_LOCK && max > 0.0F
                && (collapsed || mismatch
                || stored != null && stored < max - EPS
                || reported < max - EPS)) {
            float target = Math.max(1.0F, max);
            forceStore(entity, target);
            entity.setHealth(target);
            entity.deathTime = 0;
            entity.hurtTime = 0;
            if (REPORTED.putIfAbsent(id, Boolean.TRUE) == null) {
                Const.LOGGER.info("血量防护: {} 检测到外部低血量（读数={} 槽={} 上限={}），恢复后真实槽={}",
                        entity.getName().getString(), reported, stored, max, storedHealth(entity));
            }
            return true;
        }

        if (collapsed || mismatch) {
            int n = DRIFT.merge(id, 1, Integer::sum);
            if (n < TOLERANCE_TICKS) {
                return false;                   // 先观察几个 tick
            }
            if (REPORTED.putIfAbsent(id, Boolean.TRUE) == null) {
                Const.LOGGER.debug("血量一致性: {} 读数 {} / 槽 {} / 上限 {}，判定血量被外部压低，开始纠正",
                        entity.getName().getString(), reported, stored, max);
            }
            // 以「上限」为真值：它是最不可能被改动的量
            float target = Math.max(1.0F, max);
            forceStore(entity, target);
            entity.setHealth(target);
            entity.deathTime = 0;
            entity.hurtTime = 0;
            return true;
        }

        DRIFT.remove(id);
        return false;
    }

    /** 直接读同步槽里的原始血量；读不到返回 {@code null}。 */
    public static Float storedHealth(LivingEntity entity) {
        // Read the physical DataItem value first. The public get() path is useful as a
        // fallback, but its return can be redirected by another runtime transformer.
        Float raw = committee.nova.mods.avaritia.ward.SyncedDataAccess.storedFloat(
                entity.getEntityData(), LivingEntity.DATA_HEALTH_ID);
        if (raw != null) {
            return raw;
        }
        try {
            return entity.getEntityData().get(LivingEntity.DATA_HEALTH_ID);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 硬纠正：把权威值写进同步槽。
     *
     * <p>优先走<b>公开 API</b> {@code entityData.set(DATA_HEALTH_ID, value)}——
     * 这是原版 {@code setHealth} 内部用的同一条路，不依赖任何私有字段名，
     * 也不会因为同步数据对象的类被换掉而错位。</p>
     *
     * <p>反射直写 {@code DataItem.value} 作为后备：只有当 {@code set} 抛异常
     * （例如被别的 Mixin 拦下）才启用。</p>
     *
     * @return true = 写入成功
     */
    public static boolean forceStore(LivingEntity entity, float value) {
        // Preferred path: the public setter, opened only for this exact owner while our
        // own write guards are active. Public success is not trusted by itself.
        try {
            HealthWard.runTrustedWrite(entity, () -> {
                entity.getEntityData().set(LivingEntity.DATA_HEALTH_ID, Float.valueOf(value));
            });
        } catch (Throwable ignored) {
            // The reflective fallback below is still attempted.
        }
        if (isStored(entity, value)) {
            return true;
        }

        if (ITEMS_BY_ID == null || DATA_ITEM_VALUE == null) {
            return false;
        }
        try {
            Object data = entity.getEntityData();
            Object map = ITEMS_BY_ID.get(data);
            if (!(map instanceof Map<?, ?> items)) {
                return false;
            }
            Object item = items.get(LivingEntity.DATA_HEALTH_ID.getId());
            if (item == null) {
                return false;
            }
            DATA_ITEM_VALUE.set(item, Float.valueOf(value));
            if (DATA_ITEM_DIRTY != null) {
                DATA_ITEM_DIRTY.setBoolean(item, true);
            }
            if (DATA_IS_DIRTY != null) {
                DATA_IS_DIRTY.setBoolean(data, true);
            }
        } catch (Throwable ignored) {
            return false;
        }
        // Verify against the physical value, not against a method return or setter result.
        return isStored(entity, value);
    }

    private static boolean isStored(LivingEntity entity, float value) {
        Float current = storedHealth(entity);
        return current != null && Math.abs(current - value) <= EPS;
    }

    public static void forget(UUID id) {
        DRIFT.remove(id);
        REPORTED.remove(id);
    }
}
