package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 超级攻击的第一段：把目标的血量推到底。
 *
 * <h2>它处理的是什么</h2>
 * <p>有一类实现对「单次伤害」设了硬上限：无论你写入多低的血量，它都会把这次写入
 * 压缩成一个很小的固定值，并且之后一段时间内拒绝再次受伤。
 * 表现就是「一刀砍不死，血一点点掉，几十秒后才死」。</p>
 *
 * <p>这类压缩发生在 {@code setHealth} 内部，且用的是<b>相对量</b>：
 * 它比较「写入后」与「写入前」，差值超过上限就截断。所以：</p>
 * <ul>
 *   <li>写入更低的绝对值没用——它只看到差值；</li>
 *   <li>找血池直接写也没用——写进去的值同样会被它下一次读取拉回。</li>
 * </ul>
 *
 * <h2>闸门怎么破</h2>
 * <p>这类实现必然要解决「同一次攻击不要重复结算」的问题，于是引入一个冷却/配额闸门。
 * 闸门打开时它才允许扣血，并且<b>每次打开后只允许扣一个上限</b>。关键是闸门关闭
 * （归零）的那一刻，实现通常会把「已用配额」一并清零，否则下一次攻击会被上一次的
 * 残留拖累，手感会很差。</p>
 *
 * <p>于是有了一条完全不依赖内部结构的通路：</p>
 * <pre>
 * for (i = 0; i &lt; N; i++) {
 *     闸门归零();                    // 配额清零，重新拿满
 *     entity.setHealth(当前 - 上限);  // 这一次能全额扣掉
 * }
 * </pre>
 * <p>闸门不按名字找，按<b>行为</b>找：枚举实体上所有「一个 int 参数、无返回值」的
 * 方法，逐个传 0 调用，如果随后「写血量」的推进量变大，就认为它是闸门。
 * 探测只做一次，结果按类缓存；找不到就叫退化成普通单次写入，不会让情况变糟。</p>
 *
 * <h2>它的边界</h2>
 * <p><b>这一段只负责数字。</b>有些目标把「血量读数」和「死亡判定」一起接管了：
 * {@code getHealth()} 有硬下限、{@code isDeadOrDying()} 恒返回 false、{@code die()}
 * 里还有自己的校验。对它们来说，血量写到底也毫无意义——它们永远不会承认自己死了。</p>
 *
 * <p>所以本类只做自己这部分，返回「数字上是否已经到底」。至于目标拒不承认死亡时
 * 该怎么办，交给调用方：见 {@link VanillaKill}（补完原版死亡流程）与
 * {@link KillSettlement}（补完结算）。</p>
 */
public final class SuperAttack {

    /** 每类最多尝试多少次「归零闸门 + 扣血」。 */
    private static final int MAX_ROUNDS = 256;

    /** 判定「扣血是否真的发生」的阈值。 */
    private static final float EPS = 0.01f;

    /** 类名 → 闸门方法（探测过、没有则为空表）。 */
    private static final Map<String, List<Method>> MULTI_CACHE = new ConcurrentHashMap<>();

    private SuperAttack() {
    }

    /**
     * 尝试一次把目标血量推到底。
     *
     * @return true 表示数字上已经到底（{@code getHealth() <= 0}）。
     *         <b>不代表目标会承认自己死了</b>——那要看它有没有覆写死亡判定。
     */
    public static boolean execute(LivingEntity victim) {
        if (victim == null || victim.level() == null || victim.level().isClientSide()) {
            return false;
        }
        // 有些目标在构造期就把自己的类指针换成了「运行期生成的纯委托子类」，
        // 血量读数由那个子类决定。先把类指针还原，后面读写的才是真实血量。
        try {
            KlassPointerRestore.restore(victim);
        } catch (Throwable ignored) {
            // 还原失败不阻断：退回原有各层
        }
        // 它的外部复活登记一并摘掉：巡检线程表空即空转，不会再塞回替身
        try {
            ResurrectTablePurge.purge(victim);
        } catch (Throwable ignored) {
            // 摘表失败不阻断攻击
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

        // ★ 最后一条路：血量可能根本不在原版槽里，而在目标自己的私有数值字段中。
        //
        // 这类实现覆写 getHealth() 用「上限 - 累加器」算血量，setHealth 只写槽、
        // getHealth 不读槽，于是上面所有「写 0 再读回」全部无效（读回来永远满血）。
        // 判据纯靠行为：假设 health = max - F，那么 F += health 之后 health 必然为 0；
        // 先试「字段直接写 0」（字段就是血量本身），再试「累加当前血量」（减去型）。
        return drainByNumericField(victim);
    }

    /**
     * 按「行为判据」找出目标真正存血的私有数值字段，并把它修正到血量归零。
     *
     * <p>不读字段名、不读类名。对每个候选字段做两次尝试并观察 {@code getHealth()}
     * 的响应，没反应就写回原值。字段枚举用 {@link ReflectAccess#numericFieldsOf}
     * （已排除引擎与平台类，不会碰到 entityId / tickCount 这类状态）。</p>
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
            if (probe(victim, field, 0.0D, original)) {
                return true;
            }
            // ② 累加当前血量：适用于「血量 = 上限 − 累加器」
            if (probe(victim, field, original + (double) before, original)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 试写一个候选字段，并在<b>没有解决问题</b>时把它还原。
     *
     * <h3>为什么必须还原</h3>
     * <p>这些字段是「猜」出来的，绝大多数都不是血量容器——它们可能是阶段计时、
     * 受击窗口、动画进度。写进去的 0 或「原值 + 当前血量」如果留着，目标的行为会被改坏：
     * 卡阶段、演出不结束、攻击节奏错乱。所以除了「确实把血量推到 0」这一种情况，
     * 其余路径（含读取血量时抛异常）都必须写回原值。</p>
     *
     * <h3>为什么成功时不还原</h3>
     * <p>能靠写这个字段让 {@code getHealth()} 归零，说明它<b>就是</b>血量容器本身
     * （或血量的镜像）。把原值写回去等于把刚打掉的血补回来，所以成功路径直接返回。</p>
     *
     * @param candidate 这一次想写入的值
     * @param original  试写之前该字段的原值
     * @return true 表示写入后血量确实归零，且判定为本次击杀有效
     */
    private static boolean probe(LivingEntity victim, ReflectAccess.NumericField field,
                                double candidate, double original) {
        // 写进去和原来一模一样，没有任何信息量，也验证不出东西
        if (Double.compare(candidate, original) == 0) {
            return false;
        }
        if (!field.set(victim, candidate)) {
            return false;
        }
        boolean resolved;
        try {
            float after = victim.getHealth();
            resolved = Float.isFinite(after) && after <= 0.0F;
        } catch (Throwable ignored) {
            // 读血量都可能抛（目标自己的实现不规范）——按「没成功」处理并还原
            resolved = false;
        }
        if (!resolved) {
            field.set(victim, original);
        }
        return resolved;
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
                Const.LOGGER.debug("超级攻击: {} 的闸门候选 = [{}]", type.getSimpleName(), sb);
            }
            return found;
        }
    }

    /**
     * 收集闸门候选。
     *
     * <p>判据：<b>实例方法、恰好一个 int 参数、返回 void</b>，
     * 且名字与「冷却 / 配额 / 無敵 / 计时」相关。名字只用于排序与排除明显无关的方法，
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
     * 挡在外面，避免对实体乱调方法产生副作用。</p>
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
