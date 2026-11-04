package committee.nova.mods.avaritia.core.launch;

import cpw.mods.modlauncher.api.IEnvironment;
import cpw.mods.modlauncher.api.ITransformationService;
import cpw.mods.modlauncher.api.ITransformer;

import java.util.List;
import java.util.Set;

/**
 * 字节码守卫引导服务（自永恒之爱 HeartTransformationService 移植）。
 *
 * <h2>为什么需要这个类</h2>
 * <p>本 jar 的 {@code META-INF/services/cpw.mods.modlauncher.api.ITransformationService}
 * 会让 Forge 的 {@code ModDirTransformerDiscoverer} 把本 jar 当作「转换器 jar」：
 * 加入 app classpath、同时<b>从普通模组扫描里排除</b>。
 * 这个服务在 ModLauncher 初始化时被 ServiceLoader 发现，{@link #initialize(IEnvironment)}
 * 里完成两件事：</p>
 * <ol>
 *   <li>{@link WardEarlyLaunchPlugin#registerFirst()} — BEFORE 插桩插件排队首；</li>
 *   <li>{@link WardLateLaunchPlugin#ensureLast()} — AFTER 方法守卫插件排队尾。</li>
 * </ol>
 *
 * <h2>容错</h2>
 * <p>全程 try-catch，<b>任何失败都不抛出</b>——转换器服务抛异常会直接终止启动。
 * 整层可用 {@code -Davaritia.ward.byte=false} 关闭（初始化时检测到就直接跳过注册，
 * 本 jar 仍作为普通模组加载，见 {@code WardSelfLocator}）。</p>
 */
public final class WardTransformationService implements ITransformationService {

    @Override
    public String name() {
        return "avaritia_ward_service";
    }

    @Override
    public void initialize(IEnvironment environment) {
        // ★ 本方法运行在 app classloader 环境的启动早期：
        // 这里接触到的每一个类都不能引用游戏/模组类——连 WardByteHooks 都不行
        // （它的方法签名带 Entity，类加载即 NoClassDefFoundError，而 initialize 抛出
        // 任何异常都会让整个启动静默崩溃、latest.log 无记录）。
        // 所以启动闸只看 JVM 系统属性；配置/GUI 层面的总闸在运行期由
        // WardByteHooks 内的 InfinityWard.BYTE_WARD 读取（那边类加载器是 TCL，安全）。
        if (!launchGateEnabled()) {
            return;
        }
        try {
            WardEarlyLaunchPlugin.registerFirst();
        } catch (Throwable ignored) {
            // 注册失败只是少一层字节码兜底，绝不能让启动崩溃
        }
        try {
            WardLateLaunchPlugin.ensureLast();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 启动期闸（仅 JVM 系统属性，不触碰任何模组/游戏类）。
     *
     * <p>{@code -Davaritia.ward.byte=false} 或 {@code -Davaritia.ward.super_defense=false}
     * 时跳过插件注册。任何异常都按「禁用」处理——宁缺一层兜底，不冒启动风险。</p>
     */
    static boolean launchGateEnabled() {
        try {
            String byteWard = System.getProperty("avaritia.ward.byte");
            if (byteWard != null) {
                return Boolean.parseBoolean(byteWard.trim());
            }
            String superDefense = System.getProperty("avaritia.ward.super_defense");
            return superDefense == null || Boolean.parseBoolean(superDefense.trim());
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void onLoad(IEnvironment env, Set<String> otherServices) {
    }

    @Override
    public List<ITransformer> transformers() {
        return List.of();
    }
}
