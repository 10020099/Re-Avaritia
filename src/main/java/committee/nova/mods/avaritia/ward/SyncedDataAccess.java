package committee.nova.mods.avaritia.ward;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.util.Map;

/**
 * {@link SynchedEntityData} 的只读反射桥。
 *
 * <h3>为什么不用 {@code @Shadow}</h3>
 * <p>{@code SynchedEntityData.entity} 是 {@code private final}，若用 {@code @Shadow} 必须写运行时名，
 * 一旦映射变动就会报 "Cannot find target for @Shadow field / Unable to locate obfuscation mapping"。
 * 反射虽然慢一点，但只在"血量同步槽写入"这一条极窄的路径上调用，且失败时静默放行，
 * 不会因为映射差异把整个 mixin 拖崩。</p>
 */
public final class SyncedDataAccess {

    private static final Field OWNER = find(SynchedEntityData.class, "entity", "f_135344_");
    private static final Field ITEMS_BY_ID = find(SynchedEntityData.class, "itemsById", "f_135345_");
    private static final Field DATA_ITEM_VALUE = findDataItemValue();

    private SyncedDataAccess() {
    }

    /** 取同步数据的宿主实体；拿不到返回 null（调用方放行）。 */
    public static LivingEntity ownerOf(SynchedEntityData data) {
        Object owner = get(OWNER, data);
        return owner instanceof LivingEntity living ? living : null;
    }

    /**
     * 读该 accessor 当前的存储值。
     *
     * <p>注意：这里读的是 {@code DataItem.value} 原始字段，<b>不是</b> {@code getHealth()}——
     * 后者可能已被读侧守卫抬高，用它做"是不是血量槽"的判定会失真。</p>
     *
     * <p><b>必须用 {@code key.getId()} 索引。</b>{@code SynchedEntityData.itemsById} 是
     * fastutil 的 {@code Int2ObjectMap}，它的 {@code get(Object)} 会强转成 {@link Integer}。
     * 直接把 {@code EntityDataAccessor} 传进去会抛：</p>
     * <pre>
     * ClassCastException: EntityDataAccessor cannot be cast to Integer
     *   at it.unimi.dsi.fastutil.ints.Int2ObjectFunction.get
     *   at net.minecraft.world.entity.LivingEntity.&lt;init&gt;
     * </pre>
     * <p>而 {@code LivingEntity} 构造时就会调 {@code setHealth}，所以这个异常会在
     * <b>每一只怪出生时</b>抛一次，表现为 {@code NaturalSpawner: Failed to create mob}。</p>
     */
    public static Float storedFloat(SynchedEntityData data, EntityDataAccessor<?> key) {
        Object map = get(ITEMS_BY_ID, data);
        if (!(map instanceof Map<?, ?> items)) {
            return null;
        }
        Object item;
        try {
            // Int2ObjectMap 只认 int 键；装箱后由 fastutil 自己拆箱
            item = items.get(key.getId());
        } catch (ClassCastException e) {
            // 映射变动导致 itemsById 类型不同时的兜底：静默放弃这一笔判定
            return null;
        }
        if (item == null) {
            return null;
        }
        Object value = get(DATA_ITEM_VALUE, item);
        return value instanceof Float f ? f : null;
    }

    private static Field findDataItemValue() {
        Class<?> dataItem = null;
        for (Class<?> inner : SynchedEntityData.class.getDeclaredClasses()) {
            if (inner.getSimpleName().equals("DataItem")) {
                dataItem = inner;
                break;
            }
        }
        return dataItem == null ? null : find(dataItem, "value", "f_135397_");
    }

    private static Field find(Class<?> owner, String... names) {
        for (String name : names) {
            try {
                Field f = owner.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // 试下一个候选名
            }
        }
        return null;
    }

    private static Object get(Field field, Object target) {
        if (field == null || target == null) {
            return null;
        }
        try {
            return field.get(target);
        } catch (IllegalAccessException e) {
            return null;
        }
    }
}
