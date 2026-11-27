package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 补完原版死亡流程里的 <b>移除</b> 这一步。
 *
 * <h2>它解决的是什么</h2>
 * <p>原版把「一个生物死掉」拆成两段：</p>
 * <ol>
 *   <li>{@code LivingEntity.die()} —— 掉落、经验、击杀归属、死亡事件、姿态；</li>
 *   <li>{@code LivingEntity.tickDeath()} —— 死亡计时走到 20 tick 后调
 *       {@code remove(KILLED)}，实体才真正从世界里消失。</li>
 * </ol>
 *
 * <p>第二段是可以被拦的：{@code remove()} 是普通可覆写方法，而它内部调用的
 * {@code setRemovalReason()} 虽然是 {@code public final}，但一样能被字节码注入改掉。
 * 于是一类目标可以做到「第一段照跑、第二段永远不生效」——表现为：血空了、掉落发了、
 * 死亡动画卡住、实体永远躺在那里，而且下一 tick 它自己还能把状态改回来。</p>
 *
 * <p>本类只处理第二段。<b>尸体不会凭空消失</b>：调用方必须先完成第一段
 * （本模组由 {@link KillSettlement} 负责），之后才允许调用这里。</p>
 *
 * <h2>为什么不能只调父类 {@code remove()}</h2>
 * <p>{@code remove()} 被覆写时，{@code findSpecial(Entity.class, ...)} 可以直接执行
 * {@code Entity} 自己那份实现，绕开覆写。这一步对绝大多数目标是够的。</p>
 *
 * <p>但对更狠的目标不够：{@code Entity.remove()} 的方法体只有一句
 * {@code this.setRemovalReason(reason)}，而 {@code setRemovalReason} 是
 * {@code public final} —— 覆写不了，只能用字节码注入改方法体。对方一旦改掉，
 * 父类 {@code remove()} 也会变空操作。</p>
 *
 * <h2>于是要动两个字段</h2>
 * <pre>
 * Entity.removalReason   ← private，isRemoved() 读它
 * Entity.levelCallback   ← private，世界的实体表回调
 * </pre>
 * <ul>
 *   <li>写 {@code removalReason}：{@code isRemoved()} 是 {@code public final}，
 *       想改变它的结论只有写这个字段一条路。写完之后 {@code isRemoved()} 立刻为 true，
 *       目标自己那些「还没被移除就复活」的逻辑会全部跳过。</li>
 *   <li>调 {@code levelCallback.onRemove(reason)}：字段只改变「实体怎么想」，
 *       实体仍然挂在世界的实体表里，客户端也还看得见。真正把它从表里摘掉、
 *       并让追踪者收到移除包的是这个回调。</li>
 * </ul>
 *
 * <h2>为什么这不是「实体清除」</h2>
 * <p>区别在于<b>先后</b>。实体清除是「跳过死亡，直接抹掉」，掉落、归属、经验、
 * 死亡事件全部不结算。本类恰恰相反：它只在调用方已经完成完整死亡结算之后执行，
 * 做的是原版 {@code tickDeath} 在第 20 tick 本来就要做的那一件事。</p>
 *
 * <p>换句话说：这里补的不是「让它死」，而是「让它死完」。</p>
 *
 * <h2>怎么认东西</h2>
 * <p>全部按<b>类型与签名</b>识别，不写任何类名、方法名、字段名字符串：</p>
 * <ul>
 *   <li>{@code removalReason}：{@code Entity} 上类型为 {@code RemovalReason} 的唯一字段；</li>
 *   <li>{@code levelCallback}：{@code Entity} 上类型为 {@code EntityInLevelCallback} 的唯一字段；</li>
 *   <li>{@code onRemove}：{@code EntityInLevelCallback} 上唯一一个「单参、参数是
 *       {@code RemovalReason}、返回 void」的方法；</li>
 *   <li>{@code remove}：{@code Entity} 上「单参 {@code RemovalReason}、返回 void、
 *       非 final」的那个方法，并优先选<b>目标确实覆写过</b>的那一个。</li>
 * </ul>
 */
public final class VanillaKill {

    private static final String TAG = "击杀收尾";

    private VanillaKill() {
    }

    // ------------------------------------------------------------------ 对外

