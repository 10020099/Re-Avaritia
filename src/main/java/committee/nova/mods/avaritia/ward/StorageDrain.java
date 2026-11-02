package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 超级攻击 L2 · 存储层直写 —— 打空「不在实体字段里」的血量。
 *
 * <h2>为什么要这一层</h2>
 * <p>有些目标把真实血量/死亡状态存在自己的容器里（典型形态：{@code Map<Entity, Float>}），
 * {@code LivingEntity.getHealth()} 只是表面值。只调 {@code setHealth(0)} 改的是表面，
 * 下一 tick 它按容器里的值把表面血量恢复——表现就是"血空了但不死"。</p>
 *
 * <h2>做法（复用现有扫描，不重写）</h2>
 * <p>用 {@link ReflectAccess#fieldsOf} 解析 {@code .class} 的字段表（跟
 * {@code KillFallback.findProbes}、{@code HealthConsistency} 同一个扫描器），
 * 挑出<b>类型是 {@code Map} 的字段</b>，逐个读出来，若其中<b>有以该实体为键的数字值</b>
 * 就把它写成 0。</p>
 *
 * <h2>自证（本层"做成没有"的判据）</h2>
 * <p>写前读一次、写后再读一次：<b>值确实从 &gt; 0 变成了 0</b> 才算 {@code VERIFIED}。
 * 这是纯本地闭环，不依赖对目标语义的任何猜测。</p>
 *
 * <h2>性能</h2>
 * <p>字段表扫描<b>按类缓存</b>（一个类只解析一次，与 {@code SuperAttack.MULTI_CACHE} 同做法）；
 * 每次攻击只是遍历缓存好的几个字段做 {@code containsKey}，微秒级。</p>
 */
public final class StorageDrain {

    private StorageDrain() {
    }

    /** 一个候选容器字段。 */
    private record Candidate(Field field, boolean statik) {
    }

    /** 类 → 该类的容器字段（不可变，线程安全缓存）。 */
    private static final Map<Class<?>, List<Candidate>> CACHE = new ConcurrentHashMap<>();

    /**
     * 尝试把「以该实体为键的容器数值」清零。
     *
     * @return true = 至少有一个容器里的值被本方法从 &gt; 0 改成了 0（自证成功）
     */
    public static boolean apply(LivingEntity victim) {
        if (victim == null) {
            return false;
        }
        List<Candidate> candidates;
        try {
            candidates = CACHE.computeIfAbsent(victim.getClass(), StorageDrain::scan);
        } catch (Throwable ignored) {
            return false;
        }
        if (candidates.isEmpty()) {
            return false;
        }
        boolean cleared = false;
        for (Candidate candidate : candidates) {
            try {
                Object raw = candidate.statik() ? candidate.field().get(null) : candidate.field().get(victim);
                if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) {
                    continue;
                }
                if (!map.containsKey(victim)) {
                    continue; // 这个容器不记这个实体
                }
                Object value = map.get(victim);
                if (!(value instanceof Number number)) {
                    continue; // 不是数字容器（可能是别的状态表）
                }
                float before = number.floatValue();
                if (!Float.isFinite(before) || before <= 0.0F) {
                    continue; // 已经是 0 或负数：不是我们要动的血量
                }
                // 保持原类型写入 0，避免 ClassCastException
                Object zero = (value instanceof Double) ? Double.valueOf(0.0D) : Float.valueOf(0.0F);
                putUnchecked(map, victim, zero);
                Object after = map.get(victim);
                if (after instanceof Number now && now.floatValue() == 0.0F) {
                    cleared = true;
                }
            } catch (Throwable ignored) {
                // 单个容器失败不影响其它容器
            }
        }
        return cleared;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void putUnchecked(Map map, Object key, Object value) {
        map.put(key, value);
    }

    // ---------------------------------------------------------------- 访问器分支

    /**
     * 访问器分支 —— 「血量被编码在目标自己的 Operator / 访问器里」的形态。
     *
     * <p>典型命中点：目标类上有一个接口类型的字段（如 {@code public Operator health}），
     * 接口只有唯一抽象方法且形参是 {@code Object[]}；调用
     * {@code operator.operate(key, 0.0f)} 就能把编码存储里的值写掉，
     * 其中 {@code key} 来自目标类上的 {@code String[]} 常量表（字段名编码）。</p>
     *
     * <p>探测完全复用 {@link KillFallback#findProbes} 与 {@link KillFallback#findKeys}
     * （同一套字段表扫描 + SAM 判定 + String[] 收集），这里只负责「组合调用 + 读回验证」。</p>
     *
     * @return true = 某个 key 真的让 {@code getHealth()} 归零（自证成功）
     */
    public static boolean applyProxy(LivingEntity victim) {
        if (victim == null) {
            return false;
        }
        Plan plan;
        try {
            plan = PROXY_CACHE.computeIfAbsent(victim.getClass(), c -> new Plan(
                    KillFallback.findProbes(c), KillFallback.findKeys(victim)));
        } catch (Throwable ignored) {
            return false;
        }
        if (plan.probes().isEmpty() || plan.keys().isEmpty()) {
            return false;
        }
        // 预算沿用既有配置（killProxyMaxAttempts，0 = 禁用代理分支）
        int budget = ModConfig.killProxyMaxAttempts.get();
        if (budget <= 0) {
            return false;
        }
        for (KillFallback.Probe probe : plan.probes()) {
            Object holder;
            try {
                holder = probe.getter().invoke(victim);
            } catch (Throwable ignored) {
                continue;
            }
            if (holder == null) {
                continue;
            }
            for (String key : plan.keys()) {
                if (--budget < 0) {
                    return false;
                }
                try {
                    probe.call().invoke(holder, new Object[]{key, Float.valueOf(0.0F)});
                } catch (Throwable ignored) {
                    continue; // 参数形状不对 / 内部拒绝：换下一个
                }
                try {
                    if (victim.getHealth() <= 0.0F) {
                        return true; // 自证：调用之后血量真的归零了
                    }
                } catch (Throwable ignored) {
                    return false;
                }
            }
        }
        return false;
    }

    /** 访问器方案缓存（类 → 探测结果）。 */
    private record Plan(List<KillFallback.Probe> probes, List<String> keys) {
    }

    private static final Map<Class<?>, Plan> PROXY_CACHE = new ConcurrentHashMap<>();

    /** 扫描一个类的全部 {@code Map} 字段（含父类链）。 */
    private static List<Candidate> scan(Class<?> type) {
        List<Candidate> out = new ArrayList<>(4);
        ClassLoader loader = type.getClassLoader();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (ReflectAccess.FieldInfo info : ReflectAccess.fieldsOf(c)) {
                String descriptor = info.descriptor();
                if (descriptor == null || !descriptor.startsWith("Ljava/")) {
                    continue; // 只看对象类型
                }
                Class<?> fieldType;
                try {
                    fieldType = ReflectAccess.resolveType(descriptor, loader);
                } catch (Throwable ignored) {
                    continue;
                }
                if (fieldType == null || !Map.class.isAssignableFrom(fieldType)) {
                    continue;
                }
                Field field = findField(c, info.name());
                if (field == null) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                } catch (Throwable ignored) {
                    continue; // 拿不到访问权就跳过
                }
                out.add(new Candidate(field, Modifier.isStatic(field.getModifiers())));
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static Field findField(Class<?> owner, String name) {
        for (Class<?> c = owner; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }
}
