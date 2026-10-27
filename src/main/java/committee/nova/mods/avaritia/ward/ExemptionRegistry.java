package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 豁免名单注入：把受保护实体登记进「外部维护的排除表」。
 *
 * <h2>为什么这是最省力的一条路</h2>
 * <p>很多实现都有一个<b>自己的排除名单</b>：某些实体不该被它处理。
 * 这类名单通常长这样：</p>
 * <pre>
 * // 遍历时跳过
 * for (Entity t : targets) {
 *     if (EXCLUDED.containsKey(t.getUUID())) continue;
 *     applyEffect(t);
 * }
 *
 * // 或整体短路
 * if (!EXCLUDED.containsKey(player.getUUID())) {
 *     attack(player);
 * }
 * </pre>
 *
 * <p>于是「不被打」不需要对抗任何伤害计算——<b>只要让那个 {@code containsKey} 返回 true</b>。
 * 操作对象是一张 Map，是<b>纯数据结构</b>：</p>
 * <ul>
 *   <li>不改任何方法体，因此不受运行时字节码重定义影响；</li>
 *   <li>不和对方抢写权（对方只在特定事件写，我们只需条目存在）；</li>
 *   <li>不需要知道伤害公式、不需要知道血量从哪来。</li>
 * </ul>
 *
 * <p>这与「削伤害」「补血量」的根本差别：后两者是在对方的计算链里争一个中间值，
 * 而登记排除名单是让<b>整段处理逻辑根本不进入</b>。</p>
 *
 * <h2>怎么找这类名单（不写死类名）</h2>
 * <p>判据：{@code static} 字段 + 类型可赋给 {@link Map} +
 * <b>键类型是 {@link UUID}</b>。这是「按实体登记的排除/追踪表」最典型的形状。</p>
 *
 * <p>值类型不限制——排除表常常只存一个占位对象；有的存时间戳、有的存状态。
 * 只要键是 UUID，我们就能放一个自己的占位值进去。</p>
 *
 * <h2>占位值怎么造</h2>
 * <p>用目标表的<b>已有条目</b>作为模板：取任意一个已有 value，
 * 若它的类型有无参构造就新建一个；没有就复用同一个实例（
 * 对纯 {@code containsKey} 判定来说，value 具体是什么无关紧要）。</p>
 *
 * <h2>只增不删</h2>
 * <p>登记后不主动移除：受保护状态应当持续。玩家真正卸下装备时，
 * 由 {@link #withdraw} 撤销。</p>
 */
public final class ExemptionRegistry {

    /** 已发现的「UUID → 任意」表。 */
    private static final List<Table> TABLES = new java.util.ArrayList<>();

    /** 已为哪些实体登记过哪些表（forget 时用来撤销）。 */
    private static final Map<UUID, List<Table>> REGISTERED = new ConcurrentHashMap<>();

    private static boolean scanned;

    private static boolean reported;

    private ExemptionRegistry() {
    }

    /** 一张候选表与其占位值工厂。 */
    private record Table(Map<Object, Object> map, Class<?> keyType, Object prototype) {
    }

    /**
     * 把实体登记进所有已发现的排除表。
     *
     * @param entity 受保护实体
     */
    public static void register(LivingEntity entity) {
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return;
        }
        if (!scanned) {
            scanned = true;
            discover();
        }
        if (TABLES.isEmpty()) {
            return;
        }

        UUID id = entity.getUUID();
        List<Table> done = REGISTERED.computeIfAbsent(id, k -> new java.util.ArrayList<>());

        for (Table table : TABLES) {
            if (done.contains(table)) {
                continue;
            }
            try {
                // 关键：只判 containsKey，不覆盖已有条目。
                // 若已在表里（对方自己登记过），说明豁免已成立，不需要重复写。
                if (!table.map().containsKey(id)) {
                    table.map().put(id, newValue(table));
                }
                done.add(table);
            } catch (Throwable ignored) {
                // 单张表失败不影响其它
            }
        }
    }

    /** 撤销登记（卸下装备时调用）。 */
    public static void withdraw(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        UUID id = entity.getUUID();
        List<Table> done = REGISTERED.remove(id);
        if (done == null) {
            return;
        }
        for (Table table : done) {
            try {
                table.map().remove(id);
            } catch (Throwable ignored) {
                // 跳过
            }
        }
    }

    public static void forget(UUID id) {
        REGISTERED.remove(id);
    }

    /** 造一个占位值：优先新建同类型实例，失败则复用模板实例。 */
    private static Object newValue(Table table) {
        Object proto = table.prototype();
        if (proto == null) {
            return Boolean.TRUE;                 // 纯 containsKey 判定下不关心值
        }
        // 优先新建：有些表会在后面调 value 的方法（例如 set(player)），
        // 复用同一个模板实例会让多个实体共用一份状态，可能出错。
        try {
            var ctor = proto.getClass().getDeclaredConstructor();
            ctor.setAccessible(true);
            Object fresh = ctor.newInstance();
            if (fresh != null) {
                return fresh;
            }
        } catch (Throwable ignored) {
            // 没有无参构造：退回复用
        }
        return proto;
    }

    // ------------------------------------------------------------------ 扫描

    /** 找出所有「UUID → 任意」的静态表。 */
    private static void discover() {
        List<Class<?>> candidates = new java.util.ArrayList<>();
        // 从注册表里的实例反查类，覆盖面最大
        try {
            for (var type : net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES) {
                if (type == null) {
                    continue;
                }
                Class<?> base;
                try {
                    base = type.getBaseClass();
                } catch (Throwable ignored) {
                    continue;
                }
                if (base != null) {
                    candidates.add(base);
                }
            }
        } catch (Throwable ignored) {
            // 跳过
        }

        int found = 0;
        for (Class<?> start : candidates) {
            for (Class<?> c = start; c != null && c != Object.class; c = c.getSuperclass()) {
                found += scanClass(c);
                // 同一个包下的类也扫（工具类常与主类同包）
                found += scanPackage(c);
            }
        }

        if (!reported) {
            reported = true;
            Const.LOGGER.info("豁免登记: 发现 {} 个「UUID → 值」静态表", TABLES.size());
        }
    }

    private static int scanClass(Class<?> type) {
        int added = 0;
        for (ReflectAccess.FieldInfo fi : ReflectAccess.fieldsOf(type)) {
            if (added > 0) {
                break;
            }
            String d = fi.descriptor();
            if (d == null || !d.startsWith("Ljava/util/")) {
                continue;
            }
            Class<?> declared = ReflectAccess.resolveType(d, type.getClassLoader());
            if (declared == null || !Map.class.isAssignableFrom(declared)) {
                continue;
            }
            MethodHandle getter = ReflectAccess.anyStaticGetter(type, fi.name(), declared);
            if (getter == null) {
                continue;
            }
            try {
                Object value = getter.invoke();
                if (!(value instanceof Map<?, ?> m)) {
                    continue;
                }
                if (!looksLikeUuidMap(m)) {
                    continue;
                }
                Object proto = firstValue(m);
                //noinspection unchecked
                TABLES.add(new Table((Map<Object, Object>) value, UUID.class, proto));
                added++;
            } catch (Throwable ignored) {
                // 跳过
            }
        }
        return added;
    }

    /** 扫同包的其它类（工具类常与主类分开）。 */
    private static int scanPackage(Class<?> anchor) {
        String name = anchor.getName();
        int dot = name.lastIndexOf('.');
        if (dot <= 0) {
            return 0;
        }
        String prefix = name.substring(0, dot + 1);
        ClassLoader loader = anchor.getClassLoader();
        if (loader == null) {
            return 0;
        }
        int added = 0;
        for (String cn : ReflectAccess.knownClassNames()) {
            if (!cn.startsWith(prefix)) {
                continue;
            }
            try {
                Class<?> c = Class.forName(cn, false, loader);
                added += scanClass(c);
            } catch (Throwable ignored) {
                // 跳过
            }
        }
        return added;
    }

    /** 判据：至少一个 key 是 UUID。 */
    private static boolean looksLikeUuidMap(Map<?, ?> map) {
        int checked = 0;
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (++checked > 4) {
                break;
            }
            if (e.getKey() instanceof UUID) {
                return true;
            }
        }
        // 空表：无法判断，先收下（运行时 register 时若类型不符会失败，不影响）
        return map.isEmpty();
    }

    private static Object firstValue(Map<?, ?> map) {
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (e.getValue() != null) {
                return e.getValue();
            }
        }
        return null;
    }
}
