package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.fml.ModList;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;

import java.nio.file.Files;
import java.util.Collections;
import java.util.IdentityHashMap;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 显式开启“实体清除”时，接管寰宇剑右键范围内的非玩家实体。
 * 普通实体通过世界实体查询发现；对控制器驱动、代理未进入世界空间索引的实体，
 * 再通过结构扫描主体登记表补足发现，并同时注销主体与代理。
 *
 * <h2>控制器驱动实体</h2>
 * <p>某些目标的可见代理只是表现层，真实主体由普通 Java 对象在静态登记表中驱动；
 * 仅移除代理会导致主体下一 tick 重建代理，因此这类目标还需摘除主体登记。</p>
 *
 * <h2>判据（全部按结构，不认类名/字段名）</h2>
 * <ol>
 *   <li>实体上有一个字段指向<b>同源的非实体对象</b>；</li>
 *   <li>该对象里有一个字段指回这个实体（双向引用）；</li>
 *   <li>该对象持有 {@link ServerBossEvent}；</li>
 *   <li>该对象被同源类里的静态容器按<b>对象身份</b>持有（List / Map / 数组 / 单字段）。</li>
 * </ol>
 * 四条同时成立才动手，任何一条不满足都返回 {@code false}，交由原有链路处理。
 *
 * <h2>怎么剪</h2>
 * <ul>
 *   <li>从静态容器里按身份摘掉控制器。{@code ArrayList} 家族直接做内部数组手术，
 *       不经过 {@code remove/clear} 的覆写与访问校验；</li>
 *   <li>关掉它的 Boss 血条；</li>
 *   <li>把世界里所有回指该控制器的代理实体按字段级移除（{@link VanillaKill#finish}）。</li>
 * </ul>
 *
 * <p>右键实体清除路径会先对生物执行剑的死亡结算，再移除实体；
 * 控制器主体注销仍复用 {@link VanillaKill} 的字段级移除通道。</p>
 */
public final class ExistenceSeverance {

    private static final int LIST = 0;
    private static final int MAP = 1;
    private static final int ARRAY = 2;
    private static final int SINGLE = 3;

    private static final int MAX_CLASSES = 256;
    private static final int MAX_CONTAINERS = 64;

    private record Container(Field field, int kind) { }
    private record Spec(Field controller, Field proxy, Field boss, List<Container> containers) { }
    private record Holder(Container container, Object value, Object key) { }

    private static final ClassValue<Spec> SPECS = new ClassValue<>() {
        @Override protected Spec computeValue(Class<?> type) {
            try { return detect(type); }
            catch (Throwable ignored) { return null; }
        }
    };

    private static final Map<String, List<String>> JAR_CLASSES = new HashMap<>();
    private record Registry(Spec spec, Field world, Field bounds) { }
    private static volatile List<Registry> REGISTRIES;

    /**
     * 开关启用时接管右键范围：所有非玩家实体都被清除，不区分剑的普通/杀戮模式。
     * 生物先走剑的完整死亡结算，再补完移除；非生物直接移除。主体登记扫描是空间实体查询之外的补充，
     * 用来覆盖“画面由控制器渲染、代理却不在普通空间查询里”的实体。
     */
    public static void clearNearby(ServerLevel level, Player player, double radius,
                                   java.util.function.Consumer<LivingEntity> settle) {
        clearNearby(level, player, radius, null, settle);
    }

    /**
     * @param targetFilter 额外目标筛选；返回 {@code false} 的目标完全不参与清除
     *                     （用于剑范围攻击的实体黑名单）
     */
    public static void clearNearby(ServerLevel level, Player player, double radius,
                                   java.util.function.Predicate<Entity> targetFilter,
                                   java.util.function.Consumer<LivingEntity> settle) {
        if (!enabled() || level == null || player == null || player.level() != level
                || settle == null || !Double.isFinite(radius) || radius < 0) return;
        AABB area = player.getBoundingBox().inflate(radius);
        Set<Entity> victims = Collections.newSetFromMap(new IdentityHashMap<>());
        try {
            victims.addAll(level.getEntities(player, area));
        } catch (RuntimeException failure) {
            Const.LOGGER.warn("存在性切断: 普通范围实体查询失败；仍尝试主体登记表", failure);
        }
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Registry> registries = registries();
        int registered = 0, proxiesAdded = 0, livingRemoved = 0, nonLivingRemoved = 0, playersSkipped = 0,
                filtered = 0;
        for (Registry registry : registries) {
            Spec spec = registry.spec;
            for (Container container : spec.containers) {
                for (Object controller : contents(ReflectAccess.readStaticQuietly(container.field))) {
                    if (controller == null || !spec.proxy.getDeclaringClass().isInstance(controller)
                            || !seen.add(controller)) continue;
                    registered++;
                    if (read(registry.world, controller) != level) continue;
                    Object rawBounds = read(registry.bounds, controller);
                    if (!(rawBounds instanceof AABB bounds) || !finite(bounds) || !bounds.intersects(area)) continue;
                    Object rawProxy = read(spec.proxy, controller);
                    if (!(rawProxy instanceof LivingEntity proxy) || proxy.level() != level
                            || read(spec.controller, proxy) != controller) continue;
                    if (proxy instanceof Player) {
                        playersSkipped++;
                        continue;
                    }
                    if (targetFilter != null && !targetFilter.test(proxy)) {
                        filtered++;
                        continue;
                    }
                    if (victims.add(proxy)) proxiesAdded++;
                }
            }
        }
        int considered = victims.size();
        for (Entity entity : victims) {
            if (entity == player || entity.level() != level || entity.isRemoved()) continue;
            if (entity instanceof Player) {
                playersSkipped++;
                continue;
            }
            if (targetFilter != null && !targetFilter.test(entity)) {
                filtered++;
                continue;
            }
            try {
                if (entity instanceof LivingEntity living) {
                    // 本开关语义是清除，不等待死亡演出；先让剑完成归属、掉落、事件结算。
                    settle.accept(living);
                    // 控制器型 Boss 的代理移除后会被主体重建，先切断它的登记关系。
                    if (!living.isRemoved() && isCandidate(living)) sever(living);
                    if (!living.isRemoved()) VanillaKill.finish(living);
                    if (living.isRemoved() && detached(level, living)) livingRemoved++;
                } else if (clearNonLiving(level, entity)) {
                    nonLivingRemoved++;
                }
            } catch (Exception | LinkageError failure) {
                Const.LOGGER.warn("存在性切断: 范围实体 {} 清除失败", entity.getType(), failure);
            }
        }
        Const.LOGGER.info("存在性切断: 右键全实体清除（主体结构={}，登记主体={}，登记代理补入={}，范围候选={}，生物结算={}，非生物移除={}，玩家豁免={}，黑名单排除={}）",
                registries.size(), registered, proxiesAdded, considered, livingRemoved, nonLivingRemoved, playersSkipped, filtered);
    }

    /** 左键路径：在横扫、普通伤害与超级攻击之前接管命中，结算后立即移除目标。 */
    public static boolean clearTarget(ServerLevel level, Player player, LivingEntity victim,
                                       net.minecraft.world.damagesource.DamageSource source,
                                       java.util.function.BiConsumer<LivingEntity, net.minecraft.world.damagesource.DamageSource> settle) {
        if (!enabled() || level == null || player == null || victim == null || source == null
                || player.level() != level || victim.level() != level || settle == null) return false;
        // 实体清除模式只豁免玩家；其余生物由清除链路接管，不再落回超级攻击。
        if (victim instanceof Player) return false;
        try {
            settle.accept(victim, source);
            if (!victim.isRemoved() && isCandidate(victim)) sever(victim);
            if (!victim.isRemoved()) VanillaKill.finish(victim);
        } catch (Exception | LinkageError failure) {
            Const.LOGGER.warn("存在性切断: 左键目标 {} 清除失败", victim.getType(), failure);
        }
        return true;
    }

    private static boolean clearNonLiving(ServerLevel level, Entity entity) {
        return VanillaKill.clearEntity(entity) && detached(level, entity);
    }

    private static boolean finite(AABB b) {
        return Double.isFinite(b.minX) && Double.isFinite(b.minY) && Double.isFinite(b.minZ)
                && Double.isFinite(b.maxX) && Double.isFinite(b.maxY) && Double.isFinite(b.maxZ);
    }

    private static Object[] contents(Object value) {
        try {
            if (value == null || value == ReflectAccess.NOT_READABLE) return new Object[0];
            if (value instanceof Collection<?> collection) return collection.toArray();
            if (value instanceof Map<?, ?> map) {
                List<Object> values = new ArrayList<>(map.keySet());
                values.addAll(map.values());
                return values.toArray();
            }
            if (value instanceof Object[] array) return array.clone();
            return new Object[]{value};
        } catch (RuntimeException failure) { return new Object[0]; }
    }

    private static boolean isRegistered(Spec spec, Object controller) {
        for (Container container : spec.containers) {
            if (holderOf(container, ReflectAccess.readStaticQuietly(container.field), controller) != null) return true;
        }
        return false;
    }

    private static boolean detached(ServerLevel level, Entity entity) {
        return level.getEntity(entity.getId()) != entity && level.getEntity(entity.getUUID()) != entity;
    }

    /** 使用 Forge 已有的扫描结果和资源路径，兼容 union:，不触发候选类初始化。 */
    private static List<Registry> registries() {
        List<Registry> cached = REGISTRIES;
        if (cached != null) return cached;
        synchronized (JAR_CLASSES) {
            if (REGISTRIES != null) return REGISTRIES;
            List<Registry> found = new ArrayList<>();
            Set<Class<?>> controllers = new java.util.HashSet<>();
            try {
                ModList mods = ModList.get();
                if (mods == null) return List.of();
                ClassLoader loader = ExistenceSeverance.class.getClassLoader();
                mods.forEachModFile(file -> {
                    var scan = file.getScanResult();
                    if (scan == null) return;
                    for (var data : scan.getClasses()) {
                        String name = data.clazz().getClassName();
                        if (excludedName(name)) continue;
                        try {
                            Path resource = file.findResource(name.replace('.', '/') + ".class");
                            if (!Files.isRegularFile(resource)) continue;
                            ClassNode node = new ClassNode();
                            new ClassReader(Files.readAllBytes(resource)).accept(node,
                                    ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                            boolean world = false, bounds = false, boss = false;
                            for (FieldNode field : node.fields) {
                                if ((field.access & Opcodes.ACC_STATIC) != 0) continue;
                                world |= field.desc.equals("Lnet/minecraft/world/level/Level;")
                                        || field.desc.equals("Lnet/minecraft/server/level/ServerLevel;");
                                bounds |= field.desc.equals("Lnet/minecraft/world/phys/AABB;");
                                boss |= field.desc.equals("Lnet/minecraft/world/BossEvent;")
                                        || field.desc.equals("Lnet/minecraft/server/level/ServerBossEvent;");
                            }
                            if (!(world && bounds && boss)) continue;
                            Class<?> type = Class.forName(name, false, loader);
                            if (!controllers.add(type)) continue;
                            Registry registry = registry(type);
                            if (registry != null) found.add(registry);
                        } catch (Exception | LinkageError ignored) {
                            // 缺少可选依赖的候选不影响其他模组。
                        }
                    }
                });
            } catch (Exception | LinkageError failure) {
                Const.LOGGER.warn("存在性切断: 主体登记结构扫描失败，保留已发现结果", failure);
            }
            REGISTRIES = List.copyOf(found);
            Const.LOGGER.info("存在性切断: 已发现 {} 组主体登记结构", found.size());
            return REGISTRIES;
        }
    }

    private static Registry registry(Class<?> type) {
        if (excluded(type) || Entity.class.isAssignableFrom(type)) return null;
        Field world = null, bounds = null;
        for (Class<?> c = type; c != null && !excluded(c); c = c.getSuperclass()) {
            for (Field field : declared(c)) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                Class<?> ft = typeOf(field);
                if (ft == null) continue;
                if (Level.class.isAssignableFrom(ft)) {
                    if (world != null) return null;
                    world = field;
                }
                if (ft == AABB.class) {
                    if (bounds != null) return null;
                    bounds = field;
                }
            }
        }
        if (world == null || bounds == null || findBoss(type) == null) return null;
        for (Field field : declared(type)) {
            Class<?> ft = typeOf(field);
            if (Modifier.isStatic(field.getModifiers()) || ft == null || excluded(ft)
                    || !LivingEntity.class.isAssignableFrom(ft) || Player.class.isAssignableFrom(ft)) continue;
            Spec spec = SPECS.get(ft);
            if (spec != null && spec.controller.getType().isAssignableFrom(type)
                    && spec.proxy.equals(field)) return new Registry(spec, world, bounds);
        }
        return null;
    }

    private ExistenceSeverance() { }

    /** 结算之后调用。true = 该目标的存在性已被切断，不要再登记死亡观测。 */
    public static boolean sever(LivingEntity victim) {
        if (victim == null || victim instanceof Player) {
            return false;
        }
        if (victim.level() == null || victim.level().isClientSide()) {
            return false;
        }
        if (!enabled()) {
            return false;
        }
        Spec spec = SPECS.get(victim.getClass());
        if (spec == null) {
            return false;
        }
        Object controller = read(spec.controller, victim);
        if (controller == null) {
            return false;
        }
        // 双向引用必须真的指向这个实体，避免把「目标/坐骑/所有者」误当成控制器。
        if (read(spec.proxy, controller) != victim) {
            return false;
        }
        int[] counts = removeAll(spec, controller);
        if (counts[0] == 0) {
            Const.LOGGER.warn("存在性切断: {} 检测到控制器，但静态登记表未命中（候选容器 {} 个）",
                    victim.getType(), spec.containers.size());
            return false;
        }
        if (counts[1] < counts[0] || isRegistered(spec, controller)) {
            Const.LOGGER.warn("存在性切断: {} 登记摘除未完成（{}/{}）；已有部分修改，未报告成功",
                    victim.getType(), counts[1], counts[0]);
            return false;
        }
        hideBossBar(spec, controller);
        int removed = removeProxies(victim, spec, controller);
        if (removed < 0 || !(victim.level() instanceof ServerLevel level) || !victim.isRemoved()
                || !detached(level, victim)) {
            Const.LOGGER.warn("存在性切断: {} 主体已注销，但代理索引未全部退出，未报告成功",
                    victim.getType());
            return false;
        }
        KillFallback.cancel(victim);
        VanillaKill.cancelPending(victim);
        Const.LOGGER.info("存在性切断: {} 主体已注销（{} 处登记），代理移除 {} 个",
                victim.getName().getString(), counts[1], removed);
        return true;
    }

    private static boolean isCandidate(LivingEntity entity) {
        return entity != null && SPECS.get(entity.getClass()) != null;
    }

    private static boolean enabled() {
        try {
            return ModConfig.killExistenceSeverance.get();
        } catch (Throwable notLoaded) {
            return false;
        }
    }

    // ------------------------------------------------------------------ 结构识别

    private static Spec detect(Class<?> type) {
        if (excluded(type)) {
            return null;
        }
        String origin = origin(type);
        if (origin == null) {
            return null;
        }
        for (Class<?> c = type; c != null && c != Object.class && !excluded(c); c = c.getSuperclass()) {
            for (Field field : declared(c)) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                Class<?> controllerType = typeOf(field);
                if (controllerType == null) {
                    continue;
                }
                if (controllerType.isPrimitive() || controllerType.isArray() || controllerType.isEnum()) {
                    continue;
                }
                if (excluded(controllerType)) {
                    continue;
                }
                if (Entity.class.isAssignableFrom(controllerType) || Level.class.isAssignableFrom(controllerType)) {
                    continue;
                }
                if (!origin.equals(origin(controllerType))) {
                    continue;
                }
                Field proxy = findProxy(controllerType, type);
                if (proxy == null) {
                    continue;
                }
                Field boss = findBoss(controllerType);
                if (boss == null) {
                    continue;
                }
                List<Container> containers = findContainers(controllerType);
                if (containers.isEmpty()) {
                    continue;
                }
                return new Spec(field, proxy, boss, containers);
            }
        }
        return null;
    }

    /** 控制器里「指向这个实体」的字段。优先选声明类型就是实体类（或更窄）的那个。 */
    private static Field findProxy(Class<?> controllerType, Class<?> entityType) {
        Field fallback = null;
        for (Class<?> c = controllerType; c != null && c != Object.class && !excluded(c); c = c.getSuperclass()) {
            for (Field field : declared(c)) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                Class<?> ft = typeOf(field);
                if (ft == null || !Entity.class.isAssignableFrom(ft)) {
                    continue;
                }
                if (!ft.isAssignableFrom(entityType)) {
                    continue;
                }
                // 声明类型是实体类本身/子类：这才是「代理」字段；
                // LivingEntity/Entity 这种宽类型更可能是 target/owner，只作兜底。
                if (entityType.isAssignableFrom(ft)) {
                    return field;
                }
                if (fallback == null) {
                    fallback = field;
                }
            }
        }
        return fallback;
    }

    /** 控制器持有的 Boss 血条字段。 */
    private static Field findBoss(Class<?> controllerType) {
        for (Class<?> c = controllerType; c != null && c != Object.class && !excluded(c); c = c.getSuperclass()) {
            for (Field field : declared(c)) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                Class<?> ft = typeOf(field);
                if (ft != null && net.minecraft.world.BossEvent.class.isAssignableFrom(ft)) {
                    return field;
                }
            }
        }
        return null;
    }

    /** 同源类里可能登记该控制器的静态容器。 */
    private static List<Container> findContainers(Class<?> controllerType) {
        List<Container> out = new ArrayList<>();
        String pkg = controllerType.getPackageName();
        Set<String> prefixes = new LinkedHashSet<>();
        prefixes.add(pkg + ".");
        int dot = pkg.lastIndexOf('.');
        if (dot > 0) {
            prefixes.add(pkg.substring(0, dot) + ".");
            int up = pkg.lastIndexOf('.', dot - 1);
            if (up > 0) {
                prefixes.add(pkg.substring(0, up) + ".");
            }
        }
        String origin = origin(controllerType);
        int scanned = 0;
        List<String> candidates = new ArrayList<>(new LinkedHashSet<>(classNamesInJar(controllerType)));
        // Forge 扫描结果是 Set，不能靠遍历顺序让登记表碰运气进入预算。
        candidates.removeIf(name -> !matches(name, prefixes));
        candidates.sort(java.util.Comparator.comparingInt((String name) ->
                name.startsWith(pkg + ".") ? 0 : 1).thenComparing(name -> name));
        for (String name : candidates) {
            // 无关模组/包不消耗额度；控制器自身也可能直接持有静态登记表。
            if (scanned++ >= MAX_CLASSES || out.size() >= MAX_CONTAINERS) break;
            Class<?> candidate;
            try {
                candidate = Class.forName(name, false, controllerType.getClassLoader());
            } catch (Throwable ignored) {
                continue;
            }
            if (origin == null || !origin.equals(origin(candidate))) {
                continue;
            }
            for (Field field : declared(candidate)) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                Class<?> ft = typeOf(field);
                if (ft == null) {
                    continue;
                }
                if (Collection.class.isAssignableFrom(ft)) {
                    out.add(new Container(field, LIST));
                } else if (Map.class.isAssignableFrom(ft)) {
                    out.add(new Container(field, MAP));
                } else if (ft.isArray() && ft.getComponentType().isAssignableFrom(controllerType)) {
                    out.add(new Container(field, ARRAY));
                } else if (!ft.isPrimitive() && ft != Object.class && ft.isAssignableFrom(controllerType)) {
                    out.add(new Container(field, SINGLE));
                }
                if (out.size() >= MAX_CONTAINERS) {
                    break;
                }
            }
        }
        return out;
    }

    private static boolean matches(String name, Set<String> prefixes) {
        for (String prefix : prefixes) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 引擎/平台类不参与：控制器必须是模组自己的对象。 */
    private static boolean excluded(Class<?> type) {
        return excludedName(type.getName());
    }

    private static boolean excludedName(String name) {
        return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk.")
                || name.startsWith("sun.") || name.startsWith("net.minecraft.")
                || name.startsWith("net.minecraftforge.") || name.startsWith("com.mojang.")
                || name.startsWith("cpw.mods.") || name.startsWith("org.spongepowered.")
                || name.startsWith("org.objectweb.")
                || name.startsWith("committee.nova.mods.avaritia.");
    }

    private static Field[] declared(Class<?> type) {
        // 用 .class 字节里的字段名逐个取 Field：getDeclaredFields() 会解析所有字段类型，
        // 整合包里缺一个可选依赖就会整体抛 NoClassDefFoundError，这里逐字段容错。
        List<Field> out = new ArrayList<>();
        for (ReflectAccess.FieldInfo info : ReflectAccess.fieldsOf(type)) {
            try {
                out.add(type.getDeclaredField(info.name()));
            } catch (Throwable ignored) {
                // 该字段取不到就跳过
            }
        }
        return out.toArray(new Field[0]);
    }

    private static Class<?> typeOf(Field field) {
        try {
            return field.getType();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String origin(Class<?> type) {
        try {
            var source = type.getProtectionDomain().getCodeSource();
            return source == null || source.getLocation() == null ? null : source.getLocation().toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 只扫同源 jar，避免为了找容器加载整个整合包的类。 */
    private static List<String> classNamesInJar(Class<?> type) {
        String origin = origin(type);
        if (origin == null) {
            return List.of();
        }
        synchronized (JAR_CLASSES) {
            List<String> cached = JAR_CLASSES.get(origin);
            if (cached != null) {
                return cached;
            }
        }
        List<String> names = new ArrayList<>();
        // 运行时优先走 Forge 已扫描的类清单：union: 不必转换成本地 ZIP 路径。
        try {
            ModList mods = ModList.get();
            if (mods != null) {
                mods.forEachModFile(file -> {
                    var scan = file.getScanResult();
                    if (scan == null) return;
                    boolean ownsType = scan.getClasses().stream()
                            .anyMatch(data -> data.clazz().getClassName().equals(type.getName()));
                    if (ownsType) {
                        for (var data : scan.getClasses()) names.add(data.clazz().getClassName());
                    }
                });
            }
        } catch (Exception | LinkageError ignored) {
            // 离线测试或尚未加载 Forge 时，继续读取普通 JAR。
        }
        try {
            URL url = new URL(origin);
            if ("file".equals(url.getProtocol())) {
                Path path = Path.of(url.toURI());
                if (path.toString().endsWith(".jar")) {
                    try (ZipFile zip = new ZipFile(path.toFile())) {
                        var entries = zip.entries();
                        while (entries.hasMoreElements()) {
                            ZipEntry entry = entries.nextElement();
                            String name = entry.getName();
                            if (name.endsWith(".class") && !name.startsWith("META-INF/")) {
                                names.add(name.substring(0, name.length() - 6).replace('/', '.'));
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // 非 file 协议（Forge 的 union/jarjar 文件系统）：走下面的全局清单兜底
        }
        if (names.isEmpty()) {
            // Forge 的 SecureJar 用 union: 协议，无法用 ZipFile 打开；
            // ReflectAccess 已经扫过 mods 目录，这里复用它（只缓存一份）。
            synchronized (JAR_CLASSES) {
                List<String> all = JAR_CLASSES.get("*");
                if (all == null) {
                    all = new ArrayList<>(ReflectAccess.knownClassNames());
                    JAR_CLASSES.put("*", all);
                }
                return all;
            }
        }
        synchronized (JAR_CLASSES) {
            JAR_CLASSES.put(origin, names);
        }
        return names;
    }

    // ------------------------------------------------------------------ 摘除

    private static Holder holderOf(Container container, Object value, Object controller) {
        switch (container.kind) {
            case LIST -> {
                if (value instanceof List<?> list) {
                    int index = identityIndex(list, controller);
                    if (index >= 0) return new Holder(container, value, index);
                }
            }
            case MAP -> {
                if (value instanceof Map<?, ?> map) {
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        if (entry.getKey() == controller || entry.getValue() == controller)
                            return new Holder(container, value, entry);
                    }
                }
            }
            case ARRAY -> {
                if (value instanceof Object[] array) {
                    for (int i = 0; i < array.length; i++) {
                        if (array[i] == controller) return new Holder(container, value, i);
                    }
                }
            }
            case SINGLE -> {
                if (value == controller) return new Holder(container, value, null);
            }
            default -> { }
        }
        return null;
    }

    /** 从所有按身份持有该控制器的静态容器里摘除；返回 {命中数, 成功数}。 */
    private static int[] removeAll(Spec spec, Object controller) {
        int held = 0;
        int removed = 0;
        for (Container container : spec.containers) {
            Object value = ReflectAccess.readStaticQuietly(container.field);
            if (value == null || value == ReflectAccess.NOT_READABLE) {
                continue;
            }
            Holder holder = holderOf(container, value, controller);
            if (holder == null) {
                continue;
            }
            held++;
            if (remove(holder, controller)) {
                removed++;
            }
        }
        return new int[]{held, removed};
    }

    private static boolean remove(Holder holder, Object controller) {
        try {
            switch (holder.container.kind) {
                case LIST -> {
                    if (!(holder.value instanceof List<?> list)) return false;
                    Object key = holder.key;
                    if (key instanceof Integer index) {
                        // ArrayList 家族：直接动内部数组，绕开 remove/clear 的覆写与门禁。
                        if (list instanceof ArrayList<?> arrayList) {
                            if (unsafeRemove(arrayList, controller)) return true;
                        }
                        try { list.remove((int) index); } catch (Throwable ignored) { }
                    } else {
                        try { list.remove(controller); } catch (Throwable ignored) { }
                    }
                    return identityIndex(list, controller) < 0;
                }
                case MAP -> {
                    if (!(holder.value instanceof Map<?, ?> map)) return false;
                    var iterator = map.entrySet().iterator();
                    while (iterator.hasNext()) {
                        Map.Entry<?, ?> entry = iterator.next();
                        if (entry.getKey() == controller || entry.getValue() == controller) iterator.remove();
                    }
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        if (entry.getKey() == controller || entry.getValue() == controller) return false;
                    }
                    return true;
                }
                case ARRAY -> {
                    if (holder.value instanceof Object[] array && holder.key instanceof Integer index) {
                        array[index] = null;
                        return true;
                    }
                    return false;
                }
                case SINGLE -> {
                    if (ReflectAccess.writeStaticQuietly(holder.container.field, null)) {
                        Object now = ReflectAccess.readStaticQuietly(holder.container.field);
                        return now == null;
                    }
                    return false;
                }
                default -> { return false; }
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 按身份从 {@code ArrayList} 内部数组移除一条。
     *
     * <p>只改 {@code elementData} 与 {@code size}，不经过任何覆写方法；
     * 数组元素整体前移，语义与 {@code ArrayList.remove(Object)} 一致。</p>
     */
    private static boolean unsafeRemove(ArrayList<?> list, Object target) {
        synchronized (list) {
            return unsafeRemoveLocked(list, target);
        }
    }

    private static boolean unsafeRemoveLocked(ArrayList<?> list, Object target) {
        Field dataField = null;
        Field sizeField = null;
        for (Field field : ArrayList.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            if (dataField == null && field.getType() == Object[].class) {
                dataField = field;
            } else if (sizeField == null && field.getType() == int.class) {
                sizeField = field;
            }
        }
        if (dataField == null || sizeField == null) {
            return false;
        }
        long dataOffset = ReflectAccess.objectFieldOffset(dataField);
        long sizeOffset = ReflectAccess.objectFieldOffset(sizeField);
        Object[] data = (Object[]) ReflectAccess.getObject(list, dataOffset);
        int size = ReflectAccess.getInt(list, sizeOffset);
        if (data == null || size < 0 || size > data.length) {
            return false;
        }
        if (dataOffset < 0 || sizeOffset < 0) return false;
        Object[] replacement = data.clone();
        int kept = 0;
        for (int i = 0; i < size; i++) {
            if (data[i] != target) replacement[kept++] = data[i];
        }
        if (kept == size) return true;
        java.util.Arrays.fill(replacement, kept, size, null);
        // 先准备副本；写入失败时还原原数组，不留下「数组已移位但 size 没变」的半状态。
        if (!ReflectAccess.putObject(list, dataOffset, replacement)) return false;
        if (!ReflectAccess.putInt(list, sizeOffset, kept)) {
            ReflectAccess.putObject(list, dataOffset, data);
            return false;
        }
        try {
            Field changes = java.util.AbstractList.class.getDeclaredField("modCount");
            long offset = ReflectAccess.objectFieldOffset(changes);
            if (offset >= 0) ReflectAccess.putInt(list, offset, ReflectAccess.getInt(list, offset) + 1);
        } catch (ReflectiveOperationException ignored) { }
        Object raw = ReflectAccess.getObject(list, dataOffset);
        if (!(raw instanceof Object[] actual) || ReflectAccess.getInt(list, sizeOffset) != kept) return false;
        for (int i = 0; i < kept; i++) if (actual[i] == target) return false;
        return true;
    }

    private static int identityIndex(List<?> list, Object target) {
        try {
            Object[] snapshot = list.toArray();
            for (int i = 0; i < snapshot.length; i++) {
                if (snapshot[i] == target) return i;
            }
        } catch (Throwable ignored) {
            // 并发修改/守卫：按未命中处理
        }
        return -1;
    }

    private static void hideBossBar(Spec spec, Object controller) {
        Object boss = read(spec.boss, controller);
        if (boss instanceof ServerBossEvent event) {
            try {
                event.setVisible(false);
                event.removeAllPlayers();
            } catch (Throwable ignored) {
                // 血条关不掉不影响主体注销
            }
        }
    }

    private static int removeProxies(LivingEntity victim, Spec spec, Object controller) {
        int removed = 0;
        if (!(victim.level() instanceof ServerLevel level)) {
            return 0;
        }
        // 主代理直接来自控制器，绝不能再要求它出现在世界枚举中。
        Set<Entity> snapshot = Collections.newSetFromMap(new IdentityHashMap<>());
        snapshot.add(victim);
        Object direct = read(spec.proxy, controller);
        if (direct instanceof LivingEntity living && living.level() == level) snapshot.add(living);
        try {
            for (Entity entity : level.getAllEntities()) snapshot.add(entity);
        } catch (RuntimeException ignored) {
            // 枚举失败仍处理手上已经验证的主代理。
        }
        boolean complete = true;
        for (Entity entity : snapshot) {
            if (!(entity instanceof LivingEntity living) || living instanceof Player
                    || living.level() != level) continue;
            if (living != victim && (!spec.controller.getDeclaringClass().isInstance(living)
                    || read(spec.controller, living) != controller)) continue;
            VanillaKill.finish(living);
            if (living.isRemoved() && detached(level, living)) removed++;
            else complete = false;
        }
        return complete ? removed : -1;
    }

    private static Object read(Field field, Object instance) {
        if (field == null || instance == null || !field.getDeclaringClass().isInstance(instance)) {
            return null;
        }
        try {
            field.setAccessible(true);
            return field.get(instance);
        } catch (Throwable ignored) {
            // 命名模块拒绝 setAccessible 时，退回 Unsafe 按偏移直读。
            long offset = ReflectAccess.objectFieldOffset(field);
            return offset >= 0L ? ReflectAccess.getObject(instance, offset) : null;
        }
    }
}
