package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.ward.ReflectAccess;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 超级攻击：一次命中就把目标的血量彻底打空。
 *
 * <h2>要解决的问题</h2>
 * <p>有一类实现对「单次伤害」设了硬上限：无论你写入多低的血量，它都会把这次写入
 * 压缩成一个很小的固定值（例如 20），并且之后一段时间内拒绝再次受伤。
 * 表现就是「一刀砍不死，血一点点掉，几十秒后才死」。</p>
 *
 * <h2>为什么补血量、找血池都不够</h2>
 * <p>这类实现的压缩发生在 {@code setHealth} 内部，且用的是<b>相对量</b>：
 * 它比较「写入后」与「写入前」，差值超过上限就截断。所以</p>
 * <ul>
 *   <li>写入更低的绝对值没用——它只看到差值；</li>
 *   <li>找血池直接写也没用——写进去的值同样会被它下一次读取拉回；</li>
 *   <li>绕过 {@code setHealth} 通常需要对付运行时注入的存储，代价极高。</li>
 * </ul>
 *
 * <h2>真正的总控</h2>
 * <p>这类实现必然要解决「同一次攻击不要重复结算」的问题，于是引入一个冷却/配额闸门。
 * 闸门打开时它才允许扣血，并且<b>每次打开后只允许扣一个上限</b>。典型形态是：</p>
 * <pre>
 * if (闸门 &gt; 0) {
 *     allow = min(wanted, 单次上限 - 已用配额);
 *     ...
 * }
 * </pre>
 * <p>关键在于闸门关闭（归零）的那一刻，实现通常会把「已用配额」一并清零，
 * 否则下一次攻击会被上一次的残留拖累，手感会很差。</p>
 *
 * <p>于是有了一条完全不依赖内部结构的通路：</p>
 * <pre>
 * for (i = 0; i &lt; N; i++) {
 *     闸门归零();                    // 配额清零，重新拿满
 *     entity.setHealth(当前 - 上限);  // 这一次能全额扣掉
 * }
 * </pre>
 * <p>N 次之后血量归零。整个过程都通过<b>公开方法</b>完成，不读私有字段、
 * 不改字节码、不依赖任何类的名字。</p>
 *
 * <h2>闸门怎么找</h2>
 * <p>不按名字找，按<b>行为</b>找：</p>
 * <ol>
 *   <li>枚举实体上所有「一个 int 参数、无返回值」的公开方法；</li>
 *   <li>逐个调用并传 0；</li>
 *   <li>调用后如果「写血量」的推进量变大，就认为它就是闸门。</li>
 * </ol>
 * <p>这个探测只做一次，结果按类缓存。找不到闸门时自动退回普通单次写入，
 * 也就是退化成「和没有本功能时完全一样」的行为，不会让情况变糟。</p>
 */
public final class SuperAttack {

    /** 每类最多尝试多少次「归零闸门 + 扣血」。 */
    private static final int MAX_ROUNDS = 256;

    /** 判定「扣血是否真的发生」的阈值。 */
    private static final float EPS = 0.01f;

    /** 类名 → 闸门方法（{@link #NO_GATE} 表示探测过、没有）。 */
    private static final Map<String, Method> GATE_CACHE = new ConcurrentHashMap<>();

    private SuperAttack() {
    }

