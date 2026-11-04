package committee.nova.mods.avaritia.core.launch;

import net.minecraftforge.fml.loading.ModDirTransformerDiscoverer;
import net.minecraftforge.fml.loading.moddiscovery.AbstractJarFileModLocator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * 自定位器（自永恒之爱 HeartSelfLocator 移植）——让「转换器 jar」仍是「模组」。
 *
 * <h2>为什么需要</h2>
 * <p>本 jar 因声明了 {@code ITransformationService} 被
 * {@code ModDirTransformerDiscoverer} 从普通模组扫描中排除。
 * 没有定位器的话，{@code @Mod} 主类不会加载——物品/方块/网络全部消失。</p>
 *
 * <p>这个 {@code IModLocator} 通过它自己的 services 声明被发现（jar 已在 app
 * classpath 上），{@link #scanCandidates()} 把本 jar 重新作为模组候选返回。</p>
 */
public final class WardSelfLocator extends AbstractJarFileModLocator {

    @Override
    public String name() {
        return "avaritia_ward_self_locator";
    }

    @Override
    public void initArguments(java.util.Map<String, ?> arguments) {
    }

    @Override
    public Stream<Path> scanCandidates() {
        try {
            Path self = selfJarPath();
            if (self != null && Files.isRegularFile(self)
                    && !ModDirTransformerDiscoverer.allExcluded().contains(self)) {
                return Stream.of(self);
            }
        } catch (Throwable t) {
            LaunchLog.error("avaritia self-locate failed", t);
        }
        // 兜底：在被排除列表里找包含本模组标记的 jar
        for (Path excluded : ModDirTransformerDiscoverer.allExcluded()) {
            try {
                Path normalized = excluded.toAbsolutePath().normalize();
                if (Files.isRegularFile(normalized) && containsOurMod(normalized)) {
                    return Stream.of(normalized);
                }
            } catch (Throwable ignored) {
            }
        }
        LaunchLog.error("avaritia jar could not re-locate itself as a mod; mod content may not load!",
                new IllegalStateException("self-locate failed"));
        return Stream.empty();
    }

    private static Path selfJarPath() {
        try {
            var source = WardSelfLocator.class.getProtectionDomain().getCodeSource();
            if (source != null && source.getLocation() != null) {
                return Path.of(source.getLocation().toURI()).toAbsolutePath().normalize();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean containsOurMod(Path jar) {
        try (java.util.jar.JarFile file = new java.util.jar.JarFile(jar.toFile())) {
            return file.getEntry("committee/nova/mods/avaritia/Avaritia.class") != null
                    && file.getEntry("META-INF/mods.toml") != null;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
