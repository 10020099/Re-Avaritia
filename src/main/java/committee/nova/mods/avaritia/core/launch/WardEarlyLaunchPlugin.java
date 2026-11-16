package committee.nova.mods.avaritia.core.launch;

import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;

import java.util.EnumSet;

/**
 * 字节码层 BEFORE 插件（自永恒之爱 HeartLaunchPluginService 移植）。
 *
 * <p>把自己注册为 {@code LaunchPluginHandler} 的<b>第一个</b>插件（BEFORE 阶段最先执行），
 * 然后对每个游戏/模组类跑 {@link WardAccessGuard} 的字段写入插桩，并在首个类上
 * 顺带 {@link WardLateLaunchPlugin#ensureLast()} 把 AFTER 守卫排尾。</p>
 *
 * <p>只处理非可信包（{@code java. / javax. / jdk. / sun. / cpw.mods. /
 * org.spongepowered. / org.objectweb. / 本模组自身}以外的全部——
 * 即 {@code net.minecraft.}、{@code net.minecraftforge.}、{@code com.mojang.} 与所有模组）。</p>
 */
public final class WardEarlyLaunchPlugin implements ILaunchPluginService {

    static final String NAME = "avaritia_ward_transformer";

    private static final String[] SKIPPED_PREFIXES = {
            "java.", "javax.", "jdk.", "sun.",
            "cpw.mods.", "org.spongepowered.", "org.objectweb.",
            "committee.nova.mods.avaritia.",
    };

    /** 是否已把自己注册为队首（幂等）。 */
    private static boolean registered;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public EnumSet<Phase> handlesClass(Type classType, boolean isEmpty) {
        String name = classType.getClassName();
        for (String prefix : SKIPPED_PREFIXES) {
            if (name.startsWith(prefix)) {
                return EnumSet.noneOf(Phase.class);
            }
        }
        return EnumSet.of(Phase.BEFORE);
    }

    @Override
    public boolean processClass(Phase phase, ClassNode classNode, Type classType, String reason) {
        if (phase != Phase.BEFORE || classNode == null) {
            return false;
        }
        // 只处理真正的类加载；跳过 computing_frames 等探测性重入
        // （与对手插件一致，避免对同一 ClassNode 重复插桩、也避免拖慢启动）
        if (!"classloading".equals(reason)) {
            return false;
        }
        // ★ 启动期闸只看 JVM 属性：本类被 app classloader 加载，不能触碰带游戏类
        // 签名的 WardByteHooks（类加载即 NoClassDefFoundError）。
        if (!WardTransformationService.launchGateEnabled()) {
            return false;
        }
        // 首个被处理的类：把 AFTER 守卫排尾（幂等，只生效一次）
        // 排不进也只是少一层方法头守卫，绝不能让类转换崩溃
        try {
            WardLateLaunchPlugin.ensureLast();
        } catch (Throwable ignored) {
        }
        boolean changed = false;
        try {
            changed = WardAccessGuard.transform(classNode);
        } catch (Throwable t) {
            LaunchLog.error("avaritia access guard failed on " + classNode.name, t);
        }
        // 血量槽归位：把「血量读数被劫持」的实体覆写改回父类实现（allSuper 语义）。
        // 与访问守卫互不影响，各自容错，任何一个失败都不阻断类加载。
        try {
            changed |= HealthSlotRestorer.transform(classNode);
        } catch (Throwable t) {
            LaunchLog.error("avaritia health-slot failed on " + classNode.name, t);
        }
        // 对手机制拦截：废掉「换 klass 指针」与「移除链 cancel」这两类底层手段。
        // 原生血量与原生移除恢复后，普通的写 0 就能真正砍死。
        try {
            changed |= ModMechanismInterceptor.transform(classNode);
        } catch (Throwable t) {
            LaunchLog.error("avaritia mechanism failed on " + classNode.name, t);
        }
        return changed;
    }

    /** 把本插件插入 LaunchPluginHandler 队首（反射 + Unsafe 容错，幂等）。 */
    static synchronized void registerFirst() {
        if (registered) {
            return;
        }
        try {
            Object launcher = Class.forName("cpw.mods.modlauncher.Launcher")
                    .getField("INSTANCE").get(null);
            java.lang.reflect.Field lpField = launcher.getClass().getDeclaredField("launchPlugins");
            lpField.setAccessible(true);
            Object launchPlugins = lpField.get(launcher);
            java.lang.reflect.Field pluginsField =
                    Class.forName("cpw.mods.modlauncher.LaunchPluginHandler")
                            .getDeclaredField("plugins");
            pluginsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Map<String, ILaunchPluginService> plugins =
                    (java.util.Map<String, ILaunchPluginService>) pluginsField.get(launchPlugins);
            if (plugins != null && plugins.get(NAME) instanceof WardEarlyLaunchPlugin) {
                registered = true;
                return;
            }
            java.util.LinkedHashMap<String, ILaunchPluginService> reordered =
                    new java.util.LinkedHashMap<>();
            reordered.put(NAME, new WardEarlyLaunchPlugin());
            if (plugins != null) {
                plugins.forEach((key, plugin) -> {
                    if (!NAME.equals(key)) {
                        reordered.put(key, plugin);
                    }
                });
            }
            pluginsField.set(launchPlugins, reordered);
            registered = true;
            LaunchLog.info("Registered the avaritia launch plugin first ({} plugins)", reordered.size());
        } catch (Throwable t) {
            LaunchLog.error("Unable to register the avaritia launch plugin", t);
        }
    }
}