    /**
     * 尝试一次把目标打空。
     *
     * @return true 表示血量已经归零（可以接着走死亡流程）
     */
    public static boolean execute(LivingEntity victim) {
        if (victim == null || victim.level() == null || victim.level().isClientSide()) {
            return false;
        }
        float max = victim.getMaxHealth();
        if (!(max > 0.0F) || !Float.isFinite(max)) {
            return false;
        }

        float start = victim.getHealth();
        if (!Float.isFinite(start)) {
            return false;
        }

        // 先用一个闸门试；不行再换下一个。候选按名字相关性排过序。
        for (Method gate : gatesOf(victim.getClass())) {
            float drained = drainWith(victim, gate);
            if (drained <= 0.0F) {
                continue;      // 这个候选没用，换下一个
            }
            if (victim.getHealth() <= 0.0F) {
                Const.LOGGER.debug("超级攻击: {} 血量已清零（{} → 0，闸门={}#{}，单次推进 {}）",
                        victim.getName().getString(), String.valueOf(start),
                        gate.getDeclaringClass().getSimpleName(), gate.getName(),
                        String.valueOf(drained));
                return true;
            }
        }

        // 全部候选都不行：退回「不放闸门、只连续写」的朴素做法
        drainWith(victim, null);
        float now = victim.getHealth();
        if (Float.isFinite(now) && now <= 0.0F) {
            Const.LOGGER.debug("超级攻击: {} 血量已清零（{} → 0，无闸门）",
                    victim.getName().getString(), String.valueOf(start));
            return true;
        }

        // ★ 最后一条路：血量可能根本不在原版槽里。
        //
        // 有一类实现把「当前血量」搬进自己的私有数值字段，
        // 然后覆写 getHealth() 用「上限 - 累加器」算出来：
        //     getHealth() = maxHealth - totalDamageTaken
        //     setHealth(v)  → 写槽，但 getHealth() 不读槽
        // 于是上面所有「写 0 再读回」的做法全部无效——读回来永远是满血。
        //
        // 判据纯靠行为，不认类名也不认字段名：
        //     假设 health = max - F
        //     那么 F += health 之后，health 必然变成 0。
        // 对任何形态的「血在别处」都成立（减去型、直接型都能覆盖，
        // 因为遍历时会先试「直接写成 0」再试「累加」）。
        return drainByNumericField(victim);
    }

    /**
     * 按「行为判据」找出目标真正存血的私有数值字段，并把它修正到血量归零。
     *
     * <p>不读字段名、不读类名。对每个候选字段做两次修改并观察
     * {@code getHealth()} 的响应：先试直接把字段写成 0（字段就是血量本身），
     * 再试把字段累加当前血量（血量 = 上限 − 累加器）。两次都没反应就写回原值。</p>
     *
     * <p>只处理「{@code setHealth} 无效但 {@code getHealth} 有值」的目标，
     * 普通生物在第一轮就成功了，永远走不到这里。</p>
     *
     * @return true 表示血量已被归零
     */
    private static boolean drainByNumericField(LivingEntity victim) {
        if (!ReflectAccess.supportsNumericFields()) {
            return false;
        }
        List<ReflectAccess.NumericField> fields = ReflectAccess.numericFieldsOf(victim.getClass());
        if (fields.isEmpty()) {
            return false;
        }
        for (ReflectAccess.NumericField field : fields) {
            float before = victim.getHealth();
            if (!Float.isFinite(before) || before <= 0.0F) {
                return before <= 0.0F;
            }
            double original = field.get(victim);
            if (Double.isNaN(original)) {
                continue;
            }

            // ① 直接写 0：适用于「字段就是血量本身」
            if (field.set(victim, 0.0D)) {
                float after = victim.getHealth();
                if (Float.isFinite(after) && after <= 0.0F) {
                    return true;
                }
                // 没反应 → 还原
                field.set(victim, original);
            }

            // ② 累加当前血量：适用于「血量 = 上限 − 累加器」
            if (field.set(victim, original + before)) {
                float after = victim.getHealth();
                if (Float.isFinite(after) && after <= 0.0F) {
                    return true;
                }
                // 没反应 → 还原
                field.set(victim, original);
            }
        }
        return false;
    }

