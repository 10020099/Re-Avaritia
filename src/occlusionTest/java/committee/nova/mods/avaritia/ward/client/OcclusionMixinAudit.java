package committee.nova.mods.avaritia.ward.client;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.launch.platform.container.ContainerHandleVirtual;
import org.spongepowered.asm.launch.platform.container.IContainerHandle;
import org.spongepowered.asm.logging.ILogger;
import org.spongepowered.asm.logging.LoggerAdapterConsole;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.*;
import org.spongepowered.asm.util.ReEntranceLock;

import java.io.*;
import java.lang.reflect.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Applies the real Mixin/MixinExtras pipeline to game bytecode without starting Minecraft. */
public final class OcclusionMixinAudit {
    private static final String BASE = "committee.nova.mods.avaritia.init.mixins.";
    private static final String CONFIG = "occlusion.audit.mixins.json";
    private static final String[] AIM_MIXINS = {"AimEntityMixin", "AimServerPlayerMixin", "AimCameraMixin", "AimRenderMixin",
            "AimClientPacketMixin", "AimViewportMixin", "AimViewportFovMixin", "AimFovModifierMixin", "AimObserverMixin",
            "CameraRotationInvoker", "LocalPlayerMixin"};
    private static final String[] AIM_TARGETS = {"net.minecraft.world.entity.Entity", "net.minecraft.server.level.ServerPlayer",
            "net.minecraft.client.Camera", "net.minecraft.client.renderer.GameRenderer", "net.minecraft.client.multiplayer.ClientPacketListener",
            "net.minecraft.client.Minecraft", "net.minecraft.client.player.LocalPlayer",
            "net.minecraftforge.client.event.ViewportEvent$ComputeCameraAngles", "net.minecraftforge.client.event.ViewportEvent$ComputeFov",
            "net.minecraftforge.client.event.ComputeFovModifierEvent"};
    private static final String[] MIXINS = {"OcclusionGuiMixin", "OcclusionBufferMixin", "OcclusionFrameMixin", "OcclusionPostChainMixin",
            "OcclusionFogColorMixin", "OcclusionFogDistanceMixin",
            "AimEntityMixin", "AimServerPlayerMixin", "AimCameraMixin", "AimRenderMixin", "AimClientPacketMixin",
            "AimViewportMixin", "AimViewportFovMixin", "AimFovModifierMixin", "AimObserverMixin", "CameraRotationInvoker", "LocalPlayerMixin"};
    private static final String[] TARGETS = {"net.minecraft.client.gui.GuiGraphics", "com.mojang.blaze3d.vertex.BufferUploader", "net.minecraft.client.Minecraft", "net.minecraft.client.renderer.PostChain",
            "net.minecraftforge.client.event.ViewportEvent$ComputeFogColor", "net.minecraftforge.client.event.ViewportEvent$RenderFog",
            "net.minecraft.world.entity.Entity", "net.minecraft.server.level.ServerPlayer", "net.minecraft.client.Camera",
            "net.minecraft.client.renderer.GameRenderer", "net.minecraft.client.multiplayer.ClientPacketListener",
            "net.minecraft.client.player.LocalPlayer", "net.minecraftforge.client.event.ViewportEvent$ComputeCameraAngles",
            "net.minecraftforge.client.event.ViewportEvent$ComputeFov", "net.minecraftforge.client.event.ComputeFovModifierEvent"};
    private static final List<String> APPLIED = new ArrayList<>();
    private static final Path ROOT = Path.of(System.getProperty("avaritia.audit.root"));
    private static final boolean PRODUCTION = Boolean.getBoolean("avaritia.audit.production");
    private static final Map<String, byte[]> RESOURCES = new HashMap<>();