    /**
     * 立刻补完移除。调用前必须已经完成死亡结算。
     *
     * <h3>顺序为什么是「先移除、再清备份」</h3>
     * <p>反过来会失效。目标的存档钩子挂在<b>实体离开世界的那一刻</b>
     * （{@code EntityLeaveLevelEvent} 之类）：它在那个回调里看到「实体还在、
     * 但已经带上了销毁类 RemovalReason」，就会认为这是一次「玩家已击败」的死亡，
     * 于是<b>重新登记一条记录</b>。我们在移除之前清掉，等于刚清完就被它写回来。</p>
     *
     * <p>所以必须：移除 → 让它写记录 → 再清掉。这样它写什么都是最后一次写。</p>
     *
     * @return true = 实体已经不在世界里
     */
    public static boolean finish(LivingEntity victim) {
        if (victim == null || victim.level() == null || victim.level().isClientSide()) {
            return false;
        }
        // 玩家不归这里管：自己人由 WardGuard 负责，绝不能让这条路径把玩家移除。
        if (victim instanceof Player) {
            return false;
        }
        prepare();

        UUID id;
        try {
            id = victim.getUUID();
        } catch (Throwable ignored) {
            id = null;
        }

        if (!victim.isRemoved()) {
            Entity.RemovalReason killed = Entity.RemovalReason.KILLED;

            // ① 走父类 remove()：没有覆写、也没有被注入改过的目标，这一步就够了，
            //    而且是原版语义（会顺带处理乘客、停骑乘）。
            if (!(invokeSuperRemove(victim, killed) && victim.isRemoved())) {
                // ② 父类那条路被拦了。removalReason 是 private，而 isRemoved() 是 final，
                //    想让 isRemoved() 说 true，只有写字段。
                boolean marked = writeField(victim, REMOVAL_REASON, killed);

                // ③ 字段只改变「实体怎么想」。实体还在世界的实体表里，
                //    真正把它摘掉的是 level 的实体回调。
                notifyLevel(victim, killed);

                if (!victim.isRemoved()) {
                    Const.LOGGER.debug("{}: {} 仍然没能移除（字段写入={}，回调={}，父类 remove={}）",
                            TAG, victim.getType(), marked, ON_REMOVE != null, SUPER_REMOVE != null);
                }
            }
        }

        // ④ 移除完成之后才清备份：这时候它自己的「离开世界」钩子已经跑完，
        //    我们再擦，就是把它的最后一次写入也抹掉。
        if (id != null) {
            eraseIdentityEverywhere(victim, id);
        }

        if (victim.isRemoved()) {
            clearBossBar(victim);
        }
        return victim.isRemoved();
    }

    /**
     * 直接清除非生物实体，不派发生物死亡结算。
     * 仅供用户显式开启的全实体清除范围使用；生物必须先走 {@link #finish(LivingEntity)}
     * 所需的正常结算，再由该路径处理。
     */
    public static boolean clearEntity(Entity victim) {
        if (victim == null || victim.level() == null || victim.level().isClientSide()
                || victim instanceof Player) return false;
        prepare();
        UUID id;
        try { id = victim.getUUID(); } catch (Throwable ignored) { id = null; }
        if (!victim.isRemoved()) {
            Entity.RemovalReason reason = Entity.RemovalReason.DISCARDED;
            if (!(invokeSuperRemove(victim, reason) && victim.isRemoved())) {
                writeField(victim, REMOVAL_REASON, reason);
                notifyLevel(victim, reason);
            }
        }
        if (victim.isRemoved() && id != null) eraseIdentityEverywhere(victim, id);
        if (victim instanceof LivingEntity living && victim.isRemoved()) clearBossBar(living);
        return victim.isRemoved();
    }

    /**
     * 把实体的身份从所有维度、所有持久化数据里抹掉。
     *
     * <h3>为什么每个维度都要扫</h3>
     * <p>目标可能把快照存在别的维度（主世界、它自己的维度、甚至末地）。
     * 只扫当前维度会漏掉——而漏掉一处就等于没做。</p>
     *
     * <h3>为什么无条件做</h3>
     * <p>这一步和「这次有没有拦住我们」无关。只要存档里留着它，
     * 无论这次是自然死亡还是被我们强制移除，下一轮它都可能被重建出来。
     * 所以只要决定让这个实体彻底退场，就要连同备份一起清掉。</p>
     */
    private static void eraseIdentityEverywhere(Entity victim, UUID id) {
        if (id == null) {
            return;
        }
        var server = victim.getServer();
        if (server == null) {
            return;
        }
        purgeEverywhere(server, id);
    }

