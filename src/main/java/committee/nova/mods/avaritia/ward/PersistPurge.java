package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 把某个实体的身份从「世界持久化数据」里彻底抹掉。
 *
 * <h2>它解决的是什么</h2>
 * <p>有一类 BOSS 会把<b>自己的存档快照</b>写进 {@link SavedData}（世界级的 {@code .dat}）。
 * 快照里有位置、血量、各种标志，以及它自己的 UUID。之后每个 tick 它都检查：</p>
 * <pre>
 * 快照里这个 UUID 还活着吗？
 *     活着 → 什么都不做
 *     死了 → 等若干 tick，然后 EntityType.create(快照) 造一个新的扔回世界
 * </pre>
 * <p>表现就是：实体被打死了、掉落也发了、尸体也消失了，过几秒原地又站起一个。</p>
 *
 * <h2>为什么清血量/翻开关都没用</h2>
 * <p>重建走的是 {@code EntityType.create(CompoundTag)}，那是<b>完全独立于原实体</b>的一条
 * 构造路径。原实体上的任何字段、任何状态都不会被继承——它读的是那份 NBT 快照。
 * 所以无论把原实体改成什么样，都对重建没有任何影响。</p>
 *
 * <h2>唯一的断点</h2>
 * <p>让那份快照消失。本类做的就是这件事：遍历该维度所有已加载的 {@link SavedData}，
 * 把「引用到这个 UUID」的条目从它们的容器里摘掉，然后标记为已修改，等世界保存时落盘。</p>
 *
 * <h2>怎么认「引用」</h2>
 * <p>不认类名、不认字段名、不认数据键名。只看<b>值本身是不是这个身份</b>：</p>
 * <ul>
 *   <li>{@link UUID} 本身相等；</li>
 *   <li>{@link String} 等于 UUID 的文本形式；</li>
 *   <li>{@code int[4]} 等于 UUID 的高低 64 位拆分（NBT 存 UUID 的标准形式）；</li>
 *   <li>{@link CompoundTag} 里任意深度出现上述三种；</li>
 *   <li>普通对象：递归看它的字段（有深度上限，避免走太远）。</li>
 * </ul>
 *
 * <p>命中之后按容器类型删除：{@code Map} 删整个键值对、{@code Collection} 删元素、
 * 数组把命中的位置置空。删完继续往剩下的值里递归，所以嵌套很深的记录也能清干净。</p>
 *
 * <h2>为什么这不是「实体清除」</h2>
 * <p>它完全不碰世界里的实体，也不参与死亡判定。实体是被正常杀死、正常结算、正常移除的；
 * 本类只在<b>那之后</b>擦掉「用来复活它的那份备份」。一个已经死掉的生物，
 * 它的存档备份不该继续存在——这不是攻击手段，是收尾。</p>
 *
 * <h2>为什么只动内存、不动磁盘</h2>
 * <p>{@link SavedData} 的落盘由引擎统一调度：改完容器再 {@code setDirty()}，
 * 下一次世界保存就会写成新内容。直接去改磁盘上的 {@code .dat} 需要完整的 NBT 读写与
 * 压缩处理，一旦写坏就是存档损坏——收益为零，风险极大。</p>
 */
public final class PersistPurge {

    private static final String TAG = "持久化清理";

    /** 递归上限。够覆盖「Map → 记录对象 → 快照 CompoundTag → 列表 → 元素」这条链。 */
    private static final int MAX_DEPTH = 6;

    private PersistPurge() {
    }

    /**
     * 把 {@code id} 从这个维度所有已加载的持久化数据里抹掉。
     *
     * @return 被改动的 {@link SavedData} 份数；0 表示没有任何存档提到过它
     */
    public static int purge(ServerLevel level, UUID id) {
        if (level == null || id == null) {
            return 0;
        }
        Map<String, SavedData> cache = cacheOf(level);
        if (cache == null || cache.isEmpty()) {
            return 0;
        }
        int purged = 0;
        // 复制一份键列表再遍历：我们会在循环里改动它的值（而不是结构），
        // 但保险起见不要直接迭代活视图。
        List<String> names = new ArrayList<>(cache.keySet());
        for (String name : names) {
            SavedData data = cache.get(name);
            if (data == null) {
                continue;
            }
            boolean changed;
            try {
                changed = purgeFrom(data, id);
            } catch (Throwable t) {
                Const.LOGGER.debug("{}: 扫描 {} 时异常 —— {}", TAG, name, t.toString());
                continue;
            }
            if (!changed) {
                continue;
            }
            try {
                data.setDirty();
            } catch (Throwable ignored) {
                // 标不脏也要算改动成功：内存里已经摘掉了
            }
            purged++;
            Const.LOGGER.info("{}: 已从 {} 中移除该实体的记录", TAG, name);
        }
        if (purged == 0) {
            Const.LOGGER.debug("{}: {} 没有被任何持久化数据记录", TAG, id);
        }
        return purged;
    }

