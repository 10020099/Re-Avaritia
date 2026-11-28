package committee.nova.mods.avaritia.core.launch;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import committee.nova.mods.avaritia.ward.PlayerLogoutContext;
import committee.nova.mods.avaritia.ward.StackWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 字节码层守卫的运行时判定钩子（自永恒之爱 CoreHooks 移植）。
 *
 * <p>被 {@link WardLateLaunchPlugin} / {@link WardAccessGuard} 注入到
 * {@code Entity / LivingEntity} 方法头的守卫调用。设计约束：</p>
 * <ul>
 *   <li><b>可能被极早调用</b>（类加载探针、其它 transformer 的测试调用）——全程 try-catch，
 *       任何失败返回「不受保护」；</li>
 *   <li><b>热路径</b>（getHealth 每 tick 多次）——判定带 10 tick 缓存 + 重入闸；</li>
 *   <li>判定只认「四件套穿齐」这一个通用事实，不出现任何第三方模组名。</li>
 * </ul>
 *
 * <p>整层可用 {@code -Davaritia.ward.byte=false} 关掉（见 {@link #byteWardEnabled()}）。</p>
 */
public final class WardByteHooks {

    /** 判定缓存有效期（tick）。 */
    private static final int CACHE_TICKS = 10;

    /** 受保护血量兜底值（与永恒之爱默认一致）。 */
    private static final float DEFAULT_HEALTH = 20.0F;

    private static final class Protection {
        final boolean value;
        final int tick;

        Protection(boolean value, int tick) {
            this.value = value;
            this.tick = tick;
        }
    }

    private static final Map<UUID, Protection> CACHE = new ConcurrentHashMap<>();

    /** 重入闸：缓存计算内部再触发本判定时不再递归。 */
    private static final ThreadLocal<Boolean> COMPUTING = ThreadLocal.withInitial(() -> false);

    private WardByteHooks() {
    }

    /** 字节码层整层开关（JVM 参数 / 超级防御分层）。 */
    public static boolean byteWardEnabled() {
        try {
            return InfinityWard.BYTE_WARD;
        } catch (Throwable ignored) {
            // InfinityWard 还没初始化（极早期调用）→ 读 JVM 参数兜底
            String v = System.getProperty("avaritia.ward.byte");
            if (v != null) {
                return Boolean.parseBoolean(v.trim());
            }
            String superDefense = System.getProperty("avaritia.ward.super_defense");
            return superDefense == null || Boolean.parseBoolean(superDefense.trim());
        }
    }

    public static void forget(UUID id) {
        CACHE.remove(id);
    }

    public static void forgetAll() {
        CACHE.clear();
    }

    /**
     * 实体方法守卫（getHealth / getMaxHealth / isDeadOrDying 用）：
     * LivingEntity + 四件套穿齐（带缓存，<b>不查</b>生命期窗口——血量读数在任何时候都不该撒谎）。
     */
    public static boolean isProtectedEntity(Entity entity) {
        try {
            if (!byteWardEnabled()) {
                return false;
            }
            return entity instanceof LivingEntity living && cachedProtected(living);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 生命期方法守卫（isAlive / isRemoved / getRemovalReason 用）：
     * LivingEntity + 四件套穿齐 + <b>不处于正常生命期事件</b>（跨维度 / 销毁流程），
     * 保证维度切换等正常流程的读数保持真实。
     */
    public static boolean isProtectedLifecycleAccess(Object obj) {
        if (IN_GUARD.get()) {
            return false;
        }
        IN_GUARD.set(true);
        try {
            if (!byteWardEnabled()) {
                return false;
            }
            if (!(obj instanceof LivingEntity living)) {
                return false;
            }
            // 已确认断线且仅处于原版单次注销清理：保留真实原因供下层正确移出索引。
            // 不改变生命期保护判定本身，破坏性原因仍由各移除闸独立拦截。
            if (PlayerLogoutContext.isCleaning(living)) {
                return false;
            }
            // ★ 注意：isLifecycleProtected 内部会读 entity.getRemovalReason()，
            // 而 getRemovalReason 也被注入守卫 → 由 IN_GUARD 断掉递归。
            if (LifecycleWard.isLifecycleProtected(living)) {
                return false;
            }
            return cachedProtected(living);
        } catch (Throwable ignored) {
            return false;
        } finally {
            IN_GUARD.set(false);
        }
    }

    /**
     * 受保护血量读数（FLHUtil 等价物）：{@code max(1, 最大生命值)}。
     *
     * <p>注入到 {@code getHealth / getMaxHealth} 的守卫返回值，也用作调用点短路值。
     * 上限被压到 0 时也兜底 1。任何失败回 20（与永恒之爱的默认值一致）。</p>
     *
     * <p><b>重入安全</b>：上限从<b>属性表</b>直读（{@code getAttributeValue(MAX_HEALTH)}），
     * 与永恒之爱 {@code FLHUtil} 完全一致——<b>不</b>调 {@code getMaxHealth()}，
     * 因为后者也被我们注入了守卫，会再次进入本方法造成无限递归。</p>
     */
    public static float protectedHealth(LivingEntity living) {
        if (IN_GUARD.get()) {
            return DEFAULT_HEALTH;
        }
        IN_GUARD.set(true);
        try {
            float max = (float) living.getAttributeValue(
                    net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
            return max > 0.0F ? max : 1.0F;
        } catch (Throwable ignored) {
            return DEFAULT_HEALTH;
        } finally {
            IN_GUARD.set(false);
        }
    }

    /** 守卫重入标记：守卫内部再触发同一批被注入的方法时不再重复拦截/递归。 */
    private static final ThreadLocal<Boolean> IN_GUARD = ThreadLocal.withInitial(() -> false);

    /**
     * 字段写入守卫（引用类型：removalReason / position / blockPosition / chunkPosition）。
     *
     * <p>与永恒之爱一致的语义：受保护实体 + 不处于正常生命期事件 + 不可信调用栈
     * → 返回 true，由 {@link WardAccessGuard} 生成的分支跳过这次 PUTFIELD。</p>
     *
     * <p>栈形态 {@code (Object, Object)}：这两个参数只是为了让栈平衡，判定不看 value。</p>
     */
    public static boolean shouldBlockFieldRef(Object entity, Object value) {
        return shouldBlockVolatileWrite(entity);
    }

    /** 字段写入守卫（布尔类型：dead）。栈形态 {@code (Object, Z)}。 */
    public static boolean shouldBlockFieldBool(Object entity, boolean value) {
        return shouldBlockVolatileWrite(entity);
    }

    /** 字段写入守卫（整型：deathTime / hurtTime / hurtDuration）。栈形态 {@code (Object, I)}。 */
    public static boolean shouldBlockFieldInt(Object entity, int value) {
        return shouldBlockVolatileWrite(entity);
    }

    // ------------------------------------------------- 方法调用点守卫（永恒之爱 MethodRules）

    /**
     * 调用点判定：{@code getHealth / isDeadOrDying} 用。
     *
     * <p>被 {@link WardAccessGuard} 注入到所有类里对这两个方法的<b>调用点</b>：
     * 参数统一 {@code Object}（接收者），栈形态恒定，任意接收者类型都可通过校验。
     * 与永恒之爱 AccessTransformer 的 MethodRule 语义一致——受保护实体在<b>任何</b>
     * 调用方拿到的都是可信读数，无论调用方字节码被谁改过。</p>
     */
    public static boolean shouldGateHealth(Object obj) {
        try {
            if (!byteWardEnabled()) {
                return false;
            }
            return obj instanceof Entity entity && isProtectedEntity(entity);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 调用点判定：{@code isAlive / isRemoved / getRemovalReason} 用。
     *
     * <p>走生命期判定——正常跨维度 / 销毁流程里放行，其余情况对受保护实体给可信读数。</p>
     */
    public static boolean shouldGateLifecycle(Object obj) {
        try {
            if (!byteWardEnabled()) {
                return false;
            }
            return isProtectedLifecycleAccess(obj);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 调用点血量替换值：{@code max(1, 上限)}。
     *
     * <p>受保护实体读到多少血，由我们说了算，不再受调用方那层
     * {@code min(原值, 上限×(1−外部系数))} 压低。</p>
     */
    public static float forceHealth(Object obj) {
        try {
            if (obj instanceof LivingEntity living) {
                return protectedHealth(living);
            }
        } catch (Throwable ignored) {
            // 落到兜底
        }
        return DEFAULT_HEALTH;
    }

    // ---------------------------------------------------------------- 判定核心

    /** 是否跳过这次易变字段写入：受保护 + 不在生命期窗口 + 不可信栈。 */
    private static boolean shouldBlockVolatileWrite(Object obj) {
        try {
            if (!byteWardEnabled()) {
                return false;
            }
            // 不信任调用栈的写：只拦第三方模组，原版自身的写入照常
            if (!(obj instanceof LivingEntity living)) {
                return false;
            }
            if (LifecycleWard.isLifecycleProtected(living)) {
                return false;
            }
            return cachedProtected(living) && StackWard.isUntrustedStack();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean cachedProtected(LivingEntity living) {
        int tick = living.tickCount;
        UUID id = living.getUUID();
        Protection cached = CACHE.get(id);
        if (cached != null && tick >= cached.tick && tick - cached.tick < CACHE_TICKS) {
            return cached.value;
        }
        if (COMPUTING.get()) {
            return false;
        }
        COMPUTING.set(true);
        try {
            boolean value = InfinityWard.hasFullSet(living);
            CACHE.put(id, new Protection(value, tick));
            return value;
        } catch (Throwable ignored) {
            return false;
        } finally {
            COMPUTING.set(false);
        }
    }
}
