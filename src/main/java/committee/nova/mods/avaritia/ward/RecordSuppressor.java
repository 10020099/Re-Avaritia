package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.io.File;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 抑制「外部记录值」对读数的压制。
 *
 * <h2>问题形状</h2>
 * <p>有一类实现不改血，而是<b>在 {@code getHealth()} 外面套一层夹取</b>：</p>
 * <pre>
 * public float getHealth() {
 *     return Math.min(原始值, 外部表里记录的递减值);
 * }
 * </pre>
 * <p>外层表里那个值只减不增，于是读数一路掉到 0，而<b>同步槽始终是满的</b>。
 * 这正是「往槽里写 20.0 成功、但读数纹丝不动」的原因。</p>
 *
 * <h2>原理：让 {@code min()} 自己失效</h2>
 * <p>夹取是 {@code Math.min(真值, 记录值)}。既然如此，只要让
 * <b>记录值 ≥ 真值</b>，结果就等于真值——夹取逻辑不攻自破。</p>
 * <p>维护一个 Map 里的条目是纯<b>数据结构操作</b>：不碰方法体，
 * 因此完全不受 {@code Instrumentation.retransformClasses} 影响
 * （那是抹字节码，抹不掉数据）。</p>
 *
 * <h2>两阶段识别（关键）</h2>
 * <p>不能在启动时就判断「哪张表是夹取表」——那时它<b>还是空的</b>，
 * 表里没有任何条目可供检查。第一版就是这么失败的：扫描了 15675 个类，
 * 全部因为 {@code isEmpty()} 被跳过。</p>
 * <p>所以分两步：</p>
 * <ol>
 *   <li><b>启动时</b>：把所有 {@code static Map} 字段<b>无条件</b>收集起来，不管空不空；</li>
 *   <li><b>运行时</b>：每 tick 检查这些表里有没有<b>当前受保护实体</b>的条目，
 *       且值是 {@link Number}。命中的表锁进 {@link #CONFIRMED}，
 *       之后只维护确认过的表。</li>
 * </ol>
 *
 * <h2>只改已存在的条目</h2>
 * <p>不插入新条目：那些表可能有「实体不在表里 = 不受影响」的语义，
 * 凭空插入会改变别人的行为。需要维护的条目在实体开始受压制时必然已存在。</p>
 */
public final class RecordSuppressor {

    /**
     * 扫描过程中见到的静态 Map。
     *
     * <p>现在只用它做一件事：识别「类名 → 字节」形态的表，交给
     * {@link ReflectAccess#offerByteSource} 作为 class 字节的备用来源。
     * <b>不再有任何「往这些表里回写数值」的动作</b>——那条路已经不需要了，
     * 改写被提前短路之后，血量读取走的是原版实现。</p>
     */
    private static final List<Map<Object, Object>> CANDIDATES = new ArrayList<>();

    private static boolean scanned;

    /** 注册表扫描是否已做（只做一次）。 */
    private static boolean registryScanned;

    /** 按实体去重：UUID → 上次处理的 gameTime。 */
    private static final Map<UUID, Long> LAST_TICK = new ConcurrentHashMap<>();

    private static final Set<String> SKIPPED = ConcurrentHashMap.newKeySet();

    /** 所有 jar 里的类名（含内部类），只收集一次。 */
    private static final Set<String> ALL_CLASS_NAMES = new LinkedHashSet<>();

    /** 诊断开关：{@code -Davaritia.ward.diag=true}。 */
    private static final boolean DIAG = Boolean.getBoolean("avaritia.ward.diag");

    /** 类全名 → 它所在的 jar（绝对路径）。 */
    private static final Map<String, String> CLASS_TO_JAR = new java.util.concurrent.ConcurrentHashMap<>();

    /** jar 绝对路径 → 该 jar 里的全部类名。 */
    private static final Map<String, Set<String>> JAR_CLASSES = new java.util.concurrent.ConcurrentHashMap<>();

    /** 已经展开过的 jar（按 jar 路径去重，而不是按加载器）。 */
    private static final Set<String> EXPANDED_JARS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 上次遍历实体做 jar 展开的 gameTime（限频用）。
     *
     * <p>初值必须是 {@code 0} 而不是 {@link Long#MIN_VALUE}。
     * 用后者会让 {@code now - last} 溢出：{@code 1000 - Long.MIN_VALUE}
     * 回绕成负数，{@code >= 20} 恒为 false，于是这段逻辑<b>永远不执行</b>，
     * 而且不报错、不打日志——极难察觉。0 是安全的：gameTime 从 0 开始。</p>
     */
    private static long lastExpandTick = 0L;

    /** 上次线程探测的 gameTime（限频用，线程栈扫描比实体遍历贵）。 */
    private static long lastThreadProbTick = 0L;

    /**
     * 已经检查过的类（按对象身份去重）。
     *
     * <p>这是解决「卡顿 + 日志爆炸」的关键。</p>
     *
     * <p>之前每 tick 都会对玩家类链做一次递归展开，把沿路的类（{@code Brain}、
     * {@code StateDefinition}、{@code IdMapper} ……）重新枚举字段、重新解析类型、
     * 重新查找句柄、重新失败、重新写日志。同一个类被检查上万次，
     * 日志涨到 29MB，服务端每 tick 白烧几百次反射 —— 表现为进世界后卡半天。</p>
     *
     * <p>而一个类的静态字段集合是<b>不变</b>的，检查一次就够了。
     * 用 {@link java.util.IdentityHashMap} 语义去重，之后每 tick 只剩
     * 「确认表」和「维护已确认表」两件轻活。</p>
     */
    private static final Set<Class<?>> INSPECTED =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /** 已经报告过的「拿不到句柄」的 类#字段，避免同一失败反复刷屏。 */
    private static final Set<String> REPORTED_FAILURES = ConcurrentHashMap.newKeySet();

    /** 线程探测已执行的轮数（只做前几轮，之后停止）。 */
    private static int PROBE_ROUNDS = 0;

    /** 实体列表展开已执行的轮数。 */
    private static int EXPAND_ROUNDS = 0;

    private RecordSuppressor() {
    }

    /**
     * 每 tick 调用一次。
     *
     * @param entity 受保护实体
     */
    public static void suppress(LivingEntity entity) {
        if (entity == null || entity.level() == null) {
            return;
        }
        // ★ 只对「穿戴齐全的实体」工作 —— 在这里再判一次，不看调用方。
        //
        // 调用方（服务端心跳、客户端 tick）前面已经有各自的穿戴判定，但那属于
        // 「调用方自觉」。占位一旦发生就收不回来，所以真正的门槛必须放在本方法内部：
        // 将来任何新的调用点都不会绕过它，「只对穿戴者生效」这条性质由本类自己保证。
        //
        // 判据来源：四件套穿齐（原版装备槽），与其它防护层用的是同一个判据。
        if (!InfinityWard.hasFullSet(entity)) {
            return;
        }
        // 超级防御关闭时不做任何占位/扫描工作
        if (!InfinityWard.SUPER_DEFENSE) {
            return;
        }
        // ★ 客户端也必须跑。
        //
        // 这里曾经有个致命错误：第一行就 `if (isClientSide()) return;`。
        // 但「死亡界面」是<b>客户端</b>根据自己的血量弹出来的 ——
        // 客户端同样会被夹取（走客户端那张表），
        // 而服务端这边怎么补都影响不到客户端的判断。
        // 所以两端都要抑制。
        // 注意：这里做过一次错误的「全局限频」——用一个 static long 记录上一条
        // 处理过的 gameTime，本意是每 tick 只跑一次。但调用方是「每个玩家调用一次」，
        // 于是第一个玩家独占了这个 tick，其余玩家全被跳过。
        // 现在是按实体去重：同一个实体在同一 tick 只处理一次。
        long now = entity.level().getGameTime();
        Long prev = LAST_TICK.get(entity.getUUID());
        if (prev != null && prev == now) {
            return;
        }
        LAST_TICK.put(entity.getUUID(), now);

        if (!scanned) {
            scanned = true;
            discover();
        }

        // ★ 延迟重扫：一次性扫描时「类还没初始化、静态字段还是 null」的那些，
        //   在这里慢慢补齐。预算固定（每 tick 最多 RESCAN_BUDGET 个），
        //   且只做 Unsafe 内存读，不加载类、不解析字节、不触发初始化，
        //   所以无论重试表多大，本方法的耗时都有硬上界。
        drainRetries();

        // ★★ 线程探测：找出那些「按名加载不到」的类。
        //
        // 线程把两半信息同时给了出来：
        //   栈帧 → 完整的类名（那些类此刻正在执行，名字一定是对的）
        //   线程 → 上下文加载器
        //
        // 但 {@code Thread.getAllStackTraces()} 本身很贵（要等所有线程到安全点），
        // 所以只在前几轮做几次，之后不再重复 —— 类一旦解析出来就缓存住了，
        // 后续每 tick 反复扫线程纯属浪费，而且会把服务端拖卡。
        if (PROBE_ROUNDS < 3) {
            long now0 = entity.level().getGameTime();
            if (now0 - lastThreadProbTick >= 40L || now0 < lastThreadProbTick) {
                lastThreadProbTick = now0;
                PROBE_ROUNDS++;
                try {
                    ThreadProbe.probe(new java.util.function.Consumer<Class<?>>() {
                        @Override
                        public void accept(Class<?> cls) {
                            inspectFromInstance(cls);
                        }
                    });
                    ThreadProbe.dumpSuspiciousThreads();
                } catch (Throwable ignored) {
                    // 探测失败不影响其它路径
                }
            }
        }

        // 每次都用「当前实体的类」再展开一次。从实例 getClass() 拿到的 Class 永远正确。
        inspectFromInstance(entity);

        // 从注册表里的物品/方块/实体类型反查类。
        inspectRegistryObjects();

        // ★ 从场上其它实体的类取加载器再展开一次。
        // 限频：每 20 tick 做一次就够，避免每 tick 遍历全部实体。
        // 从场上其它实体的类取加载器再展开。同样只做前几轮：
        // 每个 jar 一旦展开过就记在 EXPANDED_JARS 里，之后没必要再遍历实体列表。
        long now2 = entity.level().getGameTime();
        if (EXPAND_ROUNDS < 6 && (now2 - lastExpandTick >= 20L || now2 < lastExpandTick)) {
            lastExpandTick = now2;
            EXPAND_ROUNDS++;
            expandFromLiveEntities(entity);
        }

        // 到这里为止，所有能到达的类都已经把「去重集合」占好位了。
        // 这一步之后不再有任何「读取对方数据表 / 每 tick 回写数值」的动作：
        // 改写被短路之后，血量读取、tick 入口、死亡判定都是原版实现，
        // 由常规防护层（血量槽、死亡计时、移除守卫）直接负责。
    }

    // ------------------------------------------------------------------ 扫描

    /** 收集 mods 目录下所有 jar 里顶层类的静态 Map 字段。只做一次。 */
    private static void discover() {
        Set<String> classNames = collectModClassNames();
        ALL_CLASS_NAMES.addAll(classNames);
        if (classNames.isEmpty()) {
            Const.LOGGER.debug("记录抑制: 未从 mods 目录取到类名，本层停用");
            return;
        }

        int tried = 0;
        int skipped = 0;
        for (String name : classNames) {
            if (SKIPPED.contains(name)) {
                continue;
            }
            // ★ 跳过原版与第三方库类：它们不是任何模组的状态表，
            // 逐个解析 class 字节是纯浪费。
            //
            // 实测这一条把启动扫描从两万多个类降到千级；此前玩家进入世界
            // 时会长时间卡住（区块不加载、实体不动），主因就在这里。
            if (isLibraryClass(name)) {
                skipped++;
                continue;
            }
            tried++;
            Class<?> type = resolveClass(name);
            if (type == null) {
                SKIPPED.add(name);
                continue;
            }
            try {
                inspect(type);
            } catch (Throwable ignored) {
                // 单个类失败不影响其它
            }
        }

        Const.LOGGER.debug("防护预占: 扫描 {} 个类（跳过原版/库 {} 个），完成去重集合占位",
                tried, skipped);
    }

    /**
     * 判断某个类名是否属于「原版运行时或第三方库」，批量扫描时直接跳过。
     *
     * <p>这些类不可能持有某个模组的状态表，逐个解析 class 字节只会白烧启动时间。</p>
     */
    private static boolean isLibraryClass(String name) {
        return name.startsWith("net.minecraft.")
                || name.startsWith("net.minecraftforge.")
                || name.startsWith("cpw.mods.")
                || name.startsWith("com.mojang.")
                || name.startsWith("org.spongepowered.")
                || name.startsWith("org.objectweb.")
                || name.startsWith("java.")
                || name.startsWith("javax.")
                || name.startsWith("jdk.")
                || name.startsWith("sun.")
                || name.startsWith("com.sun.")
                || name.startsWith("io.netty.")
                || name.startsWith("org.lwjgl.")
                || name.startsWith("it.unimi.")
                || name.startsWith("com.google.")
                || name.startsWith("org.apache.")
                || name.startsWith("org.slf4j.")
                || name.startsWith("kotlin.")
                || name.startsWith("kotlinx.")
                || name.startsWith("gnu.trove.")
                || name.startsWith("oshi.")
                || name.startsWith("com.electronwill.")
                || name.startsWith("org.joml.")
                || name.startsWith("com.github.benmanes.");
    }

    /**
     * 收集某个类的静态 Map 字段。
     *
     * <h3>为什么用「双路取字段」</h3>
     * <p>只用一种方式会漏：</p>
     * <ul>
     *   <li>{@code Class.getDeclaredFields()} —— 走反射缓存，而有些实现会
     *       <b>定期把这个缓存清空</b>（每几百毫秒一次），于是时好时坏，
     *       表现为「类拿到了、字段一个都没有」；</li>
     *   <li>解析 {@code .class} 字节 —— 不依赖缓存，但要求能取到字节。
     *       自定义加载器往往只重写 {@code findClass}、不重写
     *       {@code getResourceAsStream}，按常规方式拿不到资源。</li>
     * </ul>
     *
     * <p>所以两路都走，谁先成功用谁。反射这条路即使缓存被清，
     * 在「刚被清空但还没清第二次」的窗口里也常常可用；
     * 字节解析这条路则是稳定的兜底。</p>
     *
     * <p>取到字段之后统一用 {@code MethodHandles} 生成调用点，
     * <b>不依赖反射缓存</b>，这一点是稳的。</p>
     */
    private static void inspect(Class<?> type) {
        if (type == null) {
            return;
        }
        ClassLoader loader = type.getClassLoader() != null
                ? type.getClassLoader()
                : RecordSuppressor.class.getClassLoader();

        // 路一：解析 .class 字节（不查缓存）
        java.util.List<ReflectAccess.FieldInfo> parsed = ReflectAccess.fieldsOf(type);
        if (parsed.isEmpty() && REPORTED_FAILURES.add("NOFIELDS:" + type.getName())) {
            // 报一次就够。「类拿到了但字段空」和「类根本没拿到」必须能分开，
            // 但这类输出上一轮单独产生了 6234 行，所以到上限后不再逐条打。
            int n = EMPTY_COUNT.incrementAndGet();
            if (n <= MAX_DIAG_LINES) {
                Const.LOGGER.debug("记录抑制: [字段清单为空] {} → {}", type.getName(),
                        ReflectAccess.diagnose(type));
            } else if (n == MAX_DIAG_LINES + 1) {
                Const.LOGGER.debug("记录抑制: [字段清单为空] 已达 {} 条上限，后续只计数不再逐条打印",
                        MAX_DIAG_LINES);
            }
        }
        // 字段名 → 泛型签名。只解析一次字节，后面直接用。
        // 空集合要不要占位全靠它，所以必须传下去，不能在循环里重复解析。
        Map<String, String> signatures = new java.util.HashMap<>();
        for (ReflectAccess.FieldInfo fi : parsed) {
            if (fi.signature() != null) {
                signatures.put(fi.name(), fi.signature());
            }
        }

        for (ReflectAccess.FieldInfo fi : parsed) {
            tryField(type, loader, fi.name(), fi.descriptor(), fi.signature());
        }

        // 路二：直接问 JVM 要字段。
        //
        // 这里可能撞上一个很隐蔽的状态：反射缓存被<b>覆盖成空数组</b>，
        // 于是 getDeclaredFields() 返回空、且不抛异常。
        // 判据是「字节解析说有字段，反射说没有」——两者不一致就说明缓存被污染了。
        // 此时把缓存重置成未计算状态，JVM 会重新算一次；
        // 我们只需要这一次成功的读取，拿到表引用之后就永久持有。
        java.lang.reflect.Field[] declared = null;
        try {
            declared = type.getDeclaredFields();
        } catch (Throwable ignored) {
            // 缓存异常：下面修复后再试
        }
        if ((declared == null || declared.length == 0) && !parsed.isEmpty()) {
            if (ReflectAccess.repairReflectionCache(type)) {
                try {
                    declared = type.getDeclaredFields();
                    if (DIAG && REPORTED_FAILURES.add("REPAIRED:" + type.getName())) {
                        Const.LOGGER.debug("记录抑制: [反射缓存已修复] {} 恢复出 {} 个字段",
                                type.getName(), declared == null ? 0 : declared.length);
                    }
                } catch (Throwable ignored) {
                    // 修复后仍失败：放弃这一路
                }
            }
        }
        if (declared != null) {
            for (java.lang.reflect.Field f : declared) {
                // ★ 优先用「拿到 Field 对象就直接读」这条路。
                //
                // 缓存修复之后这些 Field 是真的、可用的，那就没必要再绕
                // MethodHandles —— 句柄要求把返回类型写对，一旦描述符解析
                // 有偏差（实测遇到 String→Character 的强制转换异常），
                // 整张表就被静默丢掉。而 Unsafe 直读不关心类型，
                // 读出来是什么就是什么，再用 instanceof 判断，稳得多。
                if (tryFieldObject(type, f, signatures.get(f.getName()))) {
                    continue;
                }
                tryField(type, loader, f.getName(), descriptorOf(f.getType()),
                        signatures.get(f.getName()));
            }
        }
    }

    /** 诊断日志上限：超过之后只统计、不再逐条打印，避免日志爆量。 */
    private static final int MAX_DIAG_LINES = 200;
    private static final java.util.concurrent.atomic.AtomicInteger NOISE_COUNT =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger EMPTY_COUNT =
            new java.util.concurrent.atomic.AtomicInteger();

    // ------------------------------------------------------------------ 掐断改写

    /**
     * 需要「先占位」的原版类。
     *
     * <p>这些是任何「按实体继承链重写」的实现必然会去改的类。
     * 先把它们塞进对方的去重集合，对方那一步就会被短路掉，
     * 我们这边的常规防护（血量槽、死亡计时、移除守卫）就能照常工作。</p>
     *
     * <p>这里出现的都是<b>原版 Minecraft 类</b>，不涉及任何第三方模组名。</p>
     */
    private static final String[] PREEMPT_CLASSES = {
            "net.minecraft.world.entity.Entity",
            "net.minecraft.world.entity.LivingEntity",
            "net.minecraft.world.entity.player.Player",
            "net.minecraft.server.level.ServerPlayer",
            "net.minecraft.world.entity.Mob",
            "net.minecraft.server.MinecraftServer",
            "net.minecraft.world.level.Level",
            "net.minecraft.server.level.ServerLevel",
            "net.minecraft.client.multiplayer.ClientLevel",
    };

    /** 已经处理过的去重集合（按身份去重，避免每 tick 重复塞）。 */
    private static final Set<Object> POISONED_SETS =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    /** 走拦截成功了几次，只用于日志。 */
    private static final java.util.concurrent.atomic.AtomicInteger PREEMPT_HITS =
            new java.util.concurrent.atomic.AtomicInteger();

    // ------------------------------------------------------------------ 延迟重扫

    /**
     * 「读到了 null」的静态字段登记表。
     *
     * <h3>为什么需要它</h3>
     * <p>静态字段在类初始化之前一律是 {@code null}。而我们的读取是
     * <b>刻意不触发初始化</b>的（触发会 abort，见 {@link ReflectAccess#readStaticQuietly}）。
     * 于是那些「还没被用到的类」当下读不到它们的去重集合。</p>
     *
     * <p>这份表就是补那一块：先记下来，之后每隔一段时间再读一次。
     * 那个类一旦被游戏自己初始化了，字段就有值了，下次就读到。</p>
     *
     * <h3>为什么不会卡</h3>
     * <p>重扫只做两件事：{@code Unsafe.getObject} 读内存 + 一次
     * {@code instanceof}。不加载类、不解析字节、不碰类加载器、不触发初始化。
     * 单次是纳秒级；每 tick 最多 {@link #RESCAN_BUDGET} 个，
     * 总耗时远小于一次普通的区块计算。</p>
     */
    private static final class Retry {
        final Class<?> type;
        final String name;
        int attempts;

        Retry(Class<?> type, String name) {
            this.type = type;
            this.name = name;
        }
    }

    /** 重试表。用 Map 按「类#字段」去重，避免同一个字段被登记多次。 */
    private static final Map<String, Retry> RETRIES = new ConcurrentHashMap<>();

    /** 单次 {@link #suppress} 最多处理多少个重试项。 */
    private static final int RESCAN_BUDGET = 128;

    /** 最多重试多少轮就放弃（约 2 分钟）。放弃后不再占用 CPU。 */
    private static final int MAX_ATTEMPTS = 2400;

    /** 重试表的容量上限，防止异常情况下无限增长。 */
    private static final int MAX_RETRIES = 8192;

    /** 登记一个「现在读到 null、之后再来读」的静态字段。 */
    private static void scheduleRetry(Class<?> type, String name) {
        if (type == null || name == null) {
            return;
        }
        String key = type.getName() + '#' + name;
        if (RETRIES.containsKey(key)) {
            return;
        }
        if (RETRIES.size() >= MAX_RETRIES) {
            return;
        }
        RETRIES.putIfAbsent(key, new Retry(type, name));
    }

    /**
     * 处理一小批重试项；读到了就立刻占位。
     *
     * <p>由 {@link #suppress} 每 tick 调用一次，预算固定，不随重试表规模变化，
     * 所以调用方的耗时是有上界的。</p>
     */
    private static void drainRetries() {
        if (RETRIES.isEmpty()) {
            return;
        }
        int done = 0;
        Iterator<Map.Entry<String, Retry>> it = RETRIES.entrySet().iterator();
        while (it.hasNext() && done < RESCAN_BUDGET) {
            Retry r = it.next().getValue();
            done++;
            Object value = ReflectAccess.readStaticQuietly(r.type, r.name);
            if (value == ReflectAccess.NOT_READABLE) {
                it.remove();          // 永久读不到（字段没了 / 没有 Unsafe）→ 放弃
                continue;
            }
            if (value != null) {
                it.remove();          // 读到了 → 占位后不再需要
                acceptStaticValue(r.type, r.name, value, signatureOfField(r.type, r.name));
                continue;
            }
            if (++r.attempts >= MAX_ATTEMPTS) {
                it.remove();          // 这个类始终没被初始化 → 放弃
            }
        }
    }

    /**
     * 如果给的是一个「元素是 {@code Class} 的集合」，就把待保护的原版类提前放进去。
     *
     * <h3>为什么这样做有效</h3>
     * <p>这类实现每次改写前都会先查一个去重集合：</p>
     * <pre>
     * if (once &amp;&amp; TSFD_CLASSES.contains(clazz)) {
     *     return true;        // 认为"已经改过了"，直接返回
     * }
     * </pre>
     * <p>集合里已经有这个类，它就不会再去生成新字节码。
     * 于是血量读取、tick 入口、死亡判定那些注入<b>根本没发生</b>，
     * 我们不需要和它在字节码层面抢顺序。</p>
     *
     * <h3>安全性</h3>
     * <p>只对「元素确实是 {@code Class}」的集合动手；只加入原版类；
     * 只增不删，不改变对方任何已有语义。表本身通常只是缓存，多几个条目没有副作用。</p>
     *
     * <h3>★ 空集合必须靠泛型签名判断</h3>
     * <p>类型擦除之后，运行时看不出 {@code Set} 装的是什么。一个空的
     * {@code Set<Class>} 和一个空的 {@code Set<AEKey>} 在反射层面<b>完全一样</b>。</p>
     *
     * <p>曾经这里对「空集合」直接放行（理由：空集合正是提前占位的好时机）。
     * 结果在整合包里把一个装了 {@code AEKey} 的空集合当成了类集合，
     * 塞进去 9 个 {@code Class}；对方遍历时 {@code checkcast} 就成了
     * {@code ClassCastException}，游戏崩溃。</p>
     *
     * <p>现在空集合<b>只认泛型签名</b>：{@code Signature} 属性里必须
     * 明确写着元素类型是 {@code Class}。非空集合则直接看元素类型，
     * 签名不可用也不要紧。</p>
     *
     * @param signature class 文件里的泛型签名，可能为 {@code null}
     */
    @SuppressWarnings("unchecked")
    private static void tryPoisonDedupeSet(Object value, String signature) {
        if (!InfinityWard.SUPER_DEFENSE) {
            return;                         // 超级防御已关闭
        }
        if (!(value instanceof Set<?> raw)) {
            return;
        }
        if (raw.isEmpty()) {
            // ★ 空集合：只能靠签名。签名缺失或不含 Class，一律不动手。
            if (!signatureDeclaresClassElement(signature)) {
                return;
            }
        } else if (!looksLikeClassSet(raw)) {
            return;
        }
        try {
            if (!POISONED_SETS.add(raw)) {
                return;                     // 已经处理过
            }
            Set<Object> set = (Set<Object>) raw;
            int added = 0;
            for (String name : PREEMPT_CLASSES) {
                try {
                    Class<?> c = Class.forName(name, false,
                            RecordSuppressor.class.getClassLoader());
                    if (set.add(c)) {
                        added++;
                    }
                } catch (Throwable ignored) {
                    // 取不到这个类就跳过
                }
            }
            if (added > 0) {
                PREEMPT_HITS.addAndGet(added);
                Const.LOGGER.debug("防护预占: 在 {} 的去重集合里提前登记了 {} 个原版类（累计 {}），后续改写将被直接短路",
                        raw.getClass().getName(), added, PREEMPT_HITS.get());
            }
        } catch (Throwable ignored) {
            // 集合不可写：跳过
        }
    }

    /**
     * 泛型签名里是否声明「元素是 {@code Class}」。
     *
     * <p>形如 {@code Ljava/util/Set<Ljava/lang/Class;>;} 或
     * {@code Ljava/util/concurrent/ConcurrentHashMap$KeySetView<Ljava/lang/Class;...}。</p>
     *
     * <p>只认 {@code Ljava/lang/Class;} 与 {@code Ljava/lang/Class<}（带通配符的写法），
     * 别的类型一概不认——宁可少占位，也不能塞错。</p>
     */
    private static boolean signatureDeclaresClassElement(String signature) {
        if (signature == null || signature.isEmpty()) {
            return false;
        }
        // 必须出现在泛型参数位置（'<' 之后），避免把 Set<Object> 里偶然出现的
        // "Class" 片段误判。这里用最直接的写法：找 "<...Class...>"。
        int lt = signature.indexOf('<');
        if (lt < 0) {
            return false;
        }
        String args = signature.substring(lt);
        return args.contains("Ljava/lang/Class;") || args.contains("Ljava/lang/Class<");
    }

    /**
     * 判断一个集合是否「装的是 Class」。
     *
     * <p>空集合无法判断，所以对空集合也返回 true —— 空集合正是刚启动时的正常状态，
     * 也正是最该提前占位的时机。</p>
     */
    private static boolean looksLikeClassSet(Set<?> set) {
        if (set.isEmpty()) {
            return true;
        }
        int checked = 0;
        for (Object o : set) {
            if (++checked > 3) {
                break;
            }
            if (!(o instanceof Class<?>)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 直接通过 {@code Field} 读一个静态字段；读出来是表就收下。
     *
     * <p><b>必须走 {@link ReflectAccess#readStaticQuietly}。</b>
     * 常规的 {@code field.get(null)} 会强制初始化声明该字段的类，
     * 一旦那个静态块里有 OpenGL / native / 显存操作，就是 JVM 级 abort。</p>
     *
     * @return true 表示「这个字段已经处理完了，不需要再走句柄那条路」
     */
    private static boolean tryFieldObject(Class<?> type, java.lang.reflect.Field field,
                                          String signature) {
        if (field == null) {
            return false;
        }
        try {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                return false;
            }
            // 表一定是对象；原始类型直接跳过
            Class<?> ft = field.getType();
            if (ft.isPrimitive()) {
                return true;
            }
            Object value = ReflectAccess.readStaticQuietly(field);
            if (value == ReflectAccess.NOT_READABLE) {
                return false;       // 交给句柄那条路再试（那条也不触发初始化）
            }
            acceptStaticValue(type, field.getName(), value, signature);
            return true;
        } catch (Throwable ignored) {
            return false;       // 交给句柄那条路再试
        }
    }

    /**
     * 拿到一个静态字段的值之后要做的三件事：占位去重集合、登记字节源、收下候选表。
     *
     * <p>值为 {@code null} 时不算失败——说明声明它的类还没初始化，
     * 交给周期重扫稍后再读。<b>绝不为了读出值而强制初始化那个类。</b></p>
     *
     * @param signature class 文件里的泛型签名（可能为 {@code null}），
     *                  空集合靠它判断元素是不是 {@code Class}
     */
    private static void acceptStaticValue(Class<?> type, String name, Object value, String signature) {
        if (value == null) {
            // 还没有值：类未初始化，或字段本来就一直是 null。
            // 登记到重试队列，之后每隔一段时间再读一次（纯内存读，代价可忽略）。
            scheduleRetry(type, name);
            return;
        }
        // 顺手处理「去重集合」：这是掐断改写的关键一步。
        tryPoisonDedupeSet(value, signature);
        if (value instanceof Map<?, ?> map) {
            ReflectAccess.offerByteSource(map);
            if (!CANDIDATES.contains(map)) {
                //noinspection unchecked
                CANDIDATES.add((Map<Object, Object>) map);
            }
        }
    }

    /**
     * 从字节里取某个字段的泛型签名。
     *
     * <p>只用于「空集合要不要动手」这一个判断，取不到就返回 {@code null}
     * （调用方会因此跳过，宁可少占位也不塞错）。</p>
     */
    private static String signatureOfField(Class<?> type, String name) {
        if (type == null || name == null) {
            return null;
        }
        try {
            for (ReflectAccess.FieldInfo fi : ReflectAccess.fieldsOf(type)) {
                if (name.equals(fi.name())) {
                    return fi.signature();
                }
            }
        } catch (Throwable ignored) {
            // 取不到就当没有
        }
        return null;
    }

    /** 把 {@code Class} 转成 JVM 描述符，供 {@link #tryField} 复用同一套逻辑。 */    private static String descriptorOf(Class<?> t) {
        if (t == null) {
            return null;
        }
        if (t.isPrimitive()) {
            if (t == float.class) {
                return "F";
            }
            if (t == int.class) {
                return "I";
            }
            if (t == long.class) {
                return "J";
            }
            if (t == double.class) {
                return "D";
            }
            if (t == boolean.class) {
                return "Z";
            }
            if (t == short.class) {
                return "S";
            }
            if (t == byte.class) {
                return "B";
            }
            if (t == char.class) {
                return "C";
            }
            return null;
        }
        return "L" + t.getName().replace('.', '/') + ";";
    }

    /**
     * 尝试把一个候选字段读成 {@code Map} 并加入候选。
     *
     * <h3>不要先用描述符做类型门槛</h3>
     * <p>这里踩过一个代价很大的坑：先按描述符解析出声明类型，
     * 只有它是 {@code Map} 子类型才继续。问题是描述符解析依赖
     * {@code Class.forName(name, false, loader)} —— 一旦那个加载器
     * 解析不了（自定义加载器、父链不完整、java.* 被截断），
     * <b>整个字段会被静默丢弃</b>，连日志都没有。</p>
     *
     * <p>而实际上根本不需要这个门槛：只要能取到字段句柄，
     * 读出来的值用 {@code instanceof Map} 判断就够了。
     * 句柄本身走 {@code MethodHandles}，可以按更宽的类型（{@code Object}）
     * 生成，完全不依赖描述符解析成功。</p>
     *
     * <p>所以现在的顺序是：<b>先尽力取句柄 → 再判断值是不是表</b>。
     * 解析不出声明类型只会少一次类型精确匹配，不会丢掉整个字段。</p>
     */
    private static void tryField(Class<?> type, ClassLoader loader, String name,
                                 String descriptor, String signature) {
        if (name == null) {
            return;
        }
        // 只对「引用类型」字段尝试：表一定是对象，不可能是 int/long 这些。
        // 这一条纯看描述符首字符，不解析类型、不触发类初始化，成本极低，
        // 却能把绝大多数标志位字段挡在外面。
        if (descriptor != null && !descriptor.isEmpty()
                && descriptor.charAt(0) != 'L' && descriptor.charAt(0) != '[') {
            return;
        }

        // ★ 用 Unsafe 静态读，绝不用 MethodHandle 的 getter。
        //
        //   MethodHandle 生成的静态读取器在 invoke 时会走
        //   DirectMethodHandle$EnsureInitialized —— 也就是<b>强制类初始化</b>。
        //   这类在别的模组里可能正跑着 OpenGL / native，一旦被我们在
        //   服务端线程触发，就是 JVM 级 abort，连异常都抓不到。
        Object value = ReflectAccess.readStaticQuietly(type, name);
        if (value != ReflectAccess.NOT_READABLE) {
            acceptStaticValue(type, name, value, signature);
            return;
        }

        // 读不到（没有 Unsafe、反射缓存被污染等）：只报一次，不再尝试任何会触发初始化的路径。
        // 同一个「类#字段」只报一次；总量也有上限。
        // 上一轮这一处单独刷了 22250 行，必须限住。
        if (REPORTED_FAILURES.add("NFH:" + type.getName() + "#" + name)) {
            int n = NOISE_COUNT.incrementAndGet();
            if (n <= MAX_DIAG_LINES) {
                Const.LOGGER.debug("记录抑制: [静态读不可用] {}#{} 描述符={}",
                        type.getName(), name, descriptor);
            } else if (n == MAX_DIAG_LINES + 1) {
                Const.LOGGER.debug("记录抑制: [静态读不可用] 已达 {} 条上限，后续只计数不再逐条打印",
                        MAX_DIAG_LINES);
            }
        }
    }

    /**
     * 从注册表里已注册的对象反查它们的类，再扫这些类的静态 Map 字段。
     *
     * <p>为什么这一步必要：夹取表所在的类如果是个 Item（要挂
     * {@code onLeftClickEntity} / {@code hurtEnemy} 这类入口，很常见），
     * 那它的<b>实例就在物品注册表里</b>。从实例拿 {@code Class} 绕开了
     * 一切类加载器问题——不管那个类是怎么被定义的。</p>
     *
     * <p><b>实体类型注册表同样重要</b>：很多模组把自己的工具类作为
     * 「陪伴类」一起加载，那些类不可枚举、也不在物品表里，
     * 但它们的加载器可以从<b>同模组任意一个类</b>推导出来。
     * {@code EntityType.getBaseClass()} 就是这样一个入口。</p>
     */
    private static void inspectRegistryObjects() {
        if (registryScanned) {
            return;
        }
        registryScanned = true;
        int before = CANDIDATES.size();

        // 1) 物品
        try {
            for (var item : net.minecraftforge.registries.ForgeRegistries.ITEMS) {
                if (item != null) {
                    inspectFromInstance(item);
                }
            }
        } catch (Throwable ignored) {
            // 跳过
        }
        // 2) 方块
        try {
            for (var block : net.minecraftforge.registries.ForgeRegistries.BLOCKS) {
                if (block != null) {
                    inspectFromInstance(block);
                }
            }
        } catch (Throwable ignored) {
            // 跳过
        }
        // 3) 实体类型 —— 关键：拿到 getBaseClass() 就能得到该模组的类加载器，
        //    再用它把整个包里的类都翻一遍。
        int entityTypes = 0;
        int expandedClasses = 0;
        try {
            for (var type : net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES) {
                if (type == null) {
                    continue;
                }
                entityTypes++;
                Class<?> base;
                try {
                    base = type.getBaseClass();
                } catch (Throwable ignored) {
                    continue;
                }
                if (base == null) {
                    continue;
                }
                inspectFromInstance(base);
                // 用它自己的加载器，把同包的类也加载进来
                int n = expandPackage(base);
                expandedClasses += n;
                if (DIAG && n > 0 && !base.getName().startsWith("net.minecraft")) {
                    Const.LOGGER.debug("记录抑制: 展开 {}（加载器={}）→ 新增 {} 个候选",
                            base.getName(),
                            base.getClassLoader() == null ? "bootstrap"
                                    : base.getClassLoader().getClass().getName(), n);
                }
            }
        } catch (Throwable ignored) {
            // 跳过
        }

        Const.LOGGER.debug("记录抑制: 注册表扫描完成，新增候选 {} 个（累计 {}）；实体类型 {} 个，包展开新增 {}",
                CANDIDATES.size() - before, CANDIDATES.size(), entityTypes, expandedClasses);
    }

    /**
     * 从<b>场上活着的实体</b>的类取加载器，展开同命名空间的其它类。
     *
     * <h3>为什么这条能解决「按名查不到」</h3>
     * <p>有些模组把类定义在<b>自定义 {@code ClassLoader}</b> 里（甚至用
     * {@code defineHiddenClass}）。这些类有两个特点：</p>
     * <ul>
     *   <li>{@code Class.forName(名字, false, 任何常规加载器)} 一律
     *       {@code ClassNotFoundException}——它们不在应用类路径上；</li>
     *   <li>但它们的<b>实例是活的</b>，{@code instance.getClass()} 拿到的
     *       {@code Class} 永远正确，{@code getClassLoader()} 也因此可用。</li>
     * </ul>
     *
     * <p>拿到那个加载器后，就能用它去加载同一命名空间下的<b>兄弟类</b>——
     * 包括那些本身没有实例、却有静态状态表的工具类。这正是缺口所在：
     * 有实例的类拿得到，没实例的拿不到，而表往往就在没实例的那个上。</p>
     *
     * <p>每个 <b>jar</b> 只展开一次（见 {@link #EXPANDED_JARS}）。</p>
     */
    private static void expandFromLiveEntities(LivingEntity self) {
        var level = self.level();
        if (level == null) {
            return;
        }
        try {
            Iterable<Entity> all = null;
            if (level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                all = serverLevel.getAllEntities();
            } else if (level instanceof net.minecraft.client.multiplayer.ClientLevel clientLevel) {
                all = clientLevel.entitiesForRendering();
            }
            if (all == null) {
                return;
            }
            for (Entity e : all) {
                if (e == null) {
                    continue;
                }
                Class<?> c = e.getClass();
                // 隐藏类的 getName() 形如 "pkg.Foo/0x..."，剥掉后缀才是真名
                String name = c.getName();
                int slash = name.indexOf('/');
                if (slash >= 0) {
                    name = name.substring(0, slash);
                }
                if (name.startsWith("net.minecraft") || name.startsWith("java.")) {
                    continue;
                }
                // ★ 按「类名 → jar」精确反查，不猜包名。
                //
                // 之前按加载器去重是个错误：所有 mod 共用同一个
                // TransformingClassLoader，第一个 mod 占用了它之后，
                // 其余 mod 全被当成「已展开」跳过。
                // 改成按 jar 去重后，每个 mod 的 jar 都能各自展开一次。
                String jarKey = CLASS_TO_JAR.get(name);
                if (jarKey == null || !EXPANDED_JARS.add(jarKey)) {
                    continue;
                }
                ClassLoader loader = c.getClassLoader();
                if (loader == null) {
                    continue;
                }
                expandJar(loader, jarKey, name);
            }
        } catch (Throwable ignored) {
            // 取实体列表失败不影响其它
        }
    }

    /**
     * 用指定加载器加载<b>某个 jar 里的全部类</b>。
     *
     * <p>这是最可靠的一条路：不再依赖包名前缀猜测，而是直接从
     * 「活体实体属于哪个 jar」推出要扫的范围。同一个模组的工具类、
     * 状态类、内部类全都在这个 jar 里，一个都不会漏。</p>
     */
    private static int expandJar(ClassLoader loader, String jarKey, String anchorName) {
        Set<String> classNames = JAR_CLASSES.get(jarKey);
        if (classNames == null) {
            return 0;
        }
        int before = CANDIDATES.size();
        int tried = 0;
        int loaded = 0;
        int noFields = 0;
        java.util.List<String> loadFails = new java.util.ArrayList<>();
        java.util.List<String> emptyFieldSamples = new java.util.ArrayList<>();
        for (String name : classNames) {
            tried++;
            try {
                Class<?> c = Class.forName(name, false, loader);
                loaded++;
                // 记录这个类的加载器：后续解析别的类名时能复用
                ThreadProbe.offerLoader(c);
                int fields = ReflectAccess.fieldsOf(c).size();
                if (fields == 0) {
                    noFields++;
                    // 关键诊断：字段为空时，分辨是「取不到字节」还是「解析出 0 字段」。
                    // 这两者的修法完全不同，不打出来只能猜。
                    if (emptyFieldSamples.size() < 12) {
                        emptyFieldSamples.add(c.getName() + " → " + ReflectAccess.diagnose(c));
                    }
                }
                inspectFromInstance(c);
            } catch (Throwable t) {
                if (loadFails.size() < 6) {
                    loadFails.add(name + " [" + t.getClass().getSimpleName() + "]");
                }
            }
        }
        int added = CANDIDATES.size() - before;
        if (DIAG) {
            String jarName = jarKey;
            int sep = jarName.lastIndexOf('\\');
            if (sep < 0) {
                sep = jarName.lastIndexOf('/');
            }
            if (sep >= 0) {
                jarName = jarName.substring(sep + 1);
            }
            // 关键诊断：加载成功多少、多少类的字段解析为空、失败样例是什么。
            // 「加载成功但字段为空」说明字段枚举那条路断了；
            // 「加载失败」说明加载器/依赖有问题。两者处置完全不同。
            Const.LOGGER.debug("记录抑制: 展开 {}（锚点 {}）→ 尝试 {}，加载成功 {}，字段为空 {}，新增候选 {}",
                    jarName, anchorName, tried, loaded, noFields, added);
            if (!loadFails.isEmpty()) {
                Const.LOGGER.debug("记录抑制: 加载失败样例 {}", loadFails);
            }
            if (!emptyFieldSamples.isEmpty()) {
                Const.LOGGER.debug("记录抑制: 字段为空样例（mods jar 共 {} 个）{}",
                        ReflectAccess.modJarCount(), emptyFieldSamples);
            }
        }
        return added;
    }

    /**
     * 用指定加载器，加载「锚点所在命名空间」下的所有已知类名。
     *
     * <p>命名空间按<b>前若干段</b>取（{@code a.b.c.子包.类} → {@code a.b.c}），
     * 这样能同时覆盖 {@code .entity}、{@code .item}、{@code .api} 等平级子包。</p>
     */
    private static int expandWithLoader(ClassLoader loader, String anchorName) {
        String root = modRootOf(anchorName);
        if (root == null) {
            return 0;
        }
        String prefix = root + ".";
        int before = CANDIDATES.size();
        int tried = 0;
        for (String name : ALL_CLASS_NAMES) {
            if (!name.startsWith(prefix)) {
                continue;
            }
            tried++;
            try {
                Class<?> c = Class.forName(name, false, loader);
                inspectFromInstance(c);
            } catch (Throwable ignored) {
                // 单个类失败不影响
            }
        }
        int added = CANDIDATES.size() - before;
        if (DIAG && tried > 0) {
            Const.LOGGER.debug("记录抑制: 用 {} 展开前缀 {} → 尝试 {} 个类，新增 {} 个候选",
                    loader.getClass().getName(), prefix, tried, added);
        }
        return added;
    }

    /**
     * 用某个类的<b>真实加载器</b>去加载<b>同模组根包</b>下的其它类。
     *
     * <h3>为什么是「根包」而不是「该类的包」</h3>
     * <p>这里踩过一个坑：最初按类自己的包扩展，例如锚点是
     * {@code plz.lizi.supersteve.entity.SuperSteveEntityBase}，
     * 就只遍历 {@code plz.lizi.supersteve.entity.*}。</p>
     *
     * <p>但工具类往往放在<b>兄弟包</b>里 —— {@code plz.lizi.supersteve.item.Cutter}
     * 与 {@code .entity} 平级。于是那个持有状态表的类永远匹配不上，
     * 扫描结果恒为 0，而且不报错。</p>
     *
     * <p>正确做法是取<b>前若干段</b>作为模组根，用它做前缀：
     * {@code plz.lizi.supersteve} 就能同时覆盖 {@code .entity}、{@code .item}、
     * {@code .api} 等全部子包。</p>
     */
    private static int expandPackage(Class<?> anchor) {
        String root = modRootOf(anchor.getName());
        if (root == null) {
            return 0;
        }
        ClassLoader loader = anchor.getClassLoader();
        if (loader == null) {
            return 0;
        }
        return expandWithLoader(loader, anchor.getName());
    }

    /**
     * 从全限定名推出「模组根包」。
     *
     * <p>目标是把 {@code a.b.c.entity.Foo} 与 {@code a.b.c.item.Bar}
     * 归到同一个前缀 {@code a.b.c}。做法：取<b>去掉最后两段</b>——
     * 类名一段，直接父包一段。剩下就是跨子包共同的那部分。</p>
     *
     * <p>为什么是两段而不是一段：只去掉类名会得到 {@code a.b.c.entity}，
     * 那是<b>子包</b>，覆盖不到兄弟包 {@code a.b.c.item}。
     * 所以在类名之外，还要再往上退一层包。</p>
     *
     * <p>段数不足时退到能退的最小值。</p>
     */
    private static String modRootOf(String className) {
        String[] parts = className.split("\\.");
        // 至少要有 a.b.C 三段才能取前缀
        if (parts.length < 3) {
            return null;
        }
        // 去掉类名与直接父包
        int keep = parts.length - 2;
        if (keep < 1) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keep; i++) {
            if (i > 0) {
                sb.append('.');
            }
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    /**
     * 从<b>运行时对象的类</b>出发做一次扫描。
     *
     * <p>为什么需要这条路：模组类可能由自定义 {@code ClassLoader}
     * （甚至 {@code defineHiddenClass}）加载，它们<b>不在</b>应用类路径上，
     * {@code Class.forName} 用任何加载器都找不到。但它们的<b>实例</b>是活的，
     * 从实例 {@code getClass()} 拿到的 {@code Class} 永远是对的。</p>
     *
     * <p>触发时机：每次 {@link #suppress} 时，把「当前实体类链」与
     * 「其字段类型可达的类」都过一遍。覆盖面比按名字扫描大得多。</p>
     */
    /**
     * 从<b>一个已经拿到的 {@code Class}</b> 出发做扫描。
     *
     * <p>与 {@link #inspectFromInstance(Object)} 的区别：那条路是先有实例、
     * 再 {@code getClass()}；这条是已经有 {@code Class}（例如从线程栈帧里解析出来的），
     * 直接展开即可。线程探测走这一条。</p>
     */
    private static void inspectFromInstance(Class<?> type) {
        if (type == null) {
            return;
        }
        java.util.ArrayDeque<Class<?>> queue = new java.util.ArrayDeque<>();
        Set<Class<?>> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            queue.add(c);
        }
        int budget = 400;
        while (!queue.isEmpty() && budget-- > 0) {
            Class<?> c = queue.poll();
            if (!seen.add(c)) {
                continue;
            }
            // ★ 已检查过就整支跳过：字段集合不会变，重复检查纯属浪费。
            // 这一步把每 tick 的开销从「几百个类」降到「0」。
            if (!INSPECTED.add(c)) {
                continue;
            }
            inspect(c);
            try {
                for (ReflectAccess.FieldInfo fi : ReflectAccess.fieldsOf(c)) {
                    Class<?> t = ReflectAccess.resolveType(fi.descriptor(), loaderOf(c));
                    if (t != null && !t.isPrimitive() && !t.isArray()
                            && !t.getName().startsWith("java.") && !INSPECTED.contains(t)) {
                        queue.add(t);
                    }
                }
            } catch (Throwable ignored) {
                // 单个类失败不影响
            }
        }
    }

    /** 取类自己的加载器；引导类返回系统加载器。 */
    private static ClassLoader loaderOf(Class<?> c) {
        ClassLoader l = c == null ? null : c.getClassLoader();
        return l != null ? l : ClassLoader.getSystemClassLoader();
    }

    private static void inspectFromInstance(Object anchor) {
        if (anchor == null) {
            return;
        }
        java.util.ArrayDeque<Class<?>> queue = new java.util.ArrayDeque<>();
        Set<Class<?>> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

        for (Class<?> c = anchor.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            queue.add(c);
        }
        // 上限保护：避免一次展开过多
        int budget = 600;
        while (!queue.isEmpty() && budget-- > 0) {
            Class<?> c = queue.poll();
            if (!seen.add(c)) {
                continue;
            }
            // 已检查过就跳过：与 Class 版本同理，字段集合不会变。
            if (!INSPECTED.add(c)) {
                continue;
            }
            inspect(c);
            // 继续展开：字段/方法的类型（只展开项目外的类，避免扫到 JDK 海量类）
            try {
                for (ReflectAccess.FieldInfo fi : ReflectAccess.fieldsOf(c)) {
                    Class<?> t = ReflectAccess.resolveType(fi.descriptor(), c.getClassLoader());
                    if (t != null && !t.isPrimitive() && !t.isArray()
                            && !t.getName().startsWith("java.") && !INSPECTED.contains(t)) {
                        queue.add(t);
                    }
                }
            } catch (Throwable ignored) {
                // 单个类失败不影响
            }
        }
    }

    /**
     * 直接按类名解析，用**目标类自己的加载器**。
     *
     * <p>这一点是上一版失败的根因：用 {@code RecordSuppressor} 的加载器去
     * {@code Class.forName("plz.lizi...")} 必然 {@code ClassNotFoundException}——
     * Forge 用 {@code TransformingClassLoader} 加载模组类，它虽然把父加载器设成了
     * 系统加载器，但模组类<b>只在自己的加载器里</b>可见。
     * 所以必须先用 FML 的加载器试，再退回上下文加载器。</p>
     */
    private static Class<?> resolveClass(String name) {
        // 1) FML 的 mod 类加载器（最可能成功）
        try {
            Class<?> fml = Class.forName("net.minecraftforge.fml.loading.FMLLoader");
            Object loader = fml.getMethod("getClassLoader").invoke(null);
            if (loader instanceof ClassLoader cl) {
                return Class.forName(name, false, cl);
            }
        } catch (Throwable ignored) {
            // 试下一个
        }
        // 2) 线程上下文加载器
        try {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl != null) {
                return Class.forName(name, false, cl);
            }
        } catch (Throwable ignored) {
            // 试下一个
        }
        // 3) 自己的加载器
        try {
            return Class.forName(name, false, RecordSuppressor.class.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 从 mods 目录的所有 jar 里收集顶层类名。
     *
     * <p>注意：这里只收集<b>名字</b>，不代表一定能加载。加载由
     * {@link #resolveClass} 负责，它会依次尝试 FML 加载器 / 上下文加载器。</p>
     */
    private static Set<String> collectModClassNames() {
        Set<String> names = new LinkedHashSet<>();
        List<File> jars = new ArrayList<>();

        String modFolders = System.getProperty("fml.modFolders");
        if (modFolders != null && !modFolders.isEmpty()) {
            for (String part : modFolders.split(File.pathSeparator)) {
                int colon = part.indexOf(':');
                String path = colon > 0 ? part.substring(0, colon) : part;
                File f = new File(path);
                if (f.isFile() && f.getName().endsWith(".jar")) {
                    jars.add(f);
                }
            }
        }
        for (String base : new String[]{
                System.getProperty("user.dir"),
                System.getProperty("user.dir") == null ? null
                        : new File(System.getProperty("user.dir")).getParent()}) {
            if (base == null) {
                continue;
            }
            File[] list = new File(base, "mods").listFiles();
            if (list == null) {
                continue;
            }
            for (File f : list) {
                if (f.isFile() && f.getName().endsWith(".jar")) {
                    jars.add(f);
                }
            }
        }

        for (File jar : jars) {
            try (ZipFile zip = new ZipFile(jar)) {
                // ★ 同时建立「类名 → 所在 jar」的映射。
                //
                // 这一条是解决「按包名前缀猜不到」的根本办法：
                // 只要知道某个活体实体的类名，就能反查出它<b>确切属于哪个 jar</b>，
                // 然后把这个 jar 里的<b>所有</b>类都加载一遍。
                // 不再依赖包名有几段、不再依赖兄弟包还是子包。
                String jarKey = jar.getAbsolutePath();
                Set<String> inThisJar = new LinkedHashSet<>();
                var en = zip.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String n = e.getName();
                    if (!n.endsWith(".class") || n.startsWith("META-INF/")) {
                        continue;
                    }
                    // 不再跳过内部类：夹取表既可能在顶层类上，也可能在内部类上。
                    String cn = n.substring(0, n.length() - 6).replace('/', '.');
                    names.add(cn);
                    inThisJar.add(cn);
                    CLASS_TO_JAR.put(cn, jarKey);
                }
                if (!inThisJar.isEmpty()) {
                    JAR_CLASSES.put(jarKey, inThisJar);
                }
            } catch (Throwable ignored) {
                // 单个 jar 读不了就跳过
            }
        }
        return names;
    }

    /** 玩家下线时无需处理——目标表由别人维护，我们不持有条目。 */
    public static void forget(UUID id) {
        // 无状态
    }
}
