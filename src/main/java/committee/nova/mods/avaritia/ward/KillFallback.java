package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 击杀回退管线：当「直接写血量」对某个目标无效时接手。
 *
 * <h2>为什么会出现「砍不动」</h2>
 * <p>寰宇剑的秒杀是<b>直写血量</b>：{@code setHealth(getHealth() - 巨量)} 然后靠
 * {@code isDeadOrDying()} 判断是否进死亡流程。这条链成立的前提是
 * <b>目标把血量存在原版槽里</b>。</p>
 *
 * <p>但那只是默认实现。一个实体完全可以：</p>
 * <ul>
 *   <li>把 {@code setHealth} 覆写成空实现；</li>
 *   <li>把 {@code getHealth} 指向自己的私有存储；</li>
 *   <li>把 {@code getMaxHealth} 写成常量。</li>
 * </ul>
 * <p>满足这三条的实体，直写<b>一点效果都没有</b>，{@code getHealth()} 纹丝不动，
 * {@code isDeadOrDying()} 永远 false，于是死亡分支被整个跳过。</p>
 *
 * <h2>三层回退</h2>
 * <table border="1">
 *   <caption>每层都在上一层确认失败之后才启用</caption>
 *   <tr><th>层</th><th>手段</th></tr>
 *   <tr><td><b>L1</b></td><td>直写后读一次 {@code getHealth()}，仍是正数就登记回退</td></tr>
 *   <tr><td><b>L2</b></td><td>每 tick 调一次目标自己的 {@code hurt(source, 巨量)}</td></tr>
 *   <tr><td><b>L3</b></td><td>找到目标自己用来读写血量的<b>函数式字段</b>，借它的手把血写成 0</td></tr>
 * </table>
 *
 * <h2>L3 的识别方式（关键）</h2>
 * <p>不能读 {@code Class.getDeclaredFields()}——那个走反射缓存，可以被清空成空数组，
 * 之后返回长度 0 且不报错。改为<b>直接解析 {@code .class} 文件的字段表</b>
 * （见 {@link ReflectAccess#fieldsOf}），再用 {@code MethodHandles.privateLookupIn}
 * 建句柄。两条路都不碰反射缓存。</p>
 *
 * <p>判据全部是结构性的，不含任何具体类型名：</p>
 * <ol>
 *   <li>字段描述符是<b>对象类型</b>（{@code L...;}）；</li>
 *   <li>解析出来的类是<b>接口</b>，且不在 {@code java.} / {@code javax.} / {@code jdk.} / {@code sun.} 下；</li>
 *   <li>该接口有且只有一个抽象方法；</li>
 *   <li>唯一形参是 {@code Object[]}（含 varargs 形式）。</li>
 * </ol>
 * <p>同类（含父类）里的 {@code String[]} 字段作为候选 key 池。</p>
 *
 * <h2>护栏</h2>
 * <ul>
 *   <li>只在 L1 判定失败后启用，普通生物永远走不到；</li>
 *   <li>每次调用后<b>立刻验证</b> {@code getHealth()}，无变化就换下一个候选，不重试；</li>
 *   <li>候选总量有上限，整条管线有超时；</li>
 *   <li>全程 {@code try/catch}；</li>
 *   <li>{@code Player} 一律不碰。</li>
 * </ul>
 */
public final class KillFallback {

    /** 目标血量归零后如何「正式死亡」。由寰宇剑把自己的 {@code die} 传进来。 */
    @FunctionalInterface
    public interface Death {
        void kill(LivingEntity victim, DamageSource source);
    }

    private static final Map<UUID, Track> TRACKS = new ConcurrentHashMap<>();

    private KillFallback() {
    }

    public static void begin(LivingEntity victim, DamageSource source, Death death) {
        if (victim == null || source == null || death == null) {
            return;
        }
        if (victim.level().isClientSide() || victim.isRemoved()) {
            return;
        }
        if (victim instanceof net.minecraft.world.entity.player.Player) {
            return;
        }
        MinecraftServer server = victim.level().getServer();
        if (server == null) {
            return;
        }
        TRACKS.putIfAbsent(victim.getUUID(),
                new Track(victim, source, death, server.overworld().getGameTime()));
    }

    public static int pendingCount() {
        return TRACKS.size();
    }

    public static void tickAll(MinecraftServer server) {
        if (TRACKS.isEmpty()) {
            return;
        }
        for (Track track : new ArrayList<>(TRACKS.values())) {
            try {
                step(track, server);
            } catch (Throwable t) {
                drop(track);
            }
        }
    }

    public static void forget(UUID id) {
        TRACKS.remove(id);
    }

    /** Remove a not-yet-started retry when a higher-priority verified health path owns the victim. */
    public static void cancel(LivingEntity victim) {
        if (victim != null) TRACKS.remove(victim.getUUID());
    }

    // ------------------------------------------------------------------ 单步

    private static void step(Track track, MinecraftServer server) {
        LivingEntity victim = track.victim;
        if (victim == null || victim.isRemoved() || victim.dead) {
            drop(track);
            return;
        }

        long elapsed = server.overworld().getGameTime() - track.startTick;
        int timeoutTicks = ModConfig.killFallbackTimeoutSeconds.get() * 20;
        if (elapsed > timeoutTicks) {
            if (track.reported.compareAndSet(false, true)) {
                Const.LOGGER.warn("击杀回退: {} 在 {} 秒内未掉血，放弃",
                        victim.getName().getString(), ModConfig.killFallbackTimeoutSeconds.get());
            }
            drop(track);
            return;
        }

        if (victim.getHealth() <= 0.0F) {
            finish(track, victim);
            return;
        }

        // ---- L3：功能字段代理（能一击必杀就先用它）----
        if (ModConfig.killProxy.get() && track.proxyAttempts < ModConfig.killProxyMaxAttempts.get()) {
            if (tryProxy(track, victim)) {
                finish(track, victim);
                return;
            }
        }

        // ---- L2：走目标自己的伤害入口 ----
        if (ModConfig.killHurtFallback.get()) {
            victim.hurt(track.source, Float.MAX_VALUE);
            if (victim.getHealth() <= 0.0F) {
                finish(track, victim);
            }
        }
    }

    private static void finish(Track track, LivingEntity victim) {
        try {
            InfinityStrike.execute(victim);
            track.death.kill(victim, track.source);
        } catch (Throwable t) {
            Const.LOGGER.debug("击杀回退: 结算 {} 时异常（已忽略）", victim.getName().getString(), t);
        }
        drop(track);
    }

    private static void drop(Track track) {
        TRACKS.remove(track.victim.getUUID());
    }

    // ------------------------------------------------------------------ L3

    private static boolean tryProxy(Track track, LivingEntity victim) {
        if (track.probes == null) {
            track.probes = findProbes(victim.getClass());
            track.keys = findKeys(victim);
            if (track.diagnosed.compareAndSet(false, true)) {
                Const.LOGGER.debug("击杀回退: {} 扫描完成（功能字段 {} 个 / key {} 个）",
                        victim.getName().getString(), track.probes.size(), track.keys.size());
            }
        }
        if (track.probes.isEmpty() || track.keys.isEmpty()) {
            track.proxyAttempts = ModConfig.killProxyMaxAttempts.get();
            return false;
        }

        int budget = Math.min(4, ModConfig.killProxyMaxAttempts.get() - track.proxyAttempts);
        for (int i = 0; i < budget; i++) {
            Probe probe = track.probes.get(track.probeIndex % track.probes.size());
            String key = track.keys.get(track.keyIndex % track.keys.size());
            track.probeIndex++;
            track.keyIndex++;
            track.proxyAttempts++;

            try {
                Object holder = probe.getter.invoke(victim);
                if (holder == null) {
                    continue;
                }
                probe.call.invoke(holder, new Object[]{key, Float.valueOf(0.0F)});
            } catch (Throwable ignored) {
                continue;               // 参数形状不对 / 内部拒绝：换下一个
            }

            // 必须验证：调用成功不等于生效
            try {
                if (victim.getHealth() <= 0.0F) {
                    if (track.diagnosed.compareAndSet(false, true)) {
                        Const.LOGGER.debug("击杀回退: {} 功能字段代理命中（第 {} 次），血量已归零",
                                victim.getName().getString(), track.proxyAttempts);
                    }
                    return true;
                }
            } catch (Throwable ignored) {
                return false;
            }
            if (track.proxyAttempts >= ModConfig.killProxyMaxAttempts.get()) {
                return false;
            }
        }
        return false;
    }

    /** 一对候选：读字段的句柄 + 调接口方法的句柄。 */
    record Probe(MethodHandle getter, MethodHandle call) {
    }

    static List<Probe> findProbes(Class<?> type) {
        List<Probe> out = new ArrayList<>();
        ClassLoader loader = type.getClassLoader();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (ReflectAccess.FieldInfo fi : ReflectAccess.fieldsOf(c)) {
                String desc = fi.descriptor();
                if (desc == null || desc.length() < 3 || desc.charAt(0) != 'L') {
                    continue;               // 只看对象类型
                }
                Class<?> ft = ReflectAccess.resolveType(desc, loader);
                if (ft == null || !ft.isInterface()) {
                    continue;
                }
                String name = ft.getName();
                if (name.startsWith("java.") || name.startsWith("javax.")
                        || name.startsWith("jdk.") || name.startsWith("sun.")) {
                    continue;
                }
                MethodHandle call = samHandle(ft);
                if (call == null) {
                    continue;
                }
                MethodHandle getter = ReflectAccess.getter(c, fi.name(), ft);
                if (getter == null) {
                    continue;
                }
                out.add(new Probe(getter, call));
            }
        }
        return out;
    }

    /** 取接口的唯一抽象方法句柄（只接受唯一形参为 {@code Object[]} 的）。 */
    static MethodHandle samHandle(Class<?> itf) {
        java.lang.reflect.Method found = null;
        java.lang.reflect.Method[] methods;
        try {
            // 接口方法用普通反射足够：被清空的是"类"的缓存，接口通常不在清理名单里；
            // 即使被清空，下面的 MethodHandles 路径仍然会失败并返回 null，不会误判。
            methods = itf.getMethods();
        } catch (Throwable ignored) {
            return null;
        }
        for (java.lang.reflect.Method m : methods) {
            if (java.lang.reflect.Modifier.isStatic(m.getModifiers()) || m.isDefault()) {
                continue;
            }
            if (m.getDeclaringClass() == Object.class) {
                continue;
            }
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length != 1 || !ps[0].isArray() || ps[0].getComponentType() != Object.class) {
                continue;
            }
            if (found != null) {
                return null;                // 多于一个抽象方法：不是我们要的形状
            }
            found = m;
        }
        if (found == null) {
            return null;
        }
        return ReflectAccess.interfaceMethod(itf, found.getName());
    }

    /** 收集同类（含父类）里的 {@code String[]} 字段，作为候选 key。 */
    static List<String> findKeys(LivingEntity victim) {
        List<String> keys = new ArrayList<>();
        ClassLoader loader = victim.getClass().getClassLoader();
        for (Class<?> c = victim.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (ReflectAccess.FieldInfo fi : ReflectAccess.fieldsOf(c)) {
                if (!"[Ljava/lang/String;".equals(fi.descriptor())) {
                    continue;
                }
                Class<?> arr = String[].class;
                MethodHandle getter;
                boolean isStatic = false;
                // 静态与非静态分别取
                getter = ReflectAccess.staticGetter(c, fi.name(), arr);
                if (getter != null) {
                    isStatic = true;
                } else {
                    getter = ReflectAccess.getter(c, fi.name(), arr);
                }
                if (getter == null) {
                    continue;
                }
                try {
                    Object value = isStatic ? getter.invoke() : getter.invoke(victim);
                    if (value instanceof String[] a) {
                        for (String s : a) {
                            if (s != null && !s.isEmpty() && !keys.contains(s)) {
                                keys.add(s);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                    // 读不到就跳过
                }
            }
        }
        return keys;
    }

    // ------------------------------------------------------------------ 状态

    private static final class Track {
        final LivingEntity victim;
        final DamageSource source;
        final Death death;
        final long startTick;
        final java.util.concurrent.atomic.AtomicBoolean reported =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicBoolean diagnosed =
                new java.util.concurrent.atomic.AtomicBoolean(false);

        List<Probe> probes;
        List<String> keys;
        int probeIndex;
        int keyIndex;
        int proxyAttempts;

        Track(LivingEntity victim, DamageSource source, Death death, long startTick) {
            this.victim = victim;
            this.source = source;
            this.death = death;
            this.startTick = startTick;
        }
    }
}
