package committee.nova.mods.avaritia.ward;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 生命期判定（自永恒之爱 LifecycleProtection / CoreHooks 移植）。
 *
 * <h2>三个判定</h2>
 * <ul>
 *   <li>{@link #isLifecycleProtected(Entity)} —— 实体正处于「正常的生命期事件」中：
 *       移除原因已是销毁类（正在走死亡/销毁流程）或跨维度过渡窗口。
 *       此时各修复层一律让行，不与正常流程对抗；</li>
 *   <li>{@link #isProtectedLiving(Entity)} —— 防护对象本体：LivingEntity + 四件套穿齐
 *       + 不处于生命期保护窗口；</li>
 *   <li>{@link #shouldBlockRemoval(Entity, Entity.RemovalReason)} —— 移除拦截收口：
 *       受保护 &amp;&amp;（原因空 / 销毁类 / 不可信栈）。「原因非销毁 + 可信栈」
 *       = 正常跨维度 / 卸载 / 重生流程，放行。</li>
 * </ul>
 *
 * <h2>判定缓存</h2>
 * <p>{@link #isProtectedLiving} 带 10 tick 缓存（CoreHooks.Protection 同款）：
 * 四件套扫描每 tick 一次足够，避免在热路径上反复扫装备。</p>
 */
public final class LifecycleWard {

    /** 判定缓存有效期（tick）。 */
    private static final int CACHE_TICKS = 10;

    private static final class Protection {
        final boolean value;
        final int tick;

        Protection(boolean value, int tick) {
            this.value = value;
            this.tick = tick;
        }
    }

    private static final Map<UUID, Protection> CACHE = new ConcurrentHashMap<>();

    /** 重入闸：缓存计算内部再触发判定（如 getMaxHealth 被改写）时不再递归。 */
    private static final ThreadLocal<Boolean> COMPUTING = ThreadLocal.withInitial(() -> false);

    private LifecycleWard() {
    }

    public static void forget(UUID id) {
        CACHE.remove(id);
    }

    public static void forgetAll() {
        CACHE.clear();
    }

    /** 实体是否处于正常生命期事件（销毁流程 / 维度过渡）中——修复层此时让行。 */
    public static boolean isLifecycleProtected(Entity entity) {
        if (entity == null) {
            return false;
        }
        Entity.RemovalReason reason = entity.getRemovalReason();
        if (reason != null && reason.shouldDestroy()) {
            return true;
        }
        return InfinityWard.DIM_WARD && DimensionTransitionWard.isTransitioning(entity);
    }

    /** 防护对象：LivingEntity + 四件套穿齐 + 不处于生命期保护窗口。 */
    public static boolean isProtectedLiving(Entity entity) {
        if (!(entity instanceof LivingEntity living)) {
            return false;
        }
        if (isLifecycleProtected(living)) {
            return false;
        }
        return computeProtected(living);
    }

    /** 玩家下线 / 维度清理时由 DimensionTransitionWard 等调用。 */
    private static boolean computeProtected(LivingEntity living) {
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

    /**
     * 移除拦截收口（移植自永恒之爱 LifecycleProtection.shouldBlockRemoval）。
     *
     * <p>受保护 &amp;&amp;（原因空 || 销毁类原因 || 不可信栈）→ 拦截。
     * 「非销毁原因 + 可信栈」是正常跨维度 / 卸载 / 重生，必须放行。</p>
     */
    public static boolean shouldBlockRemoval(Entity entity, Entity.RemovalReason reason) {
        if (PlayerLogoutContext.allowsRemoval(entity, reason)) {
            return false;
        }
        if (!isProtectedLiving(entity)) {
            return false;
        }
        if (reason == null) {
            return true;
        }
        if (reason.shouldDestroy()) {
            return true;
        }
        return StackWard.isUntrustedStack();
    }
}