    /** 在所有维度里清掉 {@code id}，返回被改动的份数。 */
    private static int purgeEverywhere(net.minecraft.server.MinecraftServer server, UUID id) {
        if (server == null || id == null) {
            return 0;
        }
        int total = 0;
        for (var level : server.getAllLevels()) {
            try {
                total += PersistPurge.purge(level, id);
            } catch (Throwable t) {
                Const.LOGGER.debug("{}: 清理维度 {} 的持久化数据时异常 —— {}",
                        TAG, level.dimension().location(), t.toString());
            }
        }
        if (total > 0) {
            Const.LOGGER.info("{}: {} 的存档备份已清除（{} 份数据）", TAG, id, total);
        }
        return total;
    }

    /** 其他分支接管目标生命周期时，撤掉本类的强制收尾登记。 */
    public static void cancelPending(LivingEntity victim) {
        if (victim != null) PENDING.remove(victim.getUUID());
    }

    /**
     * 登记一个「已经判死、但先让它自己走完死亡演出」的目标。
     *
     * <p>之后每个 tick 由 {@link DeathWatchPolicy} 判定：目标自己的 {@code deathTime}
     * 只要还在推进就不设截止；脚本式死亡给固定长窗口；只有停滞、拒绝死亡或超过
     * 绝对上限才补完移除。登记本身不碰实体，只压一次 boss 血条。</p>
     *
     * <p><b>为什么备份要等它走完再清</b>：备份是在实体消失之后才有害的。实体还在时清掉，
     * 它自己的 tick 会把记录重新写回来，等于白做。所以等它真的走了再清。</p>
     */
    public static void awaitRemoval(LivingEntity victim) {
        if (victim == null || victim instanceof Player) {
            return;
        }
        // 存在性切断：对「实体只是外壳、存在由控制器登记」的 Boss，结算后直接剪掉
        // 主体与代理；成功就不再进入下面的 tick 观测（否则只会反复重建代理）。
        try {
            if (ExistenceSeverance.sever(victim)) {
                return;
            }
        } catch (Throwable t) {
            Const.LOGGER.debug("{}: 存在性切断失败（{}），回落到死亡观测",
                    TAG, t.getClass().getSimpleName());
        }
        UUID id;
        try {
            id = victim.getUUID();
        } catch (Throwable ignored) {
            return;
        }
        if (id == null) {
            return;
        }
        // 判死的同时把血条压到 0：玩家要看到「血空掉了」，而不是血条纹丝不动然后整个消失。
        drainBossBar(victim);
        // put 覆盖旧条目：die() 尾部与 L4/finishNaturally 重复登记时，
        // 以最后一次为准刷新观测窗口（重复登记无害）。
        long now = victim.level().getGameTime();
        // 脚本式死亡（dead 但 deathTime 恒 0）没有进度可观测，登记时就得给足窗口；
        // 普通死亡只需要等原版 tickDeath 起步。
        long grace = victim.dead && victim.deathTime == 0
                ? DeathWatchPolicy.SCRIPT_GRACE
                : DeathWatchPolicy.INITIAL_GRACE;
        PENDING.put(id, new Pending(victim, id,
                now + grace,
                now + DeathWatchPolicy.HARD_CAP,
                victim.deathTime, victim.tickCount));
    }