    private static byte[] resource(String name) throws IOException {
        if (RESOURCES.containsKey(name)) return RESOURCES.get(name);
        if (PRODUCTION && name.startsWith("committee/nova/mods/avaritia/")) {
            try (ZipFile jar = new ZipFile(ROOT.resolve("build/libs/Re-Avaritia-forge-1.20.1-1.4.4-release-all.jar").toFile())) {
                var entry = jar.getEntry(name);
                if (entry != null) try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
            }
        }
        if (PRODUCTION && Arrays.stream(TARGETS).anyMatch(t -> name.equals(t.replace('.', '/') + ".class"))) {
            Path game = ROOT.resolve(".gradle/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-srg.jar");
            try (ZipFile jar = new ZipFile(game.toFile()); InputStream in = jar.getInputStream(jar.getEntry(name))) { return in.readAllBytes(); }
        }
        try (InputStream in = OcclusionMixinAudit.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) throw new FileNotFoundException(name);
            return in.readAllBytes();
        }
    }

    private static final class Service implements IMixinService, IClassProvider, IClassBytecodeProvider, ITransformerProvider, IClassTracker, IMixinAuditTrail {
        private final ReEntranceLock lock = new ReEntranceLock(1);
        public String getName() { return "occlusion-bytecode-audit"; }
        public boolean isValid() { return true; }
        public void prepare() { }
        public MixinEnvironment.Phase getInitialPhase() { return MixinEnvironment.Phase.PREINIT; }
        public void offer(IMixinInternal internal) { }
        public void init() { }
        public void beginPhase() { }
        public void checkEnv(Object environment) { }
        public ReEntranceLock getReEntranceLock() { return lock; }
        public IClassProvider getClassProvider() { return this; }
        public IClassBytecodeProvider getBytecodeProvider() { return this; }
        public ITransformerProvider getTransformerProvider() { return this; }
        public IClassTracker getClassTracker() { return this; }
        public IMixinAuditTrail getAuditTrail() { return this; }
        public Collection<String> getPlatformAgents() { return List.of(); }
        public IContainerHandle getPrimaryContainer() { return new ContainerHandleVirtual("occlusion-audit"); }
        public Collection<IContainerHandle> getMixinContainers() { return List.of(); }
        public InputStream getResourceAsStream(String name) {
            try { return new ByteArrayInputStream(resource(name)); } catch (IOException absent) { return null; }
        }
        public String getSideName() { return "CLIENT"; }
        public MixinEnvironment.CompatibilityLevel getMinCompatibilityLevel() { return MixinEnvironment.CompatibilityLevel.JAVA_17; }
        public MixinEnvironment.CompatibilityLevel getMaxCompatibilityLevel() { return MixinEnvironment.CompatibilityLevel.JAVA_17; }
        public ILogger getLogger(String name) { return new LoggerAdapterConsole(name); }
        public URL[] getClassPath() { return new URL[0]; }
        public Class<?> findClass(String name) throws ClassNotFoundException { return findClass(name, false); }
        public Class<?> findClass(String name, boolean initialize) throws ClassNotFoundException {
            return Class.forName(name, initialize, OcclusionMixinAudit.class.getClassLoader());
        }
        public Class<?> findAgentClass(String name, boolean initialize) throws ClassNotFoundException { return findClass(name, initialize); }
        public ClassNode getClassNode(String name) throws ClassNotFoundException, IOException { return getClassNode(name, false); }
        public ClassNode getClassNode(String name, boolean transformers) throws ClassNotFoundException, IOException {
            ClassNode node = new ClassNode(); new ClassReader(resource(name.replace('.', '/') + ".class")).accept(node, ClassReader.EXPAND_FRAMES); return node;
        }
        public Collection<ITransformer> getTransformers() { return List.of(); }
        public Collection<ITransformer> getDelegatedTransformers() { return List.of(); }
        public void addTransformerExclusion(String name) { }
        public void registerInvalidClass(String name) { }
        public boolean isClassLoaded(String name) { return false; }
        public String getClassRestrictions(String name) { return ""; }
        public void onApply(String target, String mixin) { APPLIED.add(mixin); }
        public void onPostProcess(String target) { }
        public void onGenerate(String target, String generator) { }
    }

    private record Key(String name) implements IPropertyKey { }
    private static final class Properties implements IGlobalPropertyService {
        private final Map<IPropertyKey, Object> values = new HashMap<>();
        public IPropertyKey resolveKey(String name) { return new Key(name); }
        @SuppressWarnings("unchecked") public <T> T getProperty(IPropertyKey key) { return (T) values.get(key); }
        public void setProperty(IPropertyKey key, Object value) { values.put(key, value); }
        public <T> T getProperty(IPropertyKey key, T fallback) { T value = getProperty(key); return value == null ? fallback : value; }
        public String getPropertyString(IPropertyKey key, String fallback) { Object value = values.get(key); return value == null ? fallback : value.toString(); }
    }

    public static void main(String[] args) throws Exception {
        // Install an in-process bytecode-only host. No launch service, game constructor or agent is invoked.
        MixinService.boot();
        Field singleton = MixinService.class.getDeclaredField("instance"); singleton.setAccessible(true);
        Object host = singleton.get(null);
        Field service = MixinService.class.getDeclaredField("service"); service.setAccessible(true); service.set(host, new Service());
        Field properties = MixinService.class.getDeclaredField("propertyService"); properties.setAccessible(true); properties.set(host, new Properties());
        String config = "{\"required\":true,\"minVersion\":\"0.8\",\"compatibilityLevel\":\"JAVA_17\",\"package\":\"" + BASE.substring(0,BASE.length()-1) + "\",\"client\":[\"" + String.join("\",\"",MIXINS) + "\"],\"injectors\":{\"defaultRequire\":1}}";
        RESOURCES.put(CONFIG, config.getBytes(StandardCharsets.UTF_8));
        if (PRODUCTION) {
            try (ZipFile jar = new ZipFile(ROOT.resolve("build/libs/Re-Avaritia-forge-1.20.1-1.4.4-release-all.jar").toFile())) {
                byte[] refmap = jar.getInputStream(jar.getEntry("avaritia.refmap.json")).readAllBytes();
                RESOURCES.put("avaritia.refmap.json",refmap);
                RESOURCES.put(CONFIG,config.replace("\"client\"", "\"refmap\":\"avaritia.refmap.json\",\"client\"").getBytes(StandardCharsets.UTF_8));
            }
        }
        MixinBootstrap.init();
        Method phase = MixinEnvironment.class.getDeclaredMethod("gotoPhase", MixinEnvironment.Phase.class); phase.setAccessible(true); phase.invoke(null,MixinEnvironment.Phase.DEFAULT);
        MixinEnvironment environment = MixinEnvironment.getCurrentEnvironment();
        environment.setSide(MixinEnvironment.Side.CLIENT);
        environment.setObfuscationContext(PRODUCTION ? "searge" : null);
        environment.setOption(MixinEnvironment.Option.DISABLE_REFMAP,!PRODUCTION);
        Mixins.addConfiguration(CONFIG);
        Class<?> transformerType = Class.forName("org.spongepowered.asm.mixin.transformer.MixinTransformer");
        Constructor<?> constructor = transformerType.getDeclaredConstructor(); constructor.setAccessible(true);
        IMixinTransformer transformer = (IMixinTransformer) constructor.newInstance();
        environment.setActiveTransformer(transformer);
        MixinExtrasBootstrap.init();
        Path output = ROOT.resolve(".tmp/occlusion-mixin-audit/" + (PRODUCTION ? "srg" : "mojmap"));
        Files.createDirectories(output);
        int wrappers = 0;
        for (String target : TARGETS) {
            byte[] input = resource(target.replace('.', '/') + ".class");
            byte[] transformed = transformer.transformClassBytes(target,target,input);
            if (Arrays.equals(input,transformed)) throw new AssertionError("Target unchanged: " + target);
            ClassNode node = new ClassNode(); new ClassReader(transformed).accept(node,0);
            int calls = 0;
            boolean aimTarget = Arrays.asList(AIM_TARGETS).contains(target);
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof MethodInsnNode call) {
                        if (call.owner.endsWith("/OcclusionWard")) calls++;
                        if (aimTarget && (call.owner.endsWith("/AimWard") || call.owner.endsWith("/AimSourceWard")
                                || call.owner.endsWith("/AimCameraWard"))) calls++;
                    }
                }
                if (method.visibleAnnotations != null && method.visibleAnnotations.stream().anyMatch(a -> a.desc.endsWith("/MixinMerged;"))
                        && (method.name.contains("avaritia$texture") || method.name.contains("avaritia$tintedTexture")
                        || method.name.contains("avaritia$solid") || method.name.contains("avaritia$gradient"))) wrappers++;
            }
            if (calls == 0) throw new AssertionError("No guard calls: " + target);
            Path destination = output.resolve(target.replace('.', '/') + ".class"); Files.createDirectories(destination.getParent()); Files.write(destination,transformed);
            System.out.println("PASS actual " + (PRODUCTION ? "SRG" : "Mojmap") + " transform: " + target + "; guard calls=" + calls);
        }
        if (wrappers != 4) throw new AssertionError("Expected four merged GUI wrappers with source annotations, got " + wrappers);
        for (String mixin : MIXINS) if (APPLIED.stream().noneMatch(n -> n.endsWith(mixin))) throw new AssertionError("Not applied: " + mixin);
        System.out.println("PASS " + TARGETS.length + " real target transformations and four annotated GUI wrappers; no game initialization");
    }
}
