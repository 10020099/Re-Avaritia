package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 线程探测：从<b>活着的线程</b>反查类的真实加载器。
 *
 * <h2>为什么线程是突破口</h2>
 * <p>有些模组把自己的类定义在自定义 {@code ClassLoader} 里（甚至
 * {@code defineHiddenClass}）。这些类有两个特点：</p>
 * <ul>
 *   <li>{@code Class.forName(名字, false, 任何常规加载器)} 一律失败——
 *       它们不在应用类路径上；</li>
 *   <li>{@code Class.getDeclaredFields()} 也可能返回空数组——
 *       因为反射缓存被定期清空。</li>
 * </ul>
 *
 * <p>但有一处信息是<b>免费且可靠</b>的：线程的调用栈。
 * {@link Thread#getAllStackTraces()} 给出的每一帧都带着
 * <b>完整的类名</b>，而那个线程自己持有<b>正确的上下文加载器</b>。</p>
 *
 * <p>两者一结合，就同时解决了「不知道叫什么」和「不知道用哪个加载器」：</p>
 * <pre>
 * 栈帧 → 类名 "plz.lizi.supersteve.item.Cutter"
 * 线程 → contextClassLoader（真正定义过这个类的那个）
 * 加载器 + 类名 → Class 对象
 * </pre>
 *
 * <p>而且这也解释了「为什么按 jar 枚举类名仍然失败」：
 * 枚举出名字只是一半，另一半是那个能解析这些名字的加载器 ——
 * 它不在任何我们能猜到的地方，只挂在别人自己的线程上。</p>
 *
 * <h2>同时能看清那个周期任务</h2>
 * <p>这类实现往往还会跑一个周期性任务（清反射缓存、推进状态等）。
 * 把它的线程名、周期、栈顶几帧打出来，就能确认它在做什么 ——
 * 这比猜测可靠得多。</p>
 */
public final class ThreadProbe {

    /** 诊断开关：{@code -Davaritia.ward.diag=true}。 */
    private static final boolean DIAG = Boolean.getBoolean("avaritia.ward.diag");

    /** 已经探测过的线程名（线程名通常稳定，按名字去重足够）。 */
    private static final Set<String> SEEN_THREADS = ConcurrentHashMap.newKeySet();

    /** 已成功解析的「类名 → Class」，供后续复用。 */
    private static final Map<String, Class<?>> RESOLVED = new ConcurrentHashMap<>();

    /**
     * 全局累积的加载器池。
     *
     * <p>为什么需要池：一个线程自己是 {@code java.lang.Thread} 或一个 lambda，
     * 它的 {@code getContextClassLoader()} 常常是<b>系统加载器</b>，
     * 而栈帧里出现的模组类却是由<b>别的加载器</b>定义的。
     * 于是「拿线程的加载器去解析栈帧里的类名」必然失败。</p>
     *
     * <p>解法：凡是任何地方成功解析出的类，都把它所在的环境记下来；
     * 后续遇到解析不了的类名，就用池子里所有加载器轮流试一遍。
     * 这和「按名猜加载器」完全不同——池子里的加载器都是<b>实际验证过可用</b>的。</p>
     */
    private static final java.util.List<ClassLoader> LOADER_POOL =
            java.util.Collections.synchronizedList(new ArrayList<>());

    /** 把某个类的加载器加进池子。 */
    public static void offerLoader(Class<?> c) {
        if (c == null) {
            return;
        }
        ClassLoader l = c.getClassLoader();
        if (l != null && !LOADER_POOL.contains(l)) {
            LOADER_POOL.add(l);
        }
    }

    /** 报告过的可疑类（避免重复刷屏）。 */
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    /** {@code sun.misc.Unsafe} 实例；不可用时为 null。 */
    private static final Object UNSAFE;

    /** {@code Unsafe.getObject(Object,long)}；不可用时为 null。 */
    private static final Method UNSAFE_GET_OBJECT;

    /** {@code Thread.target} 的字段偏移；-1 表示不可用。 */
    private static final long THREAD_TARGET_OFFSET;

    static {
        Object unsafe = null;
        Method getObject = null;
        long offset = -1L;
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
                getObject = uc.getMethod("getObject", Object.class, long.class);
                Method ofo = uc.getMethod("objectFieldOffset", java.lang.reflect.Field.class);
                java.lang.reflect.Field target = Thread.class.getDeclaredField("target");
                Object raw = ofo.invoke(unsafe, target);
                if (raw instanceof Long l) {
                    offset = l;
                }
            }
        } catch (Throwable ignored) {
            // 任一环节失败：整体停用，退回普通加载器路径
        }
        UNSAFE = unsafe;
        UNSAFE_GET_OBJECT = getObject;
        THREAD_TARGET_OFFSET = offset;
    }

    private ThreadProbe() {
    }

    /**
     * 扫描所有线程，从栈帧里挖出模组类并交给回调处理。
     *
     * @param sink 每解析出一个 {@code Class} 就回调一次
     * @return 本次新解析出的类数量
     */
    public static int probe(java.util.function.Consumer<Class<?>> sink) {
        Map<Thread, StackTraceElement[]> all;
        try {
            all = Thread.getAllStackTraces();
        } catch (Throwable t) {
            return 0;
        }

        int fresh = 0;
        int modThreads = 0;
        for (Map.Entry<Thread, StackTraceElement[]> entry : all.entrySet()) {
            Thread thread = entry.getKey();
            StackTraceElement[] stack = entry.getValue();
            if (thread == null || stack == null || stack.length == 0) {
                continue;
            }

            // 只关心栈里有「非 JDK、非原版」帧的线程 —— 那才是模组自己的线程
            List<String> modFrames = collectModFrames(stack);
            if (modFrames.isEmpty()) {
                continue;
            }
            modThreads++;

            // 拿这个线程能用的加载器：先上下文加载器，再线程自身类的加载器
            List<ClassLoader> loaders = candidateLoaders(thread);
            if (loaders.isEmpty()) {
                continue;
            }

            boolean firstSight = SEEN_THREADS.add(thread.getName());
            if (firstSight) {
                // 无条件输出：这是判断「探测有没有生效」的唯一依据
                Const.LOGGER.debug("线程探测: 线程「{}」加载器={} 顶帧={}",
                        thread.getName(), describe(loaders.get(0)), headOf(modFrames));
            }

            for (String className : modFrames) {
                Class<?> resolved = resolve(className, loaders);
                if (resolved == null) {
                    continue;
                }
                if (RESOLVED.putIfAbsent(className, resolved) == null) {
                    fresh++;
                    // 无条件输出：解析出类是最关键的进展信号
                    if (REPORTED.add(className) && !isNoise(className)) {
                        Const.LOGGER.debug("线程探测: 解析出 {}（线程「{}」）",
                                className, thread.getName());
                    }
                }
                try {
                    sink.accept(resolved);
                } catch (Throwable ignored) {
                    // 单个类处理失败不影响其它
                }
            }
        }
        // 每次探测给一行汇总，便于确认它到底跑了没有
        Const.LOGGER.debug("线程探测: 本轮 {} 个模组线程，新解析 {} 个类，累计 {} 个",
                modThreads, fresh, RESOLVED.size());
        return fresh;
    }

    /** 从一堆加载器里逐个尝试解析类名。 */
    private static Class<?> resolve(String className, List<ClassLoader> loaders) {
        Class<?> cached = RESOLVED.get(className);
        if (cached != null) {
            return cached;
        }
        // 先用本线程的加载器
        for (ClassLoader loader : loaders) {
            try {
                Class<?> c = Class.forName(className, false, loader);
                offerLoader(c);
                return c;
            } catch (Throwable ignored) {
                // 换下一个
            }
        }
        // 再用全局池：池里的加载器都是「实际解析成功过」的，命中率高得多。
        // 少了这一步，线程自己是 JDK 类、而栈帧里是模组类的情况永远解析不出来。
        java.util.List<ClassLoader> pool;
        synchronized (LOADER_POOL) {
            pool = new ArrayList<>(LOADER_POOL);
        }
        for (ClassLoader loader : pool) {
            try {
                Class<?> c = Class.forName(className, false, loader);
                return c;
            } catch (Throwable ignored) {
                // 换下一个
            }
        }
        return null;
    }

    /**
     * 从线程收集可用于解析栈帧的加载器。
     *
     * <p>这里不能使用全局「已见过加载器」集合过滤返回值。多个模组线程通常共用
     * {@code TransformingClassLoader}；若第一个渲染线程先把它标记为已见，后续真正
     * 目标线程就会得到空列表，栈顶类永远不会尝试解析。去重只能在<b>本次线程</b>
     * 内进行。</p>
     *
     * <p>除此之外，线程的 {@code target Runnable} 是关键：线程本身通常只是
     * {@code java.lang.Thread}，上下文加载器也可能是通用加载器；但 Runnable lambda
     * 由实际业务类创建，其类加载器就是定义该业务类的加载器。读取 target 只用于
     * 观测，不修改线程、Runnable 或目标类。</p>
     */
    private static List<ClassLoader> candidateLoaders(Thread thread) {
        List<ClassLoader> out = new ArrayList<>(6);
        Set<ClassLoader> local = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        tryAdd(out, local, thread.getContextClassLoader());
        try {
            tryAdd(out, local, thread.getClass().getClassLoader());
        } catch (Throwable ignored) {
            // 跳过
        }
        Object target = threadTarget(thread);
        if (target != null) {
            try {
                tryAdd(out, local, target.getClass().getClassLoader());
            } catch (Throwable ignored) {
                // 跳过
            }
        }
        // 补齐父加载器链；有些类由父级定义。
        for (int i = 0; i < out.size() && i < 6; i++) {
            try {
                tryAdd(out, local, out.get(i).getParent());
            } catch (Throwable ignored) {
                // 跳过
            }
        }
        return out;
    }

    private static void tryAdd(List<ClassLoader> out, Set<ClassLoader> local, ClassLoader loader) {
        if (loader != null && local.add(loader)) {
            out.add(loader);
        }
    }

    /**
     * 只读取得 Thread.target。
     *
     * <p>JDK 17 的模块边界通常会拒绝 {@code setAccessible(true)}，所以优先使用
     * {@code sun.misc.Unsafe} 的 objectFieldOffset/getObject。该操作不改内存，
     * 只读取 Runnable 引用；失败时返回 null，后续仍退回普通加载器路径。</p>
     */
    private static Object threadTarget(Thread thread) {
        if (THREAD_TARGET_OFFSET < 0L || UNSAFE == null || UNSAFE_GET_OBJECT == null) {
            return null;
        }
        try {
            return UNSAFE_GET_OBJECT.invoke(UNSAFE, thread, THREAD_TARGET_OFFSET);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 从栈里挑出「非 JDK、非原版」的帧，返回去重后的类名。 */
    private static List<String> collectModFrames(StackTraceElement[] stack) {
        Set<String> names = new LinkedHashSet<>();
        for (StackTraceElement frame : stack) {
            String cn = frame.getClassName();
            if (cn == null || cn.isEmpty()) {
                continue;
            }
            if (isNoise(cn)) {
                continue;
            }
            names.add(cn);
        }
        return new ArrayList<>(names);
    }

    /** 判断某个类名是否属于「不关心的范围」。 */
    private static boolean isNoise(String className) {
        return className.startsWith("java.")
                || className.startsWith("javax.")
                || className.startsWith("jdk.")
                || className.startsWith("sun.")
                || className.startsWith("com.sun.")
                || className.startsWith("net.minecraft")
                || className.startsWith("net.minecraftforge")
                || className.startsWith("cpw.mods")
                || className.startsWith("org.spongepowered")
                || className.startsWith("com.mojang")
                || className.startsWith("committee.nova.mods.avaritia")
                || className.startsWith("io.netty")
                || className.startsWith("org.lwjgl")
                || className.startsWith("it.unimi");
    }

    private static String headOf(List<String> frames) {
        if (frames.isEmpty()) {
            return "?";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(3, frames.size()); i++) {
            if (i > 0) {
                sb.append(" <- ");
            }
            sb.append(frames.get(i));
        }
        return sb.toString();
    }

    private static String describe(ClassLoader loader) {
        if (loader == null) {
            return "bootstrap";
        }
        String name = loader.getClass().getName();
        int slash = name.indexOf('/');
        return slash >= 0 ? name.substring(0, slash) : name;
    }

    /**
     * 诊断用：把疑似「周期任务」的线程信息打出来。
     *
     * <p>只看名字和栈顶，不干预它 —— 目的是确认它在做什么，
     * 而不是去动它。这类线程往往负责推进状态或清理缓存，
     * 它们的存在本身就是解释很多现象的关键。</p>
     */
    public static void dumpSuspiciousThreads() {
        if (!DIAG) {
            return;
        }
        Map<Thread, StackTraceElement[]> all;
        try {
            all = Thread.getAllStackTraces();
        } catch (Throwable t) {
            return;
        }
        for (Map.Entry<Thread, StackTraceElement[]> entry : all.entrySet()) {
            Thread thread = entry.getKey();
            StackTraceElement[] stack = entry.getValue();
            if (thread == null || stack == null) {
                continue;
            }
            List<String> modFrames = collectModFrames(stack);
            if (modFrames.isEmpty()) {
                continue;
            }
            // 只报一次
            if (!REPORTED.add("THREAD:" + thread.getName())) {
                continue;
            }
            Const.LOGGER.debug("线程探测: 线程「{}」daemon={} 优先级={} 模组帧={} 顶帧={}",
                    thread.getName(), thread.isDaemon(), thread.getPriority(),
                    modFrames.size(), headOf(modFrames));
        }
    }

    /** 供外部查询：某个类名是否已经被解析出来。 */
    public static Class<?> resolved(String className) {
        return RESOLVED.get(className);
    }
}