    /**
     * 用给定的闸门（可为 {@code null}）反复「归零闸门 + 写入 0」，直到血量不再下降。
     *
     * @return 首次有效写入的推进量；0 表示这个闸门没有带来任何推进
     */
    private static float drainWith(LivingEntity victim, Method gate) {
        float step = 0.0f;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            float before = victim.getHealth();
            if (!Float.isFinite(before) || before <= 0.0F) {
                break;
            }
            // ① 闸门归零：让「已用配额」清零，重新拿满本次额度
            if (gate != null) {
                try {
                    gate.invoke(victim, 0);
                } catch (Throwable ignored) {
                    break;         // 调不动就换下一个候选
                }
            }
            // ② 请求把血量写成 0（实现会按它自己的上限截断，这正是我们要的）
            try {
                victim.setHealth(0.0F);
            } catch (Throwable ignored) {
                break;
            }
            float after = victim.getHealth();
            if (!Float.isFinite(after)) {
                break;
            }
            float delta = before - after;
            if (delta <= EPS) {
                break;             // 这一轮没有任何推进
            }
            if (step <= 0.0F) {
                step = delta;
            }
        }
        return step;
    }

    /** 取某个类的全部闸门候选（按名字相关性排序）；没有返回空表。 */
    private static List<Method> gatesOf(Class<?> type) {
        String key = type.getName();
        List<Method> cached = MULTI_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        synchronized (SuperAttack.class) {
            cached = MULTI_CACHE.get(key);
            if (cached != null) {
                return cached;
            }
            List<Method> found;
            try {
                found = probeGate(type);
            } catch (Throwable t) {
                found = java.util.Collections.emptyList();
            }
            MULTI_CACHE.put(key, found);
            if (!found.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < found.size() && i < 4; i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(found.get(i).getDeclaringClass().getSimpleName())
                            .append('#').append(found.get(i).getName());
                }
                Const.LOGGER.debug("超级攻击: {} 的闸门候选 = [{}]",
                        type.getSimpleName(), sb);
            }
            return found;
        }
    }

    /** 类名 → 候选列表。 */
    private static final Map<String, List<Method>> MULTI_CACHE = new ConcurrentHashMap<>();

    /**
     * 收集闸门候选。
     *
     * <p>判据：<b>实例方法、恰好一个 int 参数、返回 void</b>，
     * 且名字与「冷却 / 配额 / 无敵 / 计时」相关。名字只用于排序与排除明显无关的方法，
     * 真正是否有效由 {@link #drainWith} 的实测决定——所以名字猜错也不会出错，
     * 只会多试几个候选。</p>
     */
    private static List<Method> probeGate(Class<?> type) {
        List<Method> candidates = new ArrayList<>();
        List<Class<?>> seen = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            collectIntSetters(c, candidates);
            for (Class<?> itf : c.getInterfaces()) {
                if (!seen.contains(itf)) {
                    seen.add(itf);
                    collectIntSetters(itf, candidates);
                }
            }
        }
        // 去掉静态 / 合成方法
        candidates.removeIf(m -> Modifier.isStatic(m.getModifiers()) || m.isSynthetic());
        if (candidates.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        // 按名字相关性排序：相关的排前面，先被尝试
        candidates.sort((a, b) -> Boolean.compare(
                looksLikeGateName(b.getName()), looksLikeGateName(a.getName())));
        // 只保留名字相关的，避免乱调无关方法
        candidates.removeIf(m -> !looksLikeGateName(m.getName()));
        return candidates;
    }

    /** 从一个类/接口里挑出「(int)void」形态的方法。 */
    private static void collectIntSetters(Class<?> owner, List<Method> out) {
        Method[] methods;
        try {
            methods = owner.getDeclaredMethods();
        } catch (Throwable t) {
            return;
        }
        for (Method m : methods) {
            if (m.getParameterCount() != 1) {
                continue;
            }
            Class<?> p = m.getParameterTypes()[0];
            if (p != int.class && p != Integer.class) {
                continue;
            }
            if (m.getReturnType() != void.class) {
                continue;
            }
            try {
                m.setAccessible(true);
            } catch (Throwable ignored) {
                continue;
            }
            if (!out.contains(m)) {
                out.add(m);
            }
        }
    }

    /**
     * 名字预筛。
     *
     * <p>真正判定靠行为，这里只是把明显无关的方法（{@code setPos}、{@code setItem} 之类）
     * 挡在外面，避免对实体乱调方法产生副作用。命中任何与「冷却 / 配额 / 计时 / 次数」
     * 相关的语义就放行。</p>
     */
    private static boolean looksLikeGateName(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        return n.contains("cooldown")
                || n.contains("cool")
                || n.contains("limit")
                || n.contains("quota")
                || n.contains("invul")
                || n.contains("tick")
                || n.contains("attack")
                || n.contains("hurt")
                || n.contains("hit")
                || n.contains("damage")
                || n.contains("combo")
                || n.contains("delay");
    }
}