    /**
     * 把挂在目标身上的 boss 血条进度压到 0。
     *
     * <h3>为什么必须从服务端做</h3>
     * <p>原版的血条由 {@code ServerBossEvent} 持有，进度变化通过
     * {@code ClientboundBossEventPacket} 推给客户端（{@code BossHealthOverlay} 只负责画）。
     * 也就是说<b>客户端根本不读 {@code getHealth()}</b>——血条数字是服务端算好推过去的。</p>
     *
     * <p>所以想让血条真的空掉，只能在服务端调 {@code setProgress(0)}。
     * 这也解释了为什么目标把 {@code getHealth()} 锁成 1.0 时血条永远不动：
     * 它自己算的 ratio 里分子被锁死了。</p>
     *
     * <h3>为什么先压进度再等移除</h3>
     * <p>血条是独立于实体生命周期维护的：实体被移除后它也不会自己消失，
     * 会停在最后一个值上。先压到 0 再等它自己离场，玩家看到的是「血条空 → 血条消失」，
     * 这才是正常的击杀观感。</p>
     */
    private static void drainBossBar(LivingEntity victim) {
        for (Class<?> c = victim.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] declared;
            try {
                declared = c.getDeclaredFields();
            } catch (Throwable ignored) {
                continue;
            }
            for (Field f : declared) {
                if (!ServerBossEvent.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object value = f.get(victim);
                    if (value instanceof ServerBossEvent bar) {
                        // 同时关掉「血量锁定」这类标志是不必要的：
                        // 直接写进度，客户端收到包就刷新。
                        bar.setProgress(0.0F);
                    }
                } catch (Throwable ignored) {
                    // 单个字段失败不影响击杀
                }
            }
        }
    }

    /**
     * 每服 tick 驱动待确认列表（由 {@code KillFallbackHandler} 调用）。
     *
     * <p>这里只做观测与补完，不再按固定 tick 数下手：演出只要还在推进就继续等，
     * 判定逻辑见 {@link DeathWatchPolicy}。</p>
     */
    public static void tick(net.minecraft.server.MinecraftServer server) {
        if (PENDING.isEmpty() || server == null) {
            return;
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        for (Iterator<Map.Entry<UUID, Pending>> it = PENDING.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Pending> entry = it.next();
            Pending pending = entry.getValue();
            LivingEntity living = pending.ref.get();
            if (living == null) {
                it.remove();
                continue;
            }

            boolean dead = living.dead;
            boolean dying;
            try {
                dying = living.isDeadOrDying();
            } catch (Throwable ignored) {
                dying = dead;
            }
            float health;
            try {
                health = living.getHealth();
            } catch (Throwable ignored) {
                health = Float.NaN;
            }

            DeathWatchPolicy.Decision decision = DeathWatchPolicy.decide(
                    living.isRemoved(), dead, dying, health,
                    living.deathTime, pending.lastDeathTime,
                    living.tickCount, pending.lastTickCount,
                    now, pending.deadline, pending.hardDeadline);
            pending.deadline = decision.deadline();
            pending.lastDeathTime = decision.lastDeathTime();
            pending.lastTickCount = decision.lastTickCount();

            switch (decision.action()) {
                case REMOVED -> {
                    it.remove();
                    // 它自己走完了死亡演出：这时候才清备份，顺序和 finish() 里一致
                    purgeEverywhere(server, pending.id);
                    if (living.deathTime > 25) {
                        Const.LOGGER.info("{}: {} 死亡演出结束（deathTime={}）",
                                TAG, living.getType(), living.deathTime);
                    } else {
                        Const.LOGGER.debug("{}: {} 已自行离场（deathTime={}）",
                                TAG, living.getType(), living.deathTime);
                    }
                }
                case REVIVED -> {
                    it.remove();
                    Const.LOGGER.info("{}: {} 已回血/复活，放弃收尾", TAG, living.getType());
                }
                case WAIT -> {
                    if (decision.reason() == DeathWatchPolicy.Reason.NOT_TICKING) {
                        Const.LOGGER.debug("{}: {} 本 tick 未推进（区块未加载/被冻结），继续等待",
                                TAG, living.getType());
                    }
                }
                case FINISH -> {
                    it.remove();
                    // 走到这里说明演出确实停了/没开始：这时才动用开闸。
                    // 开闸放在这里而不是 die() 里，是为了让正常死亡走完自己的动画
                    // （2026-11-20 僵尸/女仆妖精被误开闸当场删实体的事故根源）。
                    Const.LOGGER.info("{}: {} 开始补完移除（{}，deathTime={}，血量={}）",
                            TAG, living.getType(), decision.reason(), living.deathTime, health);
                    try {
                        committee.nova.mods.avaritia.ward.DeathGateOpener.open(living);
                    } catch (Throwable ignored) {
                        // 开闸失败不影响后续强制移除
                    }
                    finish(living);
                }
            }
        }
    }

    /** 清空待确认列表（换地图 / 关服时用）。 */
    public static void clear() {
        PENDING.clear();
    }

    // ------------------------------------------------------------------ 待确认表

    private static final class Pending {
        final WeakReference<LivingEntity> ref;
        final UUID id;
        final long hardDeadline;
        long deadline;
        int lastDeathTime;
        int lastTickCount;

        Pending(LivingEntity entity, UUID id, long deadline, long hardDeadline,
                int deathTime, int tickCount) {
            this.ref = new WeakReference<>(entity);
            this.id = id;
            this.deadline = deadline;
            this.hardDeadline = hardDeadline;
            this.lastDeathTime = deathTime;
            this.lastTickCount = tickCount;
        }
    }

    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ 反射句柄

    private static volatile boolean PREPARED;
    /** {@code Entity} 上类型为 {@code RemovalReason} 的字段。 */
    private static volatile Field REMOVAL_REASON;
    /** {@code Entity} 上类型为 {@code EntityInLevelCallback} 的字段。 */
    private static volatile Field LEVEL_CALLBACK;
    /** {@code EntityInLevelCallback} 上「单参 RemovalReason、void」的方法。 */
    private static volatile MethodHandle ON_REMOVE;
    /** {@code Entity.remove(RemovalReason)} 的父类实现。 */
    private static volatile MethodHandle SUPER_REMOVE;

    private static void prepare() {
        if (PREPARED) {
            return;
        }
        synchronized (VanillaKill.class) {
            if (PREPARED) {
                return;
            }
            try {
                REMOVAL_REASON = fieldOfType(Entity.class, Entity.RemovalReason.class);
                LEVEL_CALLBACK = fieldOfType(Entity.class, EntityInLevelCallback.class);
                ON_REMOVE = singleParamVoid(EntityInLevelCallback.class, Entity.RemovalReason.class);
                SUPER_REMOVE = superHandle(Entity.class, LivingEntity.class,
                        void.class, Entity.RemovalReason.class);
            } catch (Throwable t) {
                Const.LOGGER.warn("{}: 初始化异常 —— {}", TAG, t.toString());
            }
            PREPARED = true;
            Const.LOGGER.info("{}: 就绪（removalReason={}，levelCallback={}，onRemove={}，superRemove={}）",
                    TAG, REMOVAL_REASON != null, LEVEL_CALLBACK != null,
                    ON_REMOVE != null, SUPER_REMOVE != null);
        }
    }

    /** 沿类链找一个类型精确等于 {@code type} 的字段。 */
    private static @Nullable Field fieldOfType(Class<?> owner, Class<?> type) {
        for (Class<?> c = owner; c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] declared;
            try {
                declared = c.getDeclaredFields();
            } catch (Throwable ignored) {
                continue;
            }
            for (Field f : declared) {
                if (f.getType() != type) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    return f;
                } catch (Throwable ignored) {
                    // 拿不到就继续找
                }
            }
        }
        return null;
    }

    /** 在 {@code owner} 上找一个「单参 {@code param}、返回 void」的可见方法。 */
    private static @Nullable MethodHandle singleParamVoid(Class<?> owner, Class<?> param) {
        Method[] methods;
        try {
            methods = owner.getMethods();
        } catch (Throwable ignored) {
            return null;
        }
        MethodType type = MethodType.methodType(void.class, param);
        for (Method m : methods) {
            if (m.getReturnType() != void.class || m.getParameterCount() != 1) {
                continue;
            }
            if (m.getParameterTypes()[0] != param) {
                continue;
            }
            MethodHandles.Lookup lookup = ReflectAccess.lookupOn(owner);
            if (lookup != null) {
                try {
                    return lookup.findVirtual(owner, m.getName(), type);
                } catch (Throwable ignored) {
                    // 换公开 Lookup 再试
                }
            }
            try {
                return MethodHandles.publicLookup().findVirtual(owner, m.getName(), type);
            } catch (Throwable ignored) {
                // 换下一个同名候选
            }
        }
        return null;
    }

    /**
     * 取 {@code owner} 上某个签名的<b>父类实现</b>，优先选 {@code targetType} 覆写过的那个。
     *
     * <h3>为什么要「优先选被覆写的」</h3>
     * <p>同一个签名可能有多个候选（例如 {@code Entity} 上既有 {@code remove}
     * 又有 {@code setRemovalReason}，两者都是「单参 RemovalReason、void」）。
     * 我们要的是<b>目标真的改过、因而拦住我们</b>的那一个——判据就是
     * 「{@code targetType} 到自己之间有人声明过同名同参的方法」。</p>
     *
     * <h3>为什么 {@code findSpecial} 能绕开覆写</h3>
     * <p>它生成的调用点等价于在 {@code owner} 内部写 {@code invokespecial owner.name(...)}，
     * 也就是<b>非虚分派</b>：直接执行 {@code owner} 那份方法体，不看实例的真实类型。
     * 子类覆写写了什么都不会被执行。</p>
     */
    private static @Nullable MethodHandle superHandle(Class<?> owner, Class<?> targetType,
                                                      Class<?> ret, Class<?>... params) {
        Method[] declared;
        try {
            declared = owner.getDeclaredMethods();
        } catch (Throwable ignored) {
            return null;
        }

        List<Method> matching = new ArrayList<>();
        for (Method m : declared) {
            if (m.isSynthetic() || m.isBridge()) {
                continue;
            }
            if (m.getReturnType() != ret) {
                continue;
            }
            if (!Arrays.equals(m.getParameterTypes(), params)) {
                continue;
            }
            matching.add(m);
        }
        if (matching.isEmpty()) {
            return null;
        }

        // final / static 的方法不可能是「覆写拦住我们」的那个，排后面
        List<Method> usable = new ArrayList<>();
        for (Method m : matching) {
            int mod = m.getModifiers();
            if (Modifier.isStatic(mod) || Modifier.isFinal(mod)) {
                continue;
            }
            usable.add(m);
        }
        if (usable.isEmpty()) {
            usable = matching;
        }

        Method chosen = null;
        for (Method m : usable) {
            if (overriddenBetween(targetType, owner, m)) {
                chosen = m;
                break;
            }
        }
        if (chosen == null) {
            chosen = usable.get(0);
        }

        MethodType type = MethodType.methodType(ret, params);
        MethodHandles.Lookup lookup = ReflectAccess.lookupOn(owner);
        if (lookup != null) {
            try {
                return lookup.findSpecial(owner, chosen.getName(), type, owner);
            } catch (Throwable ignored) {
                // 退回下面那条
            }
        }
        try {
            return MethodHandles.lookup().in(owner).findSpecial(owner, chosen.getName(), type, owner);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** {@code from} 到 {@code upTo}（不含）之间，是否有人声明过与 {@code m} 同名同参的方法。 */
    private static boolean overriddenBetween(Class<?> from, Class<?> upTo, Method m) {
        for (Class<?> c = from; c != null && c != upTo && c != Object.class; c = c.getSuperclass()) {
            try {
                c.getDeclaredMethod(m.getName(), m.getParameterTypes());
                return true;
            } catch (NoSuchMethodException ignored) {
                // 这一层没有，继续往上
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 具体动作

    private static boolean invokeSuperRemove(Entity entity, Entity.RemovalReason reason) {
        if (SUPER_REMOVE == null) {
            return false;
        }
        try {
            SUPER_REMOVE.invoke(entity, reason);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void notifyLevel(Entity victim, Entity.RemovalReason reason) {
        if (LEVEL_CALLBACK == null || ON_REMOVE == null) {
            return;
        }
        try {
            Object callback = LEVEL_CALLBACK.get(victim);
            if (callback == null) {
                return;
            }
            ON_REMOVE.invoke(callback, reason);
        } catch (Throwable t) {
            Const.LOGGER.debug("{}: 通知 level 回调失败 —— {}", TAG, t.toString());
        }
    }

    private static boolean writeField(Object target, @Nullable Field field, Object value) {
        if (field == null) {
            return false;
        }
        try {
            field.set(target, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 清掉挂在目标身上的 boss 血条。
     *
     * <p>血条是独立于实体生命周期维护的：实体被摘掉之后，界面上的那条不会自己消失，
     * 会一直停在最后一个血量值上。这里按<b>字段类型</b>找它，不认字段名。</p>
     */
    private static void clearBossBar(LivingEntity victim) {
        for (Class<?> c = victim.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] declared;
            try {
                declared = c.getDeclaredFields();
            } catch (Throwable ignored) {
                continue;
            }
            for (Field f : declared) {
                if (!ServerBossEvent.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object value = f.get(victim);
                    if (value instanceof ServerBossEvent bar) {
                        bar.removeAllPlayers();
                    }
                } catch (Throwable ignored) {
                    // 单个字段失败不影响移除本身
                }
            }
        }
    }
}
