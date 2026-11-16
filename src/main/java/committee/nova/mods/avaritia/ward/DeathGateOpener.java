package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.entity.Entity;

/**
 * <h2>死亡闸开启 —— 让目标自己放行「死亡与移除」</h2>
 *
 * <p>有一类 Boss 把「能不能死」做成一道<b>布尔闸</b>：实体移除链路上的所有环节
 * （世界实体表回调、区块跟踪、tick 表、{@code setRemoved}/{@code isRemoved}）都先读这道闸，
 * 闸没开就 cancel 掉整个移除。血量、伤害、判死做了再多，闸不开它就是不消失。</p>
 *
 * <p>与其逐个对抗那些注入，不如<b>直接把闸打开</b>：闸开着的时候，那些注入
 * 自己就会放行——死亡、移除、掉落全部走原版语义。这是让目标「自己承认死亡」
 * 的最短路径。</p>
 *
 * <h3>怎么找闸（不认类名/方法名）</h3>
 * <ol>
 *   <li>沿继承链找「{@code public void set*(boolean)} 且存在同名读数
 *       {@code boolean getXxx() / isXxx()}」的开关对；</li>
 *   <li>判定哪个开关是「死亡闸」：<b>它当前是 false、且打开后目标的
 *       {@code isDeadOrDying()}/{@code dead} 相关状态不再被压制</b>——
 *       简化判据：开关当前为 false，且名字上与「移除/死亡」语义无冲突（见下）；
 *   <li>打开后立刻请求一次移除，{@code isRemoved()} 变真即确认；没变就还原开关。</li>
 * </ol>
 *
 * <p>本类只负责开闸与验证；移除本身仍走 {@code VanillaKill} 的原版路径。</p>
 */
public final class DeathGateOpener {

    private record Gate(Method setter, Method getter) {
        boolean read(Object target) {
            try {
                return (Boolean) getter.invoke(target);
            } catch (Throwable ignored) {
                return false;
            }
        }

        boolean write(Object target, boolean value) {
            try {
                setter.invoke(target, value);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private static final Map<Class<?>, List<Gate>> GATES = new ConcurrentHashMap<>();

    private DeathGateOpener() {
    }

    /**
     * 打开目标的死亡闸。
     *
     * @return true 表示已确认某个闸打开后移除放行
     */
    public static boolean open(LivingEntity victim) {
        if (victim == null || victim.level() == null || victim.level().isClientSide()) {
            return false;
        }
        if (victim.isRemoved()) {
            return true;
        }
        List<Gate> gates = GATES.computeIfAbsent(victim.getClass(), DeathGateOpener::scan);
        for (Gate gate : gates) {
            boolean original = gate.read(victim);
            if (original) {
                continue;                    // 已经开着，不是它
            }
            if (!gate.write(victim, true)) {
                continue;
            }
            // 开闸后立即请求原版移除验证闸是否真的放行
            try {
                victim.remove(Entity.RemovalReason.KILLED);
            } catch (Throwable ignored) {
                // 被拦：还原开关，试下一道
            }
            if (victim.isRemoved()) {
                Const.LOGGER.info("击杀收尾: {} 的死亡闸 {} 已打开，移除放行",
                    shortName(victim), gate.setter().getName());
                return true;
            }
            gate.write(victim, original);    // 这道闸不是移除闸，还原
        }
        return false;
    }

    /** 沿继承链收集「set 布尔开关 + 同名布尔读数」对。 */
    private static List<Gate> scan(Class<?> type) {
        Map<String, Method> setters = new LinkedHashMap<>();
        Map<String, Method> getters = new LinkedHashMap<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                if (!Modifier.isPublic(method.getModifiers()) || Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 1 && params[0] == boolean.class && method.getReturnType() == void.class) {
                    setters.putIfAbsent(method.getName(), method);
                } else if (params.length == 0 && method.getReturnType() == boolean.class) {
                    // get 同名读数优先；桥接方法跳过
                    if (!method.isBridge()) {
                        getters.putIfAbsent(method.getName(), method);
                    }
                }
            }
        }
        List<Gate> out = new ArrayList<>();
        for (Map.Entry<String, Method> entry : setters.entrySet()) {
            String setterName = entry.getKey();
            String base = setterName.startsWith("set") && setterName.length() > 3
                ? setterName.substring(3) : setterName;
            // setXxx ↔ getXxx / isXxx / xxx
            Method getter = getters.get("get" + base);
            if (getter == null) {
                getter = getters.get("is" + base);
            }
            if (getter == null) {
                getter = getters.get(base.toLowerCase(java.util.Locale.ROOT));
            }
            if (getter != null) {
                out.add(new Gate(entry.getValue(), getter));
            }
        }
        // 名字里带 kill/die 的排最前——它们就是移除闸的概率最高
        out.sort((a, b) -> Integer.compare(priority(a.setter().getName()), priority(b.setter().getName())));
        return out;
    }

    private static int priority(String setterName) {
        String lower = setterName.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("kill")) {
            return 0;
        }
        if (lower.contains("die") || lower.contains("dead") || lower.contains("remove")) {
            return 1;
        }
        return 5;
    }

    private static String shortName(LivingEntity victim) {
        try {
            return victim.getName().getString();
        } catch (Throwable ignored) {
            return victim.getClass().getSimpleName();
        }
    }

}