    // ------------------------------------------------------------------ 取存档表

    /**
     * 拿到该维度的 {@code DimensionDataStorage} 里那张「名字 → 数据」表。
     *
     * <p>那张表是 {@code private final Map<String, SavedData>}，也是引擎自己的缓存：
     * 已经加载过的 {@link SavedData} 全在里面。改它等于改引擎正在用的对象，
     * 后续 {@code save} 自然会写出新内容。</p>
     */
    private static Map<String, SavedData> cacheOf(ServerLevel level) {
        Object storage;
        try {
            storage = level.getDataStorage();
        } catch (Throwable t) {
            return null;
        }
        if (storage == null) {
            return null;
        }
        for (Field f : allFields(storage.getClass())) {
            if (!Map.class.isAssignableFrom(f.getType())) {
                continue;
            }
            try {
                f.setAccessible(true);
                Object value = f.get(storage);
                if (value instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked")
                    Map<String, SavedData> typed = (Map<String, SavedData>) map;
                    return typed;
                }
            } catch (Throwable ignored) {
                // 换下一个 Map 字段（正常情况下只有一个）
            }
        }
        Const.LOGGER.debug("{}: 没找到存档缓存表", TAG);
        return null;
    }

    // ------------------------------------------------------------------ 清理

    private static boolean purgeFrom(Object root, UUID id) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        return visit(root, id, 0, seen);
    }

    /**
     * 递归清理容器里的命中项。
     *
     * <p>返回是否真的删掉了东西。<b>只有删掉才算改动</b>——只是「走到一个对象」
     * 不算，否则会把所有存档都标脏，白白触发全量重写。</p>
     */
    private static boolean visit(Object obj, UUID id, int depth, Set<Object> seen) {
        if (obj == null || depth > MAX_DEPTH) {
            return false;
        }
        if (!seen.add(obj)) {
            return false;
        }

        boolean changed = false;

        if (obj instanceof Map<?, ?> map) {
            List<Object> doomed = new ArrayList<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (matches(entry.getKey(), id, 0)
                        || matches(entry.getValue(), id, 0)) {
                    doomed.add(entry.getKey());
                }
            }
            for (Object key : doomed) {
                map.remove(key);
                changed = true;
            }
            // 剩下的值里可能还嵌套着引用（例如另一条记录的快照提到了它）
            for (Object value : new ArrayList<>(map.values())) {
                changed |= visit(value, id, depth + 1, seen);
            }
            return changed;
        }

        if (obj instanceof Collection<?> collection) {
            List<Object> doomed = new ArrayList<>();
            for (Object element : collection) {
                if (matches(element, id, 0)) {
                    doomed.add(element);
                }
            }
            for (Object element : doomed) {
                try {
                    collection.remove(element);
                    changed = true;
                } catch (UnsupportedOperationException ignored) {
                    // 不可变集合：跳过
                }
            }
            for (Object element : new ArrayList<>(collection)) {
                changed |= visit(element, id, depth + 1, seen);
            }
            return changed;
        }

        if (obj.getClass().isArray()) {
            int length = Array.getLength(obj);
            for (int i = 0; i < length; i++) {
                Object element = Array.get(obj, i);
                if (matches(element, id, 0)) {
                    try {
                        Array.set(obj, i, null);
                        changed = true;
                    } catch (Throwable ignored) {
                        // 原始类型数组塞不进 null，跳过
                    }
                } else {
                    changed |= visit(element, id, depth + 1, seen);
                }
            }
            return changed;
        }

        if (obj instanceof CompoundTag tag) {
            return visitTag(tag, id);
        }

        // 普通对象：往它的字段里走
        for (Field f : allFields(obj.getClass())) {
            Object value;
            try {
                f.setAccessible(true);
                value = f.get(obj);
            } catch (Throwable ignored) {
                continue;
            }
            if (value == null) {
                continue;
            }
            if (isContainer(value)) {
                changed |= visit(value, id, depth + 1, seen);
            }
        }
        return changed;
    }

    /** NBT 里的清理：列表删元素、复合标签删键。 */
    private static boolean visitTag(CompoundTag tag, UUID id) {
        boolean changed = false;
        List<String> keys = new ArrayList<>(tag.getAllKeys());
        for (String key : keys) {
            Tag child = tag.get(key);
            if (child == null) {
                continue;
            }
            if (matchesTag(child, id)) {
                tag.remove(key);
                changed = true;
            } else {
                changed |= visitTagNode(child, id);
            }
        }
        return changed;
    }

    private static boolean visitTagNode(Tag node, UUID id) {
        if (node instanceof CompoundTag compound) {
            return visitTag(compound, id);
        }
        if (node instanceof ListTag list) {
            boolean changed = false;
            List<Tag> doomed = new ArrayList<>();
            for (Tag element : list) {
                if (matchesTag(element, id)) {
                    doomed.add(element);
                }
            }
            for (Tag element : doomed) {
                list.remove(element);
                changed = true;
            }
            for (Tag element : list) {
                changed |= visitTagNode(element, id);
            }
            return changed;
        }
        return false;
    }

    private static boolean matchesTag(Tag node, UUID id) {
        if (node == null) {
            return false;
        }
        if (node.getId() == Tag.TAG_INT_ARRAY) {
            if (node instanceof net.minecraft.nbt.IntArrayTag arrayTag) {
                return sameUuid(arrayTag.getAsIntArray(), id);
            }
        }
        if (node.getId() == Tag.TAG_STRING) {
            if (node instanceof net.minecraft.nbt.StringTag stringTag) {
                return id.toString().equalsIgnoreCase(stringTag.getAsString());
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 身份判定

    /**
     * {@code obj} 是不是（或含有）这个身份。
     *
     * <p>只做判定，不改任何东西。深度上限比 {@link #visit} 低：判定只需要看
     * 「对象 → 它的字段」这一两层，再深就不是身份字段了。</p>
     */
    private static boolean matches(Object obj, UUID id, int depth) {
        if (obj == null || depth > 3) {
            return false;
        }
        if (obj instanceof UUID other) {
            return other.equals(id);
        }
        if (obj instanceof String text) {
            return id.toString().equalsIgnoreCase(text);
        }
        if (obj instanceof int[] bits) {
            return sameUuid(bits, id);
        }
        if (obj instanceof Tag tag) {
            if (matchesTag(tag, id)) {
                return true;
            }
            if (tag instanceof CompoundTag compound) {
                for (String key : compound.getAllKeys()) {
                    Tag child = compound.get(key);
                    if (child != null && (matchesTag(child, id) || matches(child, id, depth + 1))) {
                        return true;
                    }
                }
            } else if (tag instanceof ListTag list) {
                for (Tag child : list) {
                    if (matches(child, id, depth + 1)) {
                        return true;
                    }
                }
            }
            return false;
        }
        if (isContainer(obj)) {
            // 容器本身不作为身份，交给 visit 处理
            return false;
        }
        // 普通对象：看它的字段里有没有身份
        for (Field f : allFields(obj.getClass())) {
            Object value;
            try {
                f.setAccessible(true);
                value = f.get(obj);
            } catch (Throwable ignored) {
                continue;
            }
            if (matches(value, id, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    /** {@code int[4]} 是否等于 UUID 的高低 64 位拆分（NBT 的标准 UUID 编码）。 */
    private static boolean sameUuid(int[] bits, UUID id) {
        if (bits == null || bits.length != 4) {
            return false;
        }
        long msb = id.getMostSignificantBits();
        long lsb = id.getLeastSignificantBits();
        return bits[0] == (int) (msb >> 32)
                && bits[1] == (int) msb
                && bits[2] == (int) (lsb >> 32)
                && bits[3] == (int) lsb;
    }

    private static boolean isContainer(Object obj) {
        return obj instanceof Map<?, ?>
                || obj instanceof Collection<?>
                || obj.getClass().isArray();
    }

    // ------------------------------------------------------------------ 字段枚举

    /**
     * 一个类（含父类）的全部实例与静态字段。
     *
     * <p>取不到时先尝试<b>修复反射缓存</b>再重试一次：有的实现会把
     * {@code Class.reflectionData} 里的数组换成空数组，让 {@code getDeclaredFields()}
     * 永久返回空表而且不抛异常。修复之后 JVM 会重新计算。</p>
     */
    private static List<Field> allFields(Class<?> type) {
        List<Field> out = new ArrayList<>();
        if (type == null) {
            return out;
        }
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] declared = declaredOf(c);
            if (declared == null || declared.length == 0) {
                // 可能是被污染的反射缓存：修一次再要
                if (ReflectAccess.repairReflectionCache(c)) {
                    declared = declaredOf(c);
                }
            }
            if (declared == null) {
                continue;
            }
            for (Field f : declared) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                out.add(f);
            }
        }
        return out;
    }

    private static Field[] declaredOf(Class<?> type) {
        try {
            return type.getDeclaredFields();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
