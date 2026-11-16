package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * <h2>外部复活登记表摘除</h2>
 *
 * <p>有些模组给自己的 Boss 配了「不死保险」：把实例登记进一张
 * {@code UUID → 实体} 的静态表，再由独立线程按几十毫秒一轮巡检——
 * 发现实体不在世界里就硬塞回去，连 {@code removalReason} 和 {@code dead} 一起清掉。
 * 这种复活<b>绕过 {@code EntityJoinLevelEvent}</b>（它直接操作实体分区表），
 * 所以靠事件闸门拦不住，表现为「打死了、进度也给了，但实体还在」。</p>
 *
 * <h3>为什么摘表</h3>
 * <p>这类巡检线程的循环体第一句通常是「表空了就直接返回」。表一空，
 * 线程自动空转，不需要停线程、不需要碰 JVM。</p>
 *
 * <h3>怎么找（不写模组名/类名）</h3>
 * <ol>
 *   <li>从实体类拿到它所在的 jar；</li>
 *   <li>在 jar 里找<b>常量池引用了该实体类型（或其父类）</b>的类——
 *       登记表的持有者必然引用了被登记的类型；</li>
 *   <li>在这些类里找 {@code static Map} 字段，读实例（不触发类初始化）；</li>
 *   <li>表里存在该实体 UUID 且登记的就是它 → 摘掉这一条。</li>
 * </ol>
 *
 * <p>判定只依赖「静态 Map 里存着这个实体的 UUID」这一行为事实。
 * 扫过的 jar 结果会缓存。</p>
 */
public final class ResurrectTablePurge {

    /** jar → 疑似持有登记表的类名（解析一次后缓存）。 */
    private static final Map<String, List<String>> CANDIDATES = new ConcurrentHashMap<>();

    /** 已确认没有可摘登记的目标（避免反复扫描）。 */
    private static final Set<String> SCANNED = ConcurrentHashMap.newKeySet();

    private ResurrectTablePurge() {
    }

    /**
     * 尝试把实体从外部复活登记表里摘掉。
     *
     * <p><b>开关跟随 GUI 的「防复活」</b>（{@code ward.respawn_gate}）：
     * 这一层做的就是防复活，所以必须受同一个开关管理，否则玩家在界面上关掉了
     * 防复活、这里却还在偷偷拦，行为就不可预期了。</p>
     *
     * @return true 表示确实摘掉了一条登记
     */
    public static boolean purge(LivingEntity entity) {
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return false;
        }
        if (!InfinityWard.RESPAWN_GATE_WARD) {
            return false;          // GUI「防复活」未开启
        }
        String jar = jarOf(entity.getClass());
        if (jar == null) {
            return false;
        }
        List<String> candidates = CANDIDATES.computeIfAbsent(jar,
            key -> findReferrers(entity.getClass(), key));
        if (candidates.isEmpty()) {
            if (SCANNED.add("nocand:" + entity.getClass().getName())) {
                Const.LOGGER.info("击杀收尾: {} 未找到引用它的外部登记表（jar={}）",
                    entity.getClass().getSimpleName(), jar);
            }
            return false;
        }
        UUID uuid = entity.getUUID();
        boolean purged = false;
        ClassLoader loader = entity.getClass().getClassLoader();
        for (String className : candidates) {
            Class<?> holder;
            try {
                holder = Class.forName(className, false, loader);
            } catch (Throwable ignored) {
                continue;
            }
            purged |= purgeMaps(holder, uuid, entity);
        }
        if (!purged && SCANNED.add("noentry:" + entity.getClass().getName())) {
            Const.LOGGER.info("击杀收尾: {} 有 {} 个疑似登记表持有者，但表里没有该实体（UUID={}）",
                entity.getClass().getSimpleName(), String.valueOf(candidates.size()), uuid.toString());
        }
        return purged;
    }

    private static boolean purgeMaps(Class<?> holder, UUID uuid, Entity entity) {
        boolean purged = false;
        for (Field field : holder.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || !Map.class.isAssignableFrom(field.getType())) {
                continue;
            }
            Object value = ReflectAccess.readStaticQuietly(field);
            if (!(value instanceof Map<?, ?> map) || map.isEmpty()) {
                continue;
            }
            try {
                if (!map.containsKey(uuid)) {
                    continue;
                }
                Object registered = map.get(uuid);
                if (registered != null && registered != entity) {
                    // 同一 UUID 但登记的是别的对象：可能是新替身，一并摘掉
                    if (!(registered instanceof Entity)) {
                        continue;
                    }
                }
                map.remove(uuid);
                purged = true;
                Const.LOGGER.info("击杀收尾: 已摘除复活登记 {}#{}（剩余 {} 条）",
                    holder.getSimpleName(), field.getName(), String.valueOf(map.size()));
            } catch (Throwable ignored) {
                // 不可变表 / 并发冲突：跳过
            }
        }
        return purged;
    }

    // ------------------------------------------------------------------ jar 扫描

    private static String jarOf(Class<?> type) {
        try {
            var source = type.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            // ★ 必须走 toURI().getPath() 或 new File(url)：
            // url.getPath() 在 Windows 上返回 "/D:/.../x.jar"（带前导斜杠），
            // 直接喂给 ZipFile 会抛 FileNotFoundException，扫描就静默失败了。
            java.net.URI uri = source.getLocation().toURI();
            java.io.File file = new java.io.File(uri);
            return file.isFile() ? file.getAbsolutePath() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<String> findReferrers(Class<?> entityClass, String jarPath) {
        List<String> needles = new ArrayList<>();
        for (Class<?> c = entityClass; c != null && c != Object.class; c = c.getSuperclass()) {
            needles.add(c.getName().replace('.', '/'));
        }
        List<String> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(jarPath)) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || name.contains("$")) {
                    continue;
                }
                byte[] bytes;
                try (InputStream in = zip.getInputStream(entry)) {
                    bytes = in.readAllBytes();
                } catch (Throwable ignored) {
                    continue;
                }
                if (refersToAny(bytes, needles)) {
                    out.add(name.substring(0, name.length() - 6).replace('/', '.'));
                }
            }
        } catch (Throwable t) {
            Const.LOGGER.debug("复活表扫描失败 {}：{}", jarPath, String.valueOf(t.getMessage()));
        }
        return out;
    }

    private static boolean refersToAny(byte[] haystack, Collection<String> needles) {
        for (String needle : needles) {
            byte[] target = needle.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            int limit = haystack.length - target.length;
            for (int i = 0; i <= limit; i++) {
                if (haystack[i] != target[0]) {
                    continue;
                }
                boolean match = true;
                for (int j = 1; j < target.length; j++) {
                    if (haystack[i + j] != target[j]) {
                        match = false;
                        break;
                    }
                }
                if (match) {
                    return true;
                }
            }
        }
        return false;
    }
}
