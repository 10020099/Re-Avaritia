package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <h2>Klass 指针归位 —— 对付「运行时换类」的实体</h2>
 *
 * <p>有一类反作弊不走覆写，而是<b>在运行期造一个子类，再把已存在实例的类指针改掉</b>：
 * 用 ASM 生成 {@code 实体类$后缀}（只覆写 {@code getHealth} / {@code isDeadOrDying} /
 * {@code isAlive} 等几个读数方法，自身不带任何字段），通过
 * {@code MethodHandles.Lookup.defineClass} 定义，最后用 {@code Unsafe} 往对象头
 * 写 klass 指针，把活着的实例「换成」那个子类。</p>
 *
 * <p>这种做法下：</p>
 * <ul>
 *   <li>它在构造函数里就替换完成，{@code instanceof} 和类型判断全部照常；</li>
 *   <li>动态类走 {@code Lookup.defineClass}，<b>不经过类加载转换</b>，
 *       所以改父类字节码对它无效（父类的方法根本没被调用）；</li>
 *   <li>{@code getHealth()} 的读数由子类的委托决定，血量怎么打都不动。</li>
 * </ul>
 *
 * <p>本类把实例的 klass 指针<b>写回父类</b>，让读数方法重新落到真实实现上。
 * 与「改字节码」互补：字节码解决「覆写」，这里解决「换类」。</p>
 *
 * <h3>识别判据（形状，不认模组名）</h3>
 * <ol>
 *   <li>运行时类的父类仍是 {@code LivingEntity} 体系（不是普通继承）；</li>
 *   <li>运行时类名 = 父类名 + {@code $} + 后缀（运行期生成的命名习惯）；</li>
 *   <li>运行时类<b>自己没有任何字段</b>（纯委托壳，真实状态都在父类里）。</li>
 * </ol>
 *
 * <p>三条同时成立才动手。普通模组的静态内部类不满足（它们有字段或有真实逻辑），
 * 真正的实体类型也不满足（父类不是它自己名字的前缀）。</p>
 *
 * <p><b>开关</b>：{@code -Davaritia.ward.klassRestore=false} 关闭。</p>
 */
public final class KlassPointerRestore {

    /** 压缩指针下，对象头的 klass 字在偏移 8。 */
    private static final long KLASS_OFFSET = 8L;

    /** 运行时类 → 应还原到的父类。 */
    private static final Map<Class<?>, Class<?>> TARGETS = new ConcurrentHashMap<>();

    /** 已经试过但判断为「不是生成类」的运行时类，避免反复走到反射。 */
    private static final Map<Class<?>, Boolean> REJECTED = new ConcurrentHashMap<>();

    private static Object unsafe;
    private static Method allocateInstance;
    private static Method getInt;
    private static Method putInt;
    private static Method getLong;
    private static Method putLong;
    private static boolean compressedOops = true;
    private static boolean unavailable;

    private KlassPointerRestore() {
    }

    /** 运行期开关。 */
    private static boolean enabled() {
        String value = System.getProperty("avaritia.ward.klassRestore");
        return value == null || !"false".equalsIgnoreCase(value);
    }

    /**
     * 如果实体的类被运行期换成了「纯委托子类」，把类指针还原回父类。
     *
     * @return true 表示确实做了还原
     */
    public static boolean restore(LivingEntity entity) {
        if (entity == null || !enabled() || unavailable) {
            return false;
        }
        Class<?> runtime = entity.getClass();
        if (TARGETS.containsValue(runtime)) {
            return false;              // 已经是真实类：无需重复写指针
        }
        Class<?> target = TARGETS.get(runtime);
        if (target == null) {
            target = resolveTarget(runtime);
            if (target == null) {
                return false;
            }
            TARGETS.put(runtime, target);
        }
        try {
            if (!initUnsafe()) {
                return false;
            }
            Object template = allocateInstance.invoke(unsafe, target);
            if (template == null) {
                return false;
            }
            if (compressedOops) {
                int klass = (Integer) getInt.invoke(unsafe, template, KLASS_OFFSET);
                putInt.invoke(unsafe, entity, KLASS_OFFSET, klass);
            } else {
                long klass = (Long) getLong.invoke(unsafe, template, KLASS_OFFSET);
                putLong.invoke(unsafe, entity, KLASS_OFFSET, klass);
            }
            Const.LOGGER.info("超级攻击: {} 的运行时类 {} 已还原为 {}（实体#{} UUID={}）",
                entity.getName().getString(),
                runtime.getSimpleName(), target.getSimpleName(),
                String.valueOf(entity.getId()),
                entity.getUUID().toString().substring(0, 8));
            return true;
        } catch (Throwable t) {
            Const.LOGGER.warn("Klass 指针还原失败（{}）：{}", runtime.getName(), String.valueOf(t.getMessage()));
            return false;
        }
    }

    /** 判断这个运行时类是否为「运行期生成的纯委托子类」，是则返回应还原到的父类。 */
    private static Class<?> resolveTarget(Class<?> runtime) {
        if (REJECTED.containsKey(runtime)) {
            return null;
        }
        Class<?> parent = runtime.getSuperclass();
        boolean isGenerated = parent != null
                && parent != Object.class
                && LivingEntity.class.isAssignableFrom(parent)
                // 命名形状：父类名 + '$' + 后缀
                && runtime.getName().startsWith(parent.getName() + "$")
                // 纯委托壳：自己没有字段
                && runtime.getDeclaredFields().length == 0
                && runtime.getDeclaredConstructors().length > 0;
        if (!isGenerated) {
            REJECTED.put(runtime, Boolean.TRUE);
            return null;
        }
        return parent;
    }

    private static boolean initUnsafe() {
        if (unsafe != null) {
            return true;
        }
        synchronized (KlassPointerRestore.class) {
            if (unsafe != null) {
                return true;
            }
            try {
                Class<?> uc = Class.forName("sun.misc.Unsafe");
                Field theUnsafe = uc.getDeclaredField("theUnsafe");
                theUnsafe.setAccessible(true);
                unsafe = theUnsafe.get(null);
                allocateInstance = uc.getMethod("allocateInstance", Class.class);
                getInt = uc.getMethod("getInt", Object.class, long.class);
                putInt = uc.getMethod("putInt", Object.class, long.class, int.class);
                getLong = uc.getMethod("getLong", Object.class, long.class);
                putLong = uc.getMethod("putLong", Object.class, long.class, long.class);
                // 对象引用为 4 字节 = 开启了压缩指针，klass 字也是 4 字节
                int scale = (Integer) uc.getMethod("arrayIndexScale", Class.class)
                        .invoke(unsafe, Object[].class);
                compressedOops = scale == 4;
                return true;
            } catch (Throwable t) {
                unavailable = true;
                Const.LOGGER.warn("Klass 还原不可用（Unsafe 拿不到）：{}", String.valueOf(t.getMessage()));
                return false;
            }
        }
    }

    /** 供诊断/日志用：这个运行时类是否被判定为运行期生成的委托子类。 */
    public static boolean isGeneratedWrapper(Class<?> runtime) {
        return TARGETS.containsKey(runtime) || (runtime != null && resolveTarget(runtime) != null);
    }

    /** 被还原过的实体类型（诊断用）。 */
    public static String targetNameOf(Class<?> runtime) {
        Class<?> target = TARGETS.get(runtime);
        return target == null ? "?" : target.getName();
    }

    /** 清空缓存（换存档/重载时调用）。 */
    public static void clear() {
        TARGETS.clear();
        REJECTED.clear();
    }
}
