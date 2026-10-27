package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 身份完整性守卫：受保护实体的<b>运行时类</b>不应在创建之后改变。
 *
 * <h3>守什么问题</h3>
 * <p>HotSpot 的每个对象，前 8 字节是 mark word，紧跟其后（偏移 {@code 8}）是 <b>klass 指针</b>——
 * 也就是「我是哪个类」。它决定了虚方法分派、{@code instanceof}、{@code getClass()} 的结果。</p>
 *
 * <p>这个字段可以通过 {@code sun.misc.Unsafe.putIntVolatile(obj, 8L, ...)} 在运行时改写。
 * 一旦被改写，同一个对象会突然「变成」另一个类，于是：</p>
 * <ul>
 *   <li>覆盖了 {@code getHealth()} 的新类会把血量读数变成常量；</li>
 *   <li>覆盖了 {@code isAlive()} 的新类会让所有怪物 AI 认定你已经死了；</li>
 *   <li>覆盖了 {@code isDeadOrDying()} 的新类会让死亡计时器开始跑，最后触发重生与传送。</li>
 * </ul>
 *
 * <h3>怎么守</h3>
 * <p>不做「如果是某某类就改回某某类」——那样的代码无法开源，也会随着对方改名而失效。
 * 本类的判据只有一条：</p>
 * <blockquote>
 *   首次见到这个实体时记下 klass 指针的<b>原始数值</b>；之后每 tick 比对一次，
 *   只要和原值不同，就说明被改过，写回原值。
 * </blockquote>
 *
 * <p>恢复的是<b>指针原值</b>而不是「类」：不需要 {@code allocateInstance} 造探针对象，
 * 不需要处理抽象类，也不存在「重新查表拿到另一个 Class 实例」的歧义——比特级还原。</p>
 *
 * <h3>顺带解决上限压制</h3>
 * <p>有些实现会把 {@code SynchedEntityData} 对象的类换成一个「多了一个 {@code float} 字段」的子类，
 * 用来在读取血量时扣掉一个累加偏移。这种做法会让那个新字段落在<b>对象尾部之外</b>——
 * 越界写。本类把同步数据对象也纳入同一套记录，类一还原，那个字段在类型系统里就不存在了，
 * 累加器自然失效。</p>
 *
 * <h3>安全边界</h3>
 * <ul>
 *   <li>只在 {@code Unsafe} 可用、且对象头布局被<b>确认</b>为已知形态时才工作；
 *       布局不确定时整体停摆（{@link #AVAILABLE} = false），绝不瞎写；</li>
 *   <li>只处理四件套佩戴者（{@link InfinityWard#isProtected}），不是全服实体；</li>
 *   <li>任何异常都不向外抛——最坏情况是这一 tick 不还原，下一 tick 继续尝试；</li>
 *   <li>日志每个玩家只打一次，不刷屏。</li>
 * </ul>
 */
public final class IdentityWard {

    /**
     * HotSpot 对象头里 klass 指针的偏移。
     *
     * <p>mark word 固定 8 字节在前，所以 klass 在 8。压缩 klass 时是 4 字节，否则 8 字节。</p>
     */
    private static final long KLASS_OFFSET = 8L;

    /** 压缩 klass 时，一个只含 {@code int} 字段的类的首字段偏移是 12（8 mark + 4 klass）。 */
    private static final long PROBE_OFFSET_COMPRESSED = 12L;

    /** 不压缩时是 16（8 mark + 8 klass）。 */
    private static final long PROBE_OFFSET_UNCOMPRESSED = 16L;

    private static final Object UNSAFE;
    private static final Method GET_INT;
    private static final Method PUT_INT;
    private static final Method GET_LONG;
    private static final Method PUT_LONG;
    /** {@code Unsafe.allocateInstance(Class)}：造探针对象，不执行构造器。 */
    private static final Method ALLOCATE;
    /** true = klass 是 32 位；false = 64 位。 */
    private static final boolean COMPRESSED;
    /** false = 本机不支持，本类全部方法变成空操作。 */
    public static final boolean AVAILABLE;

    /** 玩家 UUID → 首次见到时的身份快照。 */
    private static final Map<UUID, Snapshot> SNAPSHOTS = new ConcurrentHashMap<>();

    /** 已告警过的玩家，避免每 tick 刷日志。 */
    private static final Set<UUID> REPORTED = ConcurrentHashMap.newKeySet();

    static {
        Object unsafe = null;
        Method gi = null;
        Method pi = null;
        Method gl = null;
        Method pl = null;
        Method alloc = null;
        boolean compressed = true;
        boolean available = false;

        try {
            Class<?> uc = Class.forName("sun.misc.Unsafe");
            unsafe = obtainUnsafe(uc);
            if (unsafe != null) {
                gi = uc.getMethod("getIntVolatile", Object.class, long.class);
                pi = uc.getMethod("putIntVolatile", Object.class, long.class, int.class);
                gl = uc.getMethod("getLongVolatile", Object.class, long.class);
                pl = uc.getMethod("putLongVolatile", Object.class, long.class, long.class);
                alloc = uc.getMethod("allocateInstance", Class.class);

                // 布局探测：只有确认了 klass 宽度，写对象头才是安全的。
                Method ofo = uc.getMethod("objectFieldOffset", Field.class);
                long probeOffset = (Long) ofo.invoke(unsafe, Probe.class.getDeclaredField("a"));
                if (probeOffset == PROBE_OFFSET_COMPRESSED) {
                    compressed = true;
                    available = true;
                } else if (probeOffset == PROBE_OFFSET_UNCOMPRESSED) {
                    compressed = false;
                    available = true;
                } else {
                    // 未知布局（例如未来 JVM 的 compact object headers）——拒绝工作
                    Const.LOGGER.warn("身份完整性: 对象头布局未知（首字段偏移 {}），本层停用", probeOffset);
                }
            }
        } catch (Throwable t) {
            Const.LOGGER.warn("身份完整性: Unsafe 不可用，本层停用（{}）", t.toString());
        }

        UNSAFE = unsafe;
        GET_INT = gi;
        PUT_INT = pi;
        GET_LONG = gl;
        PUT_LONG = pl;
        ALLOCATE = alloc;
        COMPRESSED = compressed;
        AVAILABLE = available;
    }

    /** 仅用于探测对象头布局，不参与任何业务。 */
    private static final class Probe {
        @SuppressWarnings("unused")
        int a;
    }

    private IdentityWard() {
    }

    private static Object obtainUnsafe(Class<?> uc) {
        // 首选 theUnsafe 字段：jdk.unsupported 对 sun.misc 是 open 的
        try {
            Field f = uc.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            Object v = f.get(null);
            if (v != null) {
                return v;
            }
        } catch (Throwable ignored) {
            // 退回私有构造函数
        }
        try {
            var ctor = uc.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 对外入口

    /**
     * 每 tick 对受保护玩家调用一次：比对身份，必要时还原。
     *
     * @param player 目标玩家（服务端实例）
     */
    public static void verify(ServerPlayer player) {
        if (!AVAILABLE || !InfinityWard.IDENTITY_WARD || player == null) {
            return;
        }

        UUID id = player.getUUID();
        if (!InfinityWard.isProtected(player)) {
            // 不再是佩戴者：清掉记录，避免 UUID 驻留
            SNAPSHOTS.remove(id);
            REPORTED.remove(id);
            return;
        }

        try {
            long entityKlass = readKlass(player);
            if (entityKlass < 0L) {
                return;                 // 读失败：不做任何判定，也不写
            }

            SynchedEntityData data = player.getEntityData();
            Snapshot snapshot = SNAPSHOTS.get(id);

            if (snapshot == null) {
                // 首次见到：采样。此刻还没被动手，指针是干净的。
                if (data == null) {
                    return;
                }
                SNAPSHOTS.put(id, new Snapshot(player.getClass(), entityKlass, data, readKlass(data)));
                return;
            }

            // ---- 实体本身 ----
            if (entityKlass != snapshot.entityKlass) {
                report(id, "实体", snapshot.entityClass, player.getClass());
                writeKlass(player, snapshot.entityKlass);
            }

            // ---- 同步数据对象 ----
            if (data == null) {
                return;
            }
            if (data != snapshot.data) {
                // 换成了新实例（不是被改类，而是真被替换）→ 重新采样
                snapshot.data = data;
                snapshot.dataKlass = readKlass(data);
                return;
            }
            long dataKlass = readKlass(data);
            if (dataKlass >= 0L && dataKlass != snapshot.dataKlass) {
                report(id, "同步数据", null, data.getClass());
                writeKlass(data, snapshot.dataKlass);
            }
        } catch (Throwable ignored) {
            // 本层任何失败都不该影响 tick
        }
    }

    /** 玩家下线 / 取消保护时清理。 */
    public static void forget(UUID id) {
        SNAPSHOTS.remove(id);
        REPORTED.remove(id);
    }

    /**
     * 强制让「同步数据」对象的运行时类回到原版 {@code SynchedEntityData}。
     *
     * <h3>守的是什么</h3>
     * <p>有一类实现会把玩家的 {@code getEntityData()} 对象换成
     * {@code SynchedEntityData} 的一个子类，并在子类里多放一个 {@code float} 累加器：</p>
     * <pre>
     * public &lt;T&gt; T get(EntityDataAccessor&lt;T&gt; key) {
     *     if (key == DATA_HEALTH) {
     *         // 注意：这里是"先写回、再返回"——读一次就把夹紧值钉进槽里
     *         set(DATA_HEALTH, clamp(super.get(key), maxHealth - hurtOffset));
     *     }
     *     return super.get(key);
     * }
     * </pre>
     * <p>于是「补满血」会被下一次读取重新夹掉，而且累加器只增不减，
     * 单独修槽或者修某一张表都会被打回来。</p>
     *
     * <h3>判据</h3>
     * <p>不按类名判断，只用一个不变量：<b>玩家的同步数据必须是原版那个类本身</b>，
     * 不是它的子类。子类一旦存在，就说明有人在对象头上做了替换。</p>
     *
     * <h3>为什么还原类指针就够</h3>
     * <p>累加器是子类新增的字段，原版类里没有这个字段。
     * 类指针一旦回到原版，那段读取逻辑在类型系统里就不存在了，
     * 累加器的值再大也没有任何代码去用它——不需要去找它的偏移、也不需要清零。</p>
     */
    public static void enforceVanillaSyncData(ServerPlayer player) {
        if (!AVAILABLE || !InfinityWard.IDENTITY_WARD || player == null) {
            return;
        }
        try {
            SynchedEntityData data = player.getEntityData();
            if (data == null) {
                return;
            }
            if (data.getClass() == SynchedEntityData.class) {
                return;                      // 正常：就是原版类
            }
            long target = klassOf(SynchedEntityData.class);
            if (target < 0L) {
                return;                      // 取不到目标类指针：不冒险
            }
            if (readKlass(data) == target) {
                return;
            }
            writeKlass(data, target);
            if (REPORTED_KEYS.add(player.getUUID())) {
                Const.LOGGER.warn("身份完整性: 同步数据被换成子类（{}），已还原为原版类",
                        data.getClass().getName());
            }
        } catch (Throwable ignored) {
            // 本层失败不影响 tick
        }
    }

    /** 已经报告过同步数据异常的玩家，避免刷屏。 */
    private static final Set<UUID> REPORTED_KEYS = ConcurrentHashMap.newKeySet();

    /** 取某个类的「干净」类指针：用 Unsafe 造一个不跑构造器的探针对象来读。 */
    private static long klassOf(Class<?> clazz) {
        try {
            Object probe = ALLOCATE.invoke(UNSAFE, clazz);
            if (probe != null) {
                return readKlass(probe);
            }
        } catch (Throwable ignored) {
            // 拿不到就放弃
        }
        return -1L;
    }

    /** 供调试命令使用：已记录的身份数量。 */
    public static int trackedCount() {
        return SNAPSHOTS.size();
    }

    /** 供调试：klass 是否为 32 位。 */
    public static boolean compressed() {
        return COMPRESSED;
    }

    // ------------------------------------------------------------------ 底层读写

    private static long readKlass(Object target) {
        try {
            if (COMPRESSED) {
                int v = (Integer) GET_INT.invoke(UNSAFE, target, KLASS_OFFSET);
                return v & 0xFFFFFFFFL;         // 无符号扩展，避免高位污染
            }
            return (Long) GET_LONG.invoke(UNSAFE, target, KLASS_OFFSET);
        } catch (Throwable t) {
            return -1L;
        }
    }

    private static void writeKlass(Object target, long klass) {
        try {
            if (COMPRESSED) {
                PUT_INT.invoke(UNSAFE, target, KLASS_OFFSET, (int) klass);
            } else {
                PUT_LONG.invoke(UNSAFE, target, KLASS_OFFSET, klass);
            }
        } catch (Throwable ignored) {
            // 写失败：下一 tick 会再试
        }
    }

    // ------------------------------------------------------------------ 工具

    private static void report(UUID id, String what, Class<?> expected, Class<?> actual) {
        if (!REPORTED.add(id)) {
            return;                              // 每个玩家只报一次
        }
        Const.LOGGER.warn("身份完整性: 玩家 {} 的{}被运行时改写（{} → {}），已还原为原值",
                id.toString(),
                what,
                expected == null ? "?" : expected.getName(),
                actual == null ? "?" : actual.getName());
    }

    /** 身份快照。 */
    private static final class Snapshot {
        final Class<?> entityClass;
        final long entityKlass;
        SynchedEntityData data;
        long dataKlass;

        Snapshot(Class<?> entityClass, long entityKlass, SynchedEntityData data, long dataKlass) {
            this.entityClass = entityClass;
            this.entityKlass = entityKlass;
            this.data = data;
            this.dataKlass = dataKlass;
        }
    }
}
