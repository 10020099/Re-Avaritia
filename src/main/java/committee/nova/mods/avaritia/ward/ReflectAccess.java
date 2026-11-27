package committee.nova.mods.avaritia.ward;

import java.io.DataInputStream;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 字段读取的低层通道：<b>不经过 {@code Class} 的反射缓存</b>。
 *
 * <h2>为什么普通反射会失灵</h2>
 * <p>{@code Class.getDeclaredFields()} 的实现是：</p>
 * <pre>
 * Field[] f = this.reflectionData().declaredFields;
 * if (f == null) { ... 扫描 VM 元数据填进去 ... }
 * return copyOf(f);
 * </pre>
 * <p>{@code reflectionData} 是一个可以在运行时被改写的字段。把它里面的
 * {@code declaredFields} 换成<b>空数组</b>之后，所有 {@code getDeclaredFields()} 都会
 * 返回长度为 0 的数组，<b>而且不抛任何异常</b>——看起来就像"这个类没有任何字段"。</p>
 *
 * <h2>怎么绕</h2>
 * <p>两件事分开做，都不碰那个缓存：</p>
 * <ol>
 *   <li><b>字段名</b>：直接读 <code>.class</code> 文件的字节，解析常量池与字段表。
 *       字节来自 {@code getResourceAsStream}，走的是类加载器，和反射无关。</li>
 *   <li><b>读写句柄</b>：用 {@link MethodHandles#privateLookupIn} 在目标类上建一个
 *       私有 Lookup，再 {@code findGetter} / {@code findStaticGetter}。
 *       {@code Lookup} 直接生成调用点，<b>不查反射缓存</b>。</li>
 * </ol>
 *
 * <p>两者都不含任何模组名、类名、字段名——输入永远是"给我这个类的字段清单"。</p>
 *
 * <h2>失败处理</h2>
 * <p>任何一步失败都返回空表 / {@code null}，调用方按"没有候选"处理。
 * 本类不会抛异常到调用方。</p>
 */
public final class ReflectAccess {

    private ReflectAccess() {
    }

    // ------------------------------------------------------------------ 反射缓存修复

    /**
     * 把被污染成「空数组」的反射缓存<b>重置回未计算状态</b>，让 JVM 重新计算一次。
     *
     * <h3>为什么要这一步</h3>
     * <p>{@code Class} 内部有一个 {@code reflectionData} 缓存，其中存放
     * {@code declaredFields} 等数组。有人在运行时把它<b>覆盖成空数组</b>之后：
     * 缓存非 {@code null}，所以 JVM 认为「已经算过了」，永远不会再算一次，
     * 于是 {@code getDeclaredFields()} 对那个类永久返回空数组，还不抛异常。</p>
     *
     * <p>但缓存对象本身是可以被改回的：把里面的数组字段设成 {@code null}，
     * 下一次访问就会重新计算——因为 JVM 只判断「是不是 null」，
     * 并不判断「内容对不对」。</p>
     *
     * <h3>为什么只需要修一次</h3>
     * <p>对方会周期性再污染一次。但我们只需要<b>一次成功的读取</b>：
     * 读出那个静态表的引用之后就永久持有它，之后再也不需要反射。
     * 所以这里不做持续对抗，只在拿不到字段时补一次。</p>
     *
     * <h3>怎么绕过模块边界</h3>
     * <p>{@code java.lang.Class} 在 {@code java.base} 里，不允许 {@code setAccessible}。
     * 所以全程走 {@code sun.misc.Unsafe}：拿字段偏移、直接读写，不经过访问检查。</p>
     *
     * @return true 表示这次至少成功重置了一个数组字段（值得重试一次读取）
     */
    public static boolean repairReflectionCache(Class<?> type) {
        if (type == null || UNSAFE == null || CD_REFLECTION_DATA_OFFSET < 0L) {
            return false;
        }
        try {
            Object slot = UNSAFE_GET_OBJECT.invoke(UNSAFE, type, CD_REFLECTION_DATA_OFFSET);
            if (slot == null) {
                // 缓存槽为空说明尚未建立，下次访问自然会算，不需要修
                return false;
            }
            // ★ JDK 17 里这个槽是 SoftReference 包装，必须解开才拿得到真正的数据对象。
            //   少了这一步，后面所有偏移都会打在包装对象上，看起来"修了"其实什么都没动。
            Object data = slot instanceof java.lang.ref.Reference<?> ref ? ref.get() : slot;
            if (data == null) {
                return false;
            }
            boolean touched = false;
            for (long off : RD_ARRAY_OFFSETS) {
                try {
                    if (UNSAFE_GET_OBJECT.invoke(UNSAFE, data, off) != null) {
                        UNSAFE_PUT_OBJECT.invoke(UNSAFE, data, off, (Object) null);
                        touched = true;
                    }
                } catch (Throwable ignored) {
                    // 单个字段失败不影响其它
                }
            }
            return touched;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** {@code sun.misc.Unsafe} 实例；不可用时为 null。 */
    private static final Object UNSAFE;
    private static final java.lang.reflect.Method UNSAFE_GET_OBJECT;
    private static final java.lang.reflect.Method UNSAFE_PUT_OBJECT;
    private static final java.lang.reflect.Method UNSAFE_OBJECT_FIELD_OFFSET;

    /** 实例原始类型字段的直接访问：{@code getFloat/putFloat} 等，用于读写「搬进私有字段的血量」。 */
    private static final java.lang.reflect.Method UNSAFE_GET_FLOAT;
    private static final java.lang.reflect.Method UNSAFE_PUT_FLOAT;
    private static final java.lang.reflect.Method UNSAFE_GET_INT;
    private static final java.lang.reflect.Method UNSAFE_PUT_INT;
    private static final java.lang.reflect.Method UNSAFE_GET_DOUBLE;
    private static final java.lang.reflect.Method UNSAFE_PUT_DOUBLE;
    private static final java.lang.reflect.Method UNSAFE_GET_LONG;
    private static final java.lang.reflect.Method UNSAFE_PUT_LONG;
    private static final java.lang.reflect.Method UNSAFE_GET_SHORT;
    private static final java.lang.reflect.Method UNSAFE_PUT_SHORT;
    private static final java.lang.reflect.Method UNSAFE_GET_BYTE;
    private static final java.lang.reflect.Method UNSAFE_PUT_BYTE;

    /** {@code Unsafe.staticFieldBase} / {@code staticFieldOffset}：读静态字段但不触发初始化。 */
    private static final java.lang.reflect.Method UNSAFE_STATIC_FIELD_BASE;
    private static final java.lang.reflect.Method UNSAFE_STATIC_FIELD_OFFSET;

    /**
     * 「这个静态字段现在读不出来」的哨兵。
     *
     * <p>必须和 {@code null} 区分开：{@code null} 是合法值（字段还没赋值），
     * 哨兵表示「根本读不到」（没有 Unsafe、字段不是静态、反射缓存被污染等）。</p>
     */
    public static final Object NOT_READABLE = new Object();

    /** 取一个静态方法；不存在返回 {@code null}（不同 JDK 的 Unsafe 方法集略有差异）。 */
    private static java.lang.reflect.Method methodOrNull(Class<?> owner, String name, Class<?>... params) {
        try {
            return owner.getMethod(name, params);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** {@code Class.reflectionData} 的偏移；-1 表示不可用。 */
    private static final long CD_REFLECTION_DATA_OFFSET;
    /** {@code ReflectionData} 里各个数组字段的偏移。 */
    private static final long[] RD_ARRAY_OFFSETS;

    static {
        Object unsafe = null;
        java.lang.reflect.Method getObj = null;
        java.lang.reflect.Method putObj = null;
        java.lang.reflect.Method ofo = null;
        java.lang.reflect.Method sfb = null;
        java.lang.reflect.Method sfo = null;
        java.lang.reflect.Method getF = null;
        java.lang.reflect.Method putF = null;
        java.lang.reflect.Method getI = null;
        java.lang.reflect.Method putI = null;
        java.lang.reflect.Method getD = null;
        java.lang.reflect.Method putD = null;
        java.lang.reflect.Method getL = null;
        java.lang.reflect.Method putL = null;
        java.lang.reflect.Method getS = null;
        java.lang.reflect.Method putS = null;
        java.lang.reflect.Method getB = null;
        java.lang.reflect.Method putB = null;
        long cdOffset = -1L;
        long[] rdOffsets = new long[0];
        try {
            Class<?> uc = Class.forName("sun.misc.Unsafe");
            try {
                java.lang.reflect.Field f = uc.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                unsafe = f.get(null);
            } catch (Throwable ignored) {
                // 退回私有构造
            }
            if (unsafe == null) {
                try {
                    var ctor = uc.getDeclaredConstructor();
                    ctor.setAccessible(true);
                    unsafe = ctor.newInstance();
                } catch (Throwable ignored) {
                    // 拿不到就停用
                }
            }
            if (unsafe != null) {
                getObj = uc.getMethod("getObject", Object.class, long.class);
                putObj = uc.getMethod("putObject", Object.class, long.class, Object.class);
                ofo = uc.getMethod("objectFieldOffset", java.lang.reflect.Field.class);
                // 静态字段的基址/偏移：这两条是「读静态字段但不触发 <clinit>」的唯一途径。
                // JDK 17 的 sun.misc.Unsafe 仍然保留，只是标了废弃。
                try {
                    sfb = uc.getMethod("staticFieldBase", java.lang.reflect.Field.class);
                } catch (Throwable ignored) {
                    // 该 JDK 没有：安全读停用，退化为「读不到」
                }
                try {
                    sfo = uc.getMethod("staticFieldOffset", java.lang.reflect.Field.class);
                } catch (Throwable ignored) {
                    // 同上
                }
                // 实例原始类型字段的直读直写。
                // 用途：有些实现把「血量」从原版槽搬进自己的私有 float 字段，
                // 于是 setHealth 写了槽、getHealth 却不读槽。
                // 这条路让我们能按「行为判据」找到并修正那个字段，
                // 不需要认识任何类名或方法名。
                getF = methodOrNull(uc, "getFloat", Object.class, long.class);
                putF = methodOrNull(uc, "putFloat", Object.class, long.class, float.class);
                getI = methodOrNull(uc, "getInt", Object.class, long.class);
                putI = methodOrNull(uc, "putInt", Object.class, long.class, int.class);
                getD = methodOrNull(uc, "getDouble", Object.class, long.class);
                putD = methodOrNull(uc, "putDouble", Object.class, long.class, double.class);
                getL = methodOrNull(uc, "getLong", Object.class, long.class);
                putL = methodOrNull(uc, "putLong", Object.class, long.class, long.class);
                // 短整型同样可能出现（血量按 16 位存），访问器必须与声明宽度一致。
                getS = methodOrNull(uc, "getShort", Object.class, long.class);
                putS = methodOrNull(uc, "putShort", Object.class, long.class, short.class);
                getB = methodOrNull(uc, "getByte", Object.class, long.class);
                putB = methodOrNull(uc, "putByte", Object.class, long.class, byte.class);

                // Class.reflectionData
                java.lang.reflect.Field rd = Class.class.getDeclaredField("reflectionData");
                Object raw = ofo.invoke(unsafe, rd);
                if (raw instanceof Long l) {
                    cdOffset = l;
                }

                // ReflectionData 里的数组字段：直接从<b>类</b>上取偏移。
                //
                // 不能借某个实例当样本 —— 那个类的缓存当时可能还没建立，
                // 读出来是 null，偏移表就建不起来（实测踩过）。
                // 直接按类名拿类，再用它的字段偏移，稳定且不依赖任何实例。
                if (cdOffset >= 0L) {
                    try {
                        Class<?> rdClass = Class.forName("java.lang.Class$ReflectionData");
                        java.util.List<Long> offs = new java.util.ArrayList<>();
                        for (String n : new String[]{
                                "declaredFields", "publicFields",
                                "declaredMethods", "publicMethods",
                                "declaredPublicFields", "declaredPublicMethods"}) {
                            try {
                                java.lang.reflect.Field f = rdClass.getDeclaredField(n);
                                Object o = ofo.invoke(unsafe, f);
                                if (o instanceof Long lo) {
                                    offs.add(lo);
                                }
                            } catch (Throwable ignored) {
                                // 该 JDK 没有这个字段
                            }
                        }
                        rdOffsets = new long[offs.size()];
                        for (int i = 0; i < offs.size(); i++) {
                            rdOffsets[i] = offs.get(i);
                        }
                    } catch (Throwable ignored) {
                        // 拿不到 ReflectionData 类：本层停用
                    }
                }
            }
        } catch (Throwable ignored) {
            // 任一环节失败：整体停用
        }
        UNSAFE = unsafe;
        UNSAFE_GET_OBJECT = getObj;
        UNSAFE_PUT_OBJECT = putObj;
        UNSAFE_OBJECT_FIELD_OFFSET = ofo;
        UNSAFE_STATIC_FIELD_BASE = sfb;
        UNSAFE_STATIC_FIELD_OFFSET = sfo;
        UNSAFE_GET_FLOAT = getF;
        UNSAFE_PUT_FLOAT = putF;
        UNSAFE_GET_INT = getI;
        UNSAFE_PUT_INT = putI;
        UNSAFE_GET_DOUBLE = getD;
        UNSAFE_PUT_DOUBLE = putD;
        UNSAFE_GET_LONG = getL;
        UNSAFE_PUT_LONG = putL;
        UNSAFE_GET_SHORT = getS;
        UNSAFE_PUT_SHORT = putS;
        UNSAFE_GET_BYTE = getB;
        UNSAFE_PUT_BYTE = putB;
        CD_REFLECTION_DATA_OFFSET = cdOffset;
        RD_ARRAY_OFFSETS = rdOffsets;
    }

    /**
     * 一个字段的最小描述：名字 + 类型描述符 + <b>泛型签名</b>。
     *
     * <p>{@code signature} 是 class 文件里 {@code Signature} 属性的原文，
     * 只有该字段带泛型时才有值（否则为 {@code null}）。</p>
     *
     * <p><b>它为什么重要</b>：类型擦除之后，运行时拿到的 {@code Set} 看不出元素类型。
     * 一个空的 {@code Set<AEKey>} 和一个空的 {@code Set<Class>} 在反射层面完全一样。
     * 但 {@code Signature} 属性里写着真实泛型参数，两者可区分。
     * 只对「签名明确是 Class」的集合动手，才不会把 {@code Class} 塞进
     * {@code Set<AEKey>} 那种地方去。</p>
     */
    public record FieldInfo(String name, String descriptor, String signature) {
        public FieldInfo(String name, String descriptor) {
            this(name, descriptor, null);
        }
    }

    // ------------------------------------------------------------------ 字段清单

    /**
     * 从 {@code .class} 字节里解析出全部<b>实例与静态字段</b>的名字与描述符。
     *
     * <p>只解析到字段表为止，不读方法体——够用且快。</p>
     */
    public static List<FieldInfo> fieldsOf(Class<?> type) {
        List<FieldInfo> out = new ArrayList<>();
        if (type == null) {
            return out;
        }
        byte[] bytes = classBytes(type);
        if (bytes == null) {
            return out;
        }
        try (DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
            if (in.readInt() != 0xCAFEBABE) {
                return out;
            }
            in.readUnsignedShort();      // minor
            in.readUnsignedShort();      // major
            int cpCount = in.readUnsignedShort();
            String[] utf8 = new String[cpCount];
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> utf8[i] = in.readUTF();
                    case 7, 8, 16, 19, 20 -> in.readUnsignedShort();
                    case 15 -> { in.readUnsignedByte(); in.readUnsignedShort(); }
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.readInt();
                    case 5, 6 -> { in.readLong(); i++; }     // 占两个槽
                    default -> {
                        return out;                           // 未知 tag：放弃
                    }
                }
            }
            in.readUnsignedShort();      // access_flags
            in.readUnsignedShort();      // this_class
            in.readUnsignedShort();      // super_class
            int ifCount = in.readUnsignedShort();
            for (int i = 0; i < ifCount; i++) {
                in.readUnsignedShort();
            }
            int fieldCount = in.readUnsignedShort();
            for (int i = 0; i < fieldCount; i++) {
                in.readUnsignedShort();                       // access_flags
                int nameIdx = in.readUnsignedShort();
                int descIdx = in.readUnsignedShort();
                int attrCount = in.readUnsignedShort();
                String signature = null;
                for (int a = 0; a < attrCount; a++) {
                    int attrNameIdx = in.readUnsignedShort();
                    int len = in.readInt();
                    // 「Signature」属性里就是泛型签名：u2 signature_index
                    // 这是唯一能区分 Set<Class> 与 Set<AEKey> 的信息。
                    if (len == 2 && attrNameIdx < cpCount
                            && "Signature".equals(utf8[attrNameIdx])) {
                        int sigIdx = in.readUnsignedShort();
                        if (sigIdx < cpCount && utf8[sigIdx] != null) {
                            signature = utf8[sigIdx];
                        }
                    } else {
                        skipFully(in, len);
                    }
                }
                String name = nameIdx < cpCount ? utf8[nameIdx] : null;
                String desc = descIdx < cpCount ? utf8[descIdx] : null;
                if (name != null && desc != null) {
                    out.add(new FieldInfo(name, desc, signature));
                }
            }
        } catch (Throwable ignored) {
            // 解析失败：返回已拿到的部分
        }
        return out;
    }

    private static void skipFully(DataInputStream in, int len) throws java.io.IOException {
        int left = len;
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                if (in.read() < 0) {
                    return;
                }
                left--;
            } else {
                left -= (int) skipped;
            }
        }
    }

    /**
     * 取 {@code .class} 字节。
     *
     * <p>三条路依次尝试，任何一条成功即可：</p>
     * <ol>
     *   <li>类加载器资源通道（普通 mod 类走这条）；</li>
     *   <li><b>直接把 mods 目录下的 jar 当 zip 打开，按类名找 entry</b>——
     *       这一步是给「自定义 ClassLoader 只重写了 {@code findClass}、
     *       没重写 {@code getResourceAsStream}」的情况兜底的。那种类的资源
     *       按普通方式查不到，但字节明明就在 jar 里；</li>
     *   <li>系统类加载器（引导类路径上的类）。</li>
     * </ol>
     */
    /**
     * 诊断：报告某个类的「字段枚举」究竟是哪一环断了。
     *
     * <p>返回形如 {@code bytes=OK len=22889 fields=5} / {@code bytes=NULL} /
     * {@code bytes=BAD_MAGIC}。用来区分三种完全不同的故障：</p>
     * <ul>
     *   <li>{@code bytes=NULL} —— 取不到 class 字节（加载器不给资源、jar 里也找不到）；</li>
     *   <li>{@code bytes=BAD_MAGIC} —— 字节取到了但不是 class 文件；</li>
     *   <li>{@code fields=0} —— 字节正常但解析出 0 个字段（解析器逻辑问题）。</li>
     * </ul>
     */
    public static String diagnose(Class<?> type) {
        if (type == null) {
            return "type=NULL";
        }
        byte[] bytes;
        try {
            bytes = classBytes(type);
        } catch (Throwable t) {
            return "bytes=THROW(" + t.getClass().getSimpleName() + ")";
        }
        if (bytes == null) {
            return "bytes=NULL";
        }
        if (bytes.length < 4
                || (bytes[0] & 0xFF) != 0xCA || (bytes[1] & 0xFF) != 0xFE
                || (bytes[2] & 0xFF) != 0xBA || (bytes[3] & 0xFF) != 0xBE) {
            return "bytes=BAD_MAGIC len=" + bytes.length;
        }
        int n;
        try {
            n = fieldsOf(type).size();
        } catch (Throwable t) {
            return "bytes=OK len=" + bytes.length + " parse=THROW("
                    + t.getClass().getSimpleName() + ")";
        }
        return "bytes=OK len=" + bytes.length + " fields=" + n;
    }

    /** mods 目录下识别到多少个 jar（诊断用）。 */
    public static int modJarCount() {
        return modJars().size();
    }

    /**
     * 取一个类的 {@code .class} 字节。
     *
     * <p>加载器不给资源时，还能从 jar 或运行时字节源兜底。</p>
     */
    public static byte[] classBytes(Class<?> type) {
        // 隐藏类的 getName() 形如 "pkg.Foo/0x0000000801c32628"，
        // 但它在 jar 里的资源名仍是 "pkg/Foo.class"。必须剥掉后缀。
        String name = type.getName();
        int slash = name.indexOf('/');
        if (slash >= 0) {
            name = name.substring(0, slash);
        }
        final String res = name.replace('.', '/') + ".class";

        // 1) 类加载器资源
        try {
            ClassLoader loader = type.getClassLoader();
            byte[] viaLoader = readAll(loader != null
                    ? loader.getResourceAsStream(res)
                    : ClassLoader.getSystemResourceAsStream(res));
            if (viaLoader != null && viaLoader.length > 0) {
                return viaLoader;
            }
        } catch (Throwable ignored) {
            // 试下一条
        }

        // 2) 直接扫 jar（关键兜底）
        byte[] viaJar = readFromModJars(res);
        if (viaJar != null && viaJar.length > 0) {
            return viaJar;
        }

        // 2.5) 运行时已有的「类名 → 字节」表。
        //      有些实现把自己 jar 里每个 class 的原始字节缓存在一张 Map 里；
        //      当加载器不给资源、jar 里又按常规名找不到时，那张表仍然有同样的字节。
        //      这一步只读，不修改对方任何状态。
        byte[] viaSource = readFromByteSources(name);
        if (viaSource != null && viaSource.length > 0) {
            return viaSource;
        }

        // 3) 系统加载器
        try {
            return readAll(ClassLoader.getSystemResourceAsStream(res));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in) {
        if (in == null) {
            return null;
        }
        try (InputStream s = in) {
            return s.readAllBytes();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 在 mods 目录的所有 jar 里按 entry 名找 class 字节。 */
    private static byte[] readFromModJars(String entryName) {
        for (java.io.File jar : modJars()) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar)) {
                var entry = zip.getEntry(entryName);
                if (entry == null) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    return in.readAllBytes();
                }
            } catch (Throwable ignored) {
                // 单个 jar 读不了就跳过
            }
        }
        return null;
    }

    /**
     * 运行时发现的「类名 → 字节」表。
     *
     * <p>有些实现会把自己 jar 里每个 class 的原始字节缓存进一张
     * {@code Map<String, byte[]>}。这恰好补上了取字节的最后一块缺口：
     * 当类加载器不提供资源、jar 里也按常规名找不到时，
     * 那张表里仍然有<b>同样的字节</b>。</p>
     *
     * <p>注册是通用的：只看表的值是不是 {@code byte[]}，
     * 不关心类名、不关心谁提供的。</p>
     */
    private static final java.util.List<Map<?, ?>> BYTE_SOURCES =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    /** 尝试把一张表登记为字节源；不是「字符串 → 字节数组」形态则忽略。 */
    public static void offerByteSource(Map<?, ?> map) {
        if (map == null || map.isEmpty() || BYTE_SOURCES.contains(map)) {
            return;
        }
        int checked = 0;
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (++checked > 4) {
                break;
            }
            if (!(e.getKey() instanceof String) || !(e.getValue() instanceof byte[])) {
                return;
            }
        }
        BYTE_SOURCES.add(map);
    }

    /** 从已登记的字节源里按类名取字节。 */
    private static byte[] readFromByteSources(String dottedName) {
        java.util.List<Map<?, ?>> snapshot;
        synchronized (BYTE_SOURCES) {
            snapshot = new java.util.ArrayList<>(BYTE_SOURCES);
        }
        for (Map<?, ?> map : snapshot) {
            try {
                Object v = map.get(dottedName);
                if (v instanceof byte[] b && b.length > 4) {
                    return b;
                }
            } catch (Throwable ignored) {
                // 跳过
            }
        }
        return null;
    }

    /** mods 目录下的所有 jar（缓存一次）。 */
    private static List<java.io.File> modJars() {
        if (MOD_JARS != null) {
            return MOD_JARS;
        }
        List<java.io.File> out = new ArrayList<>();
        try {
            String modFolders = System.getProperty("fml.modFolders");
            if (modFolders != null && !modFolders.isEmpty()) {
                for (String part : modFolders.split(java.io.File.pathSeparator)) {
                    int colon = part.indexOf(':');
                    String path = colon > 0 ? part.substring(0, colon) : part;
                    java.io.File f = new java.io.File(path);
                    if (f.isFile() && f.getName().endsWith(".jar")) {
                        out.add(f);
                    }
                }
            }
            String userDir = System.getProperty("user.dir");
            List<String> bases = new ArrayList<>();
            if (userDir != null) {
                bases.add(userDir);
                String parent = new java.io.File(userDir).getParent();
                if (parent != null) {
                    bases.add(parent);
                }
            }
            for (String base : bases) {
                java.io.File[] list = new java.io.File(base, "mods").listFiles();
                if (list == null) {
                    continue;
                }
                for (java.io.File f : list) {
                    if (f.isFile() && f.getName().endsWith(".jar")) {
                        out.add(f);
                    }
                }
            }
        } catch (Throwable ignored) {
            // 拿不到就返回已收集的
        }
        MOD_JARS = out;
        return out;
    }

    /** mods jar 列表缓存。 */
    private static List<java.io.File> MOD_JARS;

    /** 所有 jar 里的类名（含内部类），只收集一次。 */
    private static java.util.Set<String> KNOWN_NAMES;

    /**
     * 所有 mod jar 里的类全名（含内部类）。
     *
     * <p>用于「按包名批量加载」：只知道包名时，需要一份候选名单才能逐个尝试。
     * 结果缓存，只扫描一次。</p>
     */
    public static java.util.Set<String> knownClassNames() {
        if (KNOWN_NAMES != null) {
            return KNOWN_NAMES;
        }
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (java.io.File jar : modJars()) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar)) {
                var en = zip.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (!n.endsWith(".class") || n.startsWith("META-INF/")) {
                        continue;
                    }
                    names.add(n.substring(0, n.length() - 6).replace('/', '.'));
                }
            } catch (Throwable ignored) {
                // 单个 jar 读不了就跳过
            }
        }
        KNOWN_NAMES = names;
        return names;
    }

    // ------------------------------------------------------------------ 读写句柄

    /** 该类的字段清单（含父类，直到 {@code Object}）。 */
    public static List<FieldInfo> fieldsAlongChain(Class<?> type) {
        List<FieldInfo> out = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            out.addAll(fieldsOf(c));
        }
        return out;
    }

    /** 字段的声明类：沿链找到第一个确实声明了该字段的类。 */
    public static Class<?> declaringClassOf(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (FieldInfo fi : fieldsOf(c)) {
                if (fi.name().equals(name)) {
                    return c;
                }
            }
        }
        return null;
    }

    /** 把 JVM 描述符解析成 {@link Class}；失败返回 {@code null}。 */
    public static Class<?> resolveType(String descriptor, ClassLoader loader) {
        try {
            Class<?> array = arrayType(descriptor);
            if (array != null) {
                return array;
            }
            if (descriptor.length() > 2 && descriptor.charAt(0) == 'L') {
                String name = descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
                return Class.forName(name, false, loader);
            }
            return switch (descriptor) {
                case "I" -> int.class;
                case "J" -> long.class;
                case "F" -> float.class;
                case "D" -> double.class;
                case "Z" -> boolean.class;
                case "B" -> byte.class;
                case "S" -> short.class;
                case "C" -> char.class;
                default -> null;
            };
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Class<?> arrayType(String d) {
        int n = 0;
        while (n < d.length() && d.charAt(n) == '[') {
            n++;
        }
        if (n == 0) {
            return null;
        }
        String comp = d.substring(n);
        Class<?> base = resolveType(comp, ReflectAccess.class.getClassLoader());
        if (base == null) {
            return null;
        }
        int[] dims = new int[n];
        try {
            return Class.forName("[".repeat(n) + (base.isPrimitive() ? primName(base) : "L" + base.getName() + ";"),
                    false, base.getClassLoader() == null ? ReflectAccess.class.getClassLoader() : base.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String primName(Class<?> p) {
        if (p == int.class) return "I";
        if (p == long.class) return "J";
        if (p == float.class) return "F";
        if (p == double.class) return "D";
        if (p == boolean.class) return "Z";
        if (p == byte.class) return "B";
        if (p == short.class) return "S";
        if (p == char.class) return "C";
        return "I";
    }

    /** 私有 Lookup：允许访问目标类的私有成员，不查反射缓存。 */
    public static MethodHandles.Lookup lookupOn(Class<?> type) {
        try {
            return MethodHandles.privateLookupIn(type, MethodHandles.lookup());
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 取实例字段的 getter 句柄；失败返回 {@code null}。 */
    public static MethodHandle getter(Class<?> owner, String name, Class<?> type) {
        MethodHandles.Lookup lookup = lookupOn(owner);
        if (lookup == null || type == null) {
            return null;
        }
        try {
            return lookup.findGetter(owner, name, type);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 取静态字段的 getter 句柄；失败返回 {@code null}。 */
    public static MethodHandle staticGetter(Class<?> owner, String name, Class<?> type) {
        MethodHandles.Lookup lookup = lookupOn(owner);
        if (lookup == null || type == null) {
            return null;
        }
        try {
            return lookup.findStaticGetter(owner, name, type);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 取静态字段的 getter 句柄，<b>先用 publicLookup 试一次</b>。
     *
     * <p>很多候选字段本来就是 {@code public static}，用 {@link MethodHandles#publicLookup()}
     * 就能拿到句柄，<b>不需要 {@code privateLookupIn}，也不查反射缓存</b>。
     * 这一点很关键：{@code privateLookupIn} 在跨模组时可能因模块访问限制失败，
     * 而 {@code publicLookup} 没有这个问题。</p>
     *
     * @param declared 字段的声明类型（用于匹配描述符；传 {@code null} 表示用 {@code Object}）
     */
    /**
     * 取静态字段的 getter 句柄，按「精确类型 → 宽类型」逐级放宽。
     *
     * <p>{@code findStaticGetter} 要求传入的类型<b>精确等于</b>字段声明类型。
     * 而字段可能声明成任何具体实现（{@code HashMap}、{@code ConcurrentHashMap}、
     * 某个私有包装类……）。我们手上往往只有一个由描述符推出来的类型，
     * 两者对不上就直接失败，且不报错。</p>
     *
     * <p>所以这里依次用 {@code declared} / {@code Map} / {@code Object}
     * 三种类型去试。{@code Object} 几乎总能成功，因为字段的引用类型
     * 一定可以赋给 {@code Object}。拿到句柄之后再用 {@code instanceof}
     * 过滤，一样安全。</p>
     */
    public static MethodHandle anyStaticGetter(Class<?> owner, String name, Class<?> declared) {
        java.util.LinkedHashSet<Class<?>> types = new java.util.LinkedHashSet<>();
        if (declared != null) {
            types.add(declared);
        }
        types.add(java.util.Map.class);
        types.add(Object.class);

        for (Class<?> t : types) {
            // 先试公开 Lookup（最省事，且对 public 字段一定成功）
            try {
                return MethodHandles.publicLookup().findStaticGetter(owner, name, t);
            } catch (Throwable ignored) {
                // 试私有
            }
            try {
                MethodHandles.Lookup lookup = lookupOn(owner);
                if (lookup != null) {
                    return lookup.findStaticGetter(owner, name, t);
                }
            } catch (Throwable ignored) {
                // 换下一个类型
            }
        }
        return null;
    }

    /** 取接口方法句柄（用于调用函数式接口的唯一方法）。 */
    public static MethodHandle interfaceMethod(Class<?> iface, String name) {
        try {
            return MethodHandles.publicLookup().findVirtual(iface, name,
                    MethodType.methodType(Object.class, Object[].class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 静态字段安全读

    /**
     * 读一个<b>静态</b>引用字段的值，<b>绝不触发该类的 {@code <clinit>}</b>。
     *
     * <h3>为什么不能用常规手段</h3>
     * <p>下面三种写法都会<b>强制初始化</b>声明该字段的类：</p>
     * <ul>
     *   <li>{@code Field.get(null)}</li>
     *   <li>{@code MethodHandle}（{@code findStaticGetter}）返回的读取器被 {@code invoke}</li>
     *   <li>直接写 {@code Foo.BAR}（编译期就会插入初始化检查）</li>
     * </ul>
     * <p>而这在模组环境里是致命的：任何一个类的静态初始化块都可能做任意事情——
     * 申请显存、调 OpenGL、开网络、加载 native 库。一旦在错误的线程上被我们
     * 顺手触发，后果是<b>JVM 当场 abort</b>，连异常都抓不到。</p>
     *
     * <h3>怎么绕开</h3>
     * <p>{@code Unsafe.staticFieldBase} + {@code staticFieldOffset} 拿到字段的
     * 存储位置，再直接 {@code getObject} 读内存。这条路<b>不走类初始化协议</b>，
     * JVM 不会插入 {@code <clinit>} 检查。</p>
     *
     * <p>副作用：类还没初始化时读到的是 {@code null}（静态字段的默认值）。
     * 这不是错误，只是「现在还没有」——调用方可以稍后再读一次。</p>
     *
     * @return 字段值（可能为 {@code null}）；完全读不到时返回 {@link #NOT_READABLE}
     */
    public static Object readStaticQuietly(java.lang.reflect.Field field) {
        if (field == null) {
            return NOT_READABLE;
        }
        try {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                return NOT_READABLE;
            }
            // 原始类型不可能是我们要找的表，直接放弃（也避免 getObject 类型不符）
            Class<?> ft = field.getType();
            if (ft.isPrimitive()) {
                return NOT_READABLE;
            }
        } catch (Throwable ignored) {
            return NOT_READABLE;
        }
        if (UNSAFE == null || UNSAFE_STATIC_FIELD_BASE == null
                || UNSAFE_STATIC_FIELD_OFFSET == null || UNSAFE_GET_OBJECT == null) {
            return NOT_READABLE;
        }
        try {
            Object base = UNSAFE_STATIC_FIELD_BASE.invoke(UNSAFE, field);
            Object off = UNSAFE_STATIC_FIELD_OFFSET.invoke(UNSAFE, field);
            if (!(off instanceof Long offset)) {
                return NOT_READABLE;
            }
            return UNSAFE_GET_OBJECT.invoke(UNSAFE, base, offset);
        } catch (Throwable ignored) {
            return NOT_READABLE;
        }
    }

    /**
     * 按「类 + 字段名」安全读静态字段；拿不到 {@code Field} 对象也算失败。
     *
     * <p>注意 {@code getDeclaredField} 本身<b>不会</b>触发类初始化，可以放心调用。</p>
     */
    public static Object readStaticQuietly(Class<?> owner, String name) {
        if (owner == null || name == null) {
            return NOT_READABLE;
        }
        try {
            return readStaticQuietly(owner.getDeclaredField(name));
        } catch (Throwable ignored) {
            return NOT_READABLE;
        }
    }

    // ------------------------------------------------------------------ 实例数值字段

    /**
     * 一个「实例原始类型字段」的直接访问器。
     *
     * <p>覆盖 {@code float/double/int/long/short/byte}——血量与各类累加器都是这几种。
     * {@code boolean}/{@code char} 不在其中：它们存不了血量，却因为只有 1~2 字节宽，
     * 一旦用更宽的访问器写就会踩到相邻字段。</p>
     *
     * <p>偏移在构造时算好，之后所有读写都是裸内存访问，不做访问检查、不触发任何回调。</p>
     */
    public static final class NumericField {
        private final java.lang.reflect.Field field;
        private final long offset;
        /** 0=float 1=int 2=double 3=long 4=short 5=byte */
        private final int kind;

        NumericField(java.lang.reflect.Field field, long offset, int kind) {
            this.field = field;
            this.offset = offset;
            this.kind = kind;
        }

        public String name() {
            return field.getName();
        }

        public Class<?> owner() {
            return field.getDeclaringClass();
        }

        /** 该字段是否为 {@code boolean}。 */
        public boolean isBoolean() {
            return field.getType() == boolean.class;
        }

        /**
         * 读成 {@code double}；任何异常返回 {@code NaN}。
         *
         * <p><b>必须按声明宽度读。</b>用更宽的访问器读窄字段会把相邻字节一起读进来，
         * 得到的是永不等于原值的垃圾数据。</p>
         */
        public double get(Object target) {
            try {
                Object v = switch (kind) {
                    case 0 -> UNSAFE_GET_FLOAT.invoke(UNSAFE, target, offset);
                    case 1 -> UNSAFE_GET_INT.invoke(UNSAFE, target, offset);
                    case 2 -> UNSAFE_GET_DOUBLE.invoke(UNSAFE, target, offset);
                    case 4 -> UNSAFE_GET_SHORT.invoke(UNSAFE, target, offset);
                    case 5 -> UNSAFE_GET_BYTE.invoke(UNSAFE, target, offset);
                    default -> UNSAFE_GET_LONG.invoke(UNSAFE, target, offset);
                };
                return v instanceof Number n ? n.doubleValue() : Double.NaN;
            } catch (Throwable ignored) {
                return Double.NaN;
            }
        }

        /**
         * 按字段<b>声明宽度</b>写回；失败返回 {@code false}。
         *
         * <h3>为什么这里必须逐类型对应</h3>
         * <p>{@code Unsafe.putX} 写入的是 X 的固定字节数，它不检查目标字段有多宽。
         * 拿 4 字节的 {@code putInt} 去写 1 字节的 {@code boolean}，多出来的 3 字节会
         * 落在紧随其后的字段上——如果那是对象引用，引用就被改成了野指针，
         * 下一次 GC 扫到它会直接以 {@code EXCEPTION_ACCESS_VIOLATION} 结束进程。
         * 这是绕过写屏障的裸内存访问，JVM 不会给出任何 Java 异常。</p>
         *
         * <p>所以候选里彻底排除了 {@code boolean} 与 {@code char}（见 {@link #numericFieldsOf}），
         * 而 {@code byte}/{@code short} 既然保留，就必须用 {@code putByte}/{@code putShort}
         * 这两个宽度一致的访问器，绝不能用 {@code putInt} 顶替。</p>
         */
        public boolean set(Object target, double value) {
            try {
                switch (kind) {
                    case 0 -> UNSAFE_PUT_FLOAT.invoke(UNSAFE, target, offset, (float) value);
                    case 1 -> UNSAFE_PUT_INT.invoke(UNSAFE, target, offset, (int) value);
                    case 2 -> UNSAFE_PUT_DOUBLE.invoke(UNSAFE, target, offset, value);
                    case 4 -> UNSAFE_PUT_SHORT.invoke(UNSAFE, target, offset, (short) value);
                    case 5 -> UNSAFE_PUT_BYTE.invoke(UNSAFE, target, offset, (byte) value);
                    default -> UNSAFE_PUT_LONG.invoke(UNSAFE, target, offset, (long) value);
                }
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Override
        public String toString() {
            return owner().getName() + '#' + field.getName();
        }
    }

    /** 该类是否支持实例数值字段访问（Unsafe 那一套是否可用）。 */
    public static boolean supportsNumericFields() {
        return UNSAFE != null && UNSAFE_OBJECT_FIELD_OFFSET != null
                && UNSAFE_GET_FLOAT != null && UNSAFE_PUT_FLOAT != null
                && UNSAFE_GET_INT != null && UNSAFE_PUT_INT != null
                && UNSAFE_GET_DOUBLE != null && UNSAFE_PUT_DOUBLE != null
                && UNSAFE_GET_LONG != null && UNSAFE_PUT_LONG != null
                && UNSAFE_GET_SHORT != null && UNSAFE_PUT_SHORT != null
                && UNSAFE_GET_BYTE != null && UNSAFE_PUT_BYTE != null;
    }

    /** 类名 → 它的实例数值字段表（含父类），按声明顺序。 */
    private static final java.util.Map<String, List<NumericField>> NUMERIC_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 这个类是不是「引擎 / 平台」的类——它们的字段一律不许碰。
     *
     * <h3>为什么必须排除</h3>
     * <p>{@code Entity} 上有 49 个、{@code LivingEntity} 上有 50 个
     * 「非 static 非 final 的原始数值字段」，全是引擎的核心运行状态：
     * 实体 id、tick 计数、受伤/死亡计时、坐标与旋转、各类冷却计数器。</p>
     *
     * <p>把这些字段当成「血量累加器」去加减，会立刻让实体进入自相矛盾的
     * 状态，最终表现是 JVM 级崩溃——例如属性表查表越界
     * （{@code AttributeMap.getValue}）、或目标自己的编解码器拿到非法数据
     * （{@code Integer.parseUnsignedInt} 读野地址）。</p>
     *
     * <p>真正的血量累加器一定是<b>目标模组自己定义的</b>，
     * 不可能落在 vanilla 或加载器的类里。所以整段排除是安全且必要的。</p>
     */
    private static boolean isEngineClass(String cn) {
        return cn.startsWith("java.") || cn.startsWith("javax.")
                || cn.startsWith("jdk.") || cn.startsWith("sun.")
                || cn.startsWith("com.mojang.")
                || cn.startsWith("net.minecraft.")
                || cn.startsWith("net.minecraftforge.")
                || cn.startsWith("cpw.mods.")
                || cn.startsWith("org.spongepowered.")
                || cn.startsWith("it.unimi.")
                || cn.startsWith("io.netty.");
    }

    /**
     * 枚举一个类（含父类）上所有实例原始类型字段。
     *
     * <p>跳过 {@code static} 与 {@code final}——血量累加器必须是可变的实例状态。
     * 引擎类（{@code net.minecraft.*} 等）整体跳过，避免把原版的 id、tick、
     * 受伤/死亡计时这些核心状态扫进来。</p>
     *
     * <p>再按<b>类型</b>排除 {@code boolean} 与 {@code char}：它们既存不了血量，
     * 又只有 1~2 字节宽，是最容易被越界写踩坏邻字段的一类，收益为零、风险最高。</p>
     */
    public static List<NumericField> numericFieldsOf(Class<?> type) {
        if (type == null || !supportsNumericFields()) {
            return List.of();
        }
        String key = type.getName();
        List<NumericField> cached = NUMERIC_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        List<NumericField> out = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            String cn = c.getName();
            if (isEngineClass(cn)) {
                continue;
            }
            java.lang.reflect.Field[] declared;
            try {
                declared = c.getDeclaredFields();
            } catch (Throwable ignored) {
                continue;
            }
            for (java.lang.reflect.Field f : declared) {
                int mod = 0;
                try {
                    mod = f.getModifiers();
                } catch (Throwable ignored) {
                    continue;
                }
                if (java.lang.reflect.Modifier.isStatic(mod)
                        || java.lang.reflect.Modifier.isFinal(mod)) {
                    continue;
                }
                Class<?> ft = f.getType();
                int kind;
                if (ft == float.class) {
                    kind = 0;
                } else if (ft == int.class) {
                    kind = 1;
                } else if (ft == double.class) {
                    kind = 2;
                } else if (ft == long.class) {
                    kind = 3;
                } else if (ft == short.class) {
                    kind = 4;
                } else if (ft == byte.class) {
                    kind = 5;
                } else {
                    // boolean / char 不是「能存血量的数值」，而且只有 1~2 字节宽。
                    // 它们既不可能成为血量容器，又是越界写的高危对象，直接排除。
                    continue;
                }
                try {
                    Object raw = UNSAFE_OBJECT_FIELD_OFFSET.invoke(UNSAFE, f);
                    if (raw instanceof Long off && off >= 0L) {
                        out.add(new NumericField(f, off, kind));
                    }
                } catch (Throwable ignored) {
                    // 拿不到偏移就跳过这个字段
                }
            }
        }
        List<NumericField> result = List.copyOf(out);
        NUMERIC_CACHE.put(key, result);
        return result;
    }

    // ------------------------------------------------------------------ 通用低层读写

    /** 实例字段偏移；拿不到返回 {@code -1}。 */
    public static long objectFieldOffset(java.lang.reflect.Field field) {
        if (field == null || UNSAFE == null || UNSAFE_OBJECT_FIELD_OFFSET == null) {
            return -1L;
        }
        try {
            Object raw = UNSAFE_OBJECT_FIELD_OFFSET.invoke(UNSAFE, field);
            return raw instanceof Long off ? off : -1L;
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    /** 读实例字段（对象类型）。 */
    public static Object getObject(Object base, long offset) {
        if (base == null || offset < 0L || UNSAFE == null || UNSAFE_GET_OBJECT == null) {
            return null;
        }
        try {
            return UNSAFE_GET_OBJECT.invoke(UNSAFE, base, offset);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 写实例字段（对象类型）。 */
    public static boolean putObject(Object base, long offset, Object value) {
        if (base == null || offset < 0L || UNSAFE == null || UNSAFE_PUT_OBJECT == null) {
            return false;
        }
        try {
            UNSAFE_PUT_OBJECT.invoke(UNSAFE, base, offset, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 读实例 int 字段。 */
    public static int getInt(Object base, long offset) {
        if (base == null || offset < 0L || UNSAFE == null || UNSAFE_GET_INT == null) {
            return 0;
        }
        try {
            Object raw = UNSAFE_GET_INT.invoke(UNSAFE, base, offset);
            return raw instanceof Integer i ? i : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** 写实例 int 字段。 */
    public static boolean putInt(Object base, long offset, int value) {
        if (base == null || offset < 0L || UNSAFE == null || UNSAFE_PUT_INT == null) {
            return false;
        }
        try {
            UNSAFE_PUT_INT.invoke(UNSAFE, base, offset, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 写静态字段（对象类型），<b>不触发类初始化</b>。
     *
     * <p>返回值只表示 Unsafe 调用是否成功；调用方应回读确认。</p>
     */
    public static boolean writeStaticQuietly(java.lang.reflect.Field field, Object value) {
        if (field == null || UNSAFE == null || UNSAFE_STATIC_FIELD_BASE == null
                || UNSAFE_STATIC_FIELD_OFFSET == null || UNSAFE_PUT_OBJECT == null) {
            return false;
        }
        try {
            Object base = UNSAFE_STATIC_FIELD_BASE.invoke(UNSAFE, field);
            Object raw = UNSAFE_STATIC_FIELD_OFFSET.invoke(UNSAFE, field);
            if (!(raw instanceof Long offset)) {
                return false;
            }
            UNSAFE_PUT_OBJECT.invoke(UNSAFE, base, offset, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
