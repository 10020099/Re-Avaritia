package committee.nova.mods.avaritia.ward.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import committee.nova.mods.avaritia.init.config.ModConfig;
import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.aim.AimWard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.world.level.material.FogType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.lang.reflect.Method;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.CodeSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Local player's opt-in screen-space guard. Filters geometry, not gameplay packets or entities.
 * GUI geometry is checked before batching; direct full-screen quads are checked on the render thread.
 * No third-party class, resource, entity or packet names belong in this policy.
 */
public final class OcclusionWard {
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final String SELF = OcclusionWard.class.getPackageName() + ".";
    private static final String MIXINS = "committee.nova.mods.avaritia.init.mixins.";
    private static final ClassValue<Map<String, Boolean>> TRUSTED_METHODS = new ClassValue<>() {
        @Override
        protected Map<String, Boolean> computeValue(Class<?> type) {
            return new HashMap<>();
        }
    };
    private static final ClassValue<Boolean> VANILLA = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            String name = type.getName();
            boolean gameType = name.startsWith("net.minecraft.") || name.startsWith("com.mojang.blaze3d.");
            boolean forgeType = name.startsWith("net.minecraftforge.client.gui.overlay.")
                    || name.startsWith("net.minecraftforge.client.event.ViewportEvent");
            if (!gameType && !forgeType) {
                return false;
            }
            try {
                Class<?> anchor = forgeType ? ForgeGui.class : Minecraft.class;
                CodeSource own = type.getProtectionDomain().getCodeSource();
                CodeSource game = anchor.getProtectionDomain().getCodeSource();
                return own != null && own.equals(game) && type.getClassLoader() == anchor.getClassLoader();
            } catch (SecurityException unavailable) {
                return false;
            }
        }
    };
    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("Avaritia/Occlusion");
    private static final Map<String, OcclusionPolicy.Coverage> COVERAGE = new HashMap<>();
    private static final Map<String, Long> BLOCKED_UNTIL = new HashMap<>();
    private static long frame;
    private static long decisions;
    private static int guiDepth;
    private static boolean failedOnce;
    private static boolean reportedOnce;

    private OcclusionWard() {
    }

    public static void beginFrame() {
        frame++;
        COVERAGE.clear();
        BLOCKED_UNTIL.entrySet().removeIf(entry -> entry.getValue() < frame);
        // Bounded caches, including worlds that have been unloaded without another GUI draw.
        if (BLOCKED_UNTIL.size() > 256) {
            BLOCKED_UNTIL.clear();
        }
    }

    public static boolean active() {
        if (!InfinityWard.OCCLUSION_WARD || !RenderSystem.isOnRenderThread()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.level != null && mc.player != null
                && mc.screen == null && mc.getOverlay() == null && !mc.player.isDeadOrDying()
                && AimWard.isProtectedPlayer(mc.player);
    }

    public static boolean blockGui(GuiGraphics graphics, ResourceLocation texture,
                                   int x0, int y0, int x1, int y1, int z, float alpha,
                                   ScreenRectangle clip) {
        if (!active() || guiDepth != 0) {
            return false;
        }
        try {
            int width = graphics.guiWidth();
            int height = graphics.guiHeight();
            if (width <= 0 || height <= 0) {
                return false;
            }
            OcclusionPolicy.Rect bounds = transformed(graphics.pose().last().pose(),
                    x0, y0, x1, y1, z, width, height);
            OcclusionPolicy.Rect scissor = clip == null ? null : new OcclusionPolicy.Rect(
                    clip.left() / (double) width, clip.top() / (double) height,
                    clip.right() / (double) width, clip.bottom() / (double) height);
            return decide(bounds, scissor, texture != null, alpha,
                    texture == null ? "" : texture.toString(), "");
        } catch (RuntimeException broken) {
            reportFailure(broken);
            return false;
        }
    }

    /** Avoid duplicate classification at the lower draw entry; balanced by WrapMethod finally. */
    public static void enterGuiDraw() {
        guiDepth++;
    }

    public static void exitGuiDraw() {
        guiDepth = Math.max(0, guiDepth - 1);
    }

    /** Exposes a monotonic decision counter for integration audits without chat/log spam. */
    public static long decisionCount() {
        return decisions;
    }

    public static boolean blockDirect(BufferBuilder.RenderedBuffer buffer) {
        if (guiDepth != 0 || !active()) {
            return false;
        }
        try {
            BufferBuilder.DrawState state = buffer.drawState();
            if (state.mode() != VertexFormat.Mode.QUADS || state.vertexCount() != 4 || state.indexOnly()) {
                return false;
            }
            VertexFormat format = state.format();
            // World meshes (normals/lightmap) and text batches do not enter this screen-space path.
            if (format != DefaultVertexFormat.POSITION_TEX_COLOR
                    && format != DefaultVertexFormat.POSITION_TEX
                    && format != DefaultVertexFormat.POSITION_COLOR
                    && format != DefaultVertexFormat.POSITION) {
                return false;
            }
            Matrix4f projection = RenderSystem.getProjectionMatrix();
            if (Math.abs(projection.m23()) > 0.0001F || Math.abs(projection.m33() - 1.0F) > 0.0001F) {
                return false;
            }
            if (!targetsPlayerOutput()) {
                return false;
            }
            ShaderInstance shader = RenderSystem.getShader();
            Matrix4f transform = new Matrix4f(projection).mul(RenderSystem.getModelViewMatrix());
            ByteBuffer vertices = buffer.vertexBuffer().duplicate().order(ByteOrder.nativeOrder());
            int stride = format.getVertexSize();
            int colorOffset = format == DefaultVertexFormat.POSITION_TEX_COLOR ? 20
                    : format == DefaultVertexFormat.POSITION_COLOR ? 12 : -1;
            int base = vertices.position();
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            double alpha = 0.0;
            for (int i = 0; i < 4; i++) {
                int offset = base + i * stride;
                Vector4f point = new Vector4f(vertices.getFloat(offset), vertices.getFloat(offset + 4),
                        vertices.getFloat(offset + 8), 1.0F).mul(transform);
                if (!Float.isFinite(point.w) || Math.abs(point.w) < 0.000001F) {
                    return false;
                }
                double x = (point.x / point.w + 1.0) * 0.5;
                double y = (1.0 - point.y / point.w) * 0.5;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
                alpha = Math.max(alpha, colorOffset < 0 ? 1.0
                        : (vertices.get(offset + colorOffset + 3) & 255) / 255.0);
            }
            alpha *= RenderSystem.getShaderColor()[3];
            return decide(new OcclusionPolicy.Rect(minX, minY, maxX, maxY), directClip(),
                    format.hasUV(0), alpha, "", shader == null ? "" : shader.getName());
        } catch (RuntimeException broken) {
            reportFailure(broken);
            return false;
        }
    }

    /** Standard resource-backed post chains; normal scene shaders and framebuffer presentation are retained. */
    public static boolean blockPostChain(String name, RenderTarget screenTarget) {
        if (!active() || screenTarget != Minecraft.getInstance().getMainRenderTarget()
                || name == null || allowed("shader", name)) {
            return false;
        }
        // Built-in post chains (outline, spectator effects) retain vanilla resource semantics.
        if (name.indexOf(':') < 0 || name.startsWith(ResourceLocation.DEFAULT_NAMESPACE + ":")) {
            return false;
        }
        Source source = source();
        if (allowed("source", source.key)) {
            return false;
        }
        // GameRenderer may execute a mod-installed chain from an otherwise vanilla call site.
        // Its resource plus main-output target are the policy boundary, not that call site's class.
        reportBlock(source.key, "shader:" + name);
        return true;
    }

    /**
     * Fog is another whole-scene cover: preserve the event's environment-derived
     * initial values and reject extra mutations while looking through ordinary air.
     * Water/lava/fluid extensions keep their original rendering, as do non-player cameras.
     * Event constructors are explicitly exempted by their mixins, not by a time window.
     */
    public static boolean blockFogMutation(Camera camera) {
        if (!active() || camera == null || camera.getEntity() != Minecraft.getInstance().player
                || camera.getFluidInCamera() != FogType.NONE) {
            return false;
        }
        Source source = source();
        if (source.vanilla || allowed("source", source.key)) {
            return false;
        }
        reportBlock(source.key, "fog");
        return true;
    }

    private static boolean targetsPlayerOutput() {
        RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        int draw = GlStateManager._getInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        return target != null && (draw == 0 || draw == target.frameBufferId);
    }

    private static OcclusionPolicy.Rect directClip() {
        if (!GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
            return null;
        }
        int[] box = new int[4];
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, box);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        if (viewport[2] <= 0 || viewport[3] <= 0) {
            return new OcclusionPolicy.Rect(0.0, 0.0, 0.0, 0.0);
        }
        return new OcclusionPolicy.Rect((box[0] - viewport[0]) / (double) viewport[2],
                1.0 - (box[1] + box[3] - viewport[1]) / (double) viewport[3],
                (box[0] + box[2] - viewport[0]) / (double) viewport[2],
                1.0 - (box[1] - viewport[1]) / (double) viewport[3]);
    }

    private static OcclusionPolicy.Rect transformed(Matrix4f pose, int x0, int y0, int x1, int y1,
                                                    int z, int width, int height) {
        Vector4f a = new Vector4f(x0, y0, z, 1.0F).mul(pose);
        Vector4f b = new Vector4f(x0, y1, z, 1.0F).mul(pose);
        Vector4f c = new Vector4f(x1, y0, z, 1.0F).mul(pose);
        Vector4f d = new Vector4f(x1, y1, z, 1.0F).mul(pose);
        return new OcclusionPolicy.Rect(
                Math.min(Math.min(a.x, b.x), Math.min(c.x, d.x)) / width,
                Math.min(Math.min(a.y, b.y), Math.min(c.y, d.y)) / height,
                Math.max(Math.max(a.x, b.x), Math.max(c.x, d.x)) / width,
                Math.max(Math.max(a.y, b.y), Math.max(c.y, d.y)) / height);
    }

    private static boolean decide(OcclusionPolicy.Rect bounds, OcclusionPolicy.Rect clip,
                                  boolean textured, double alpha, String texture, String shader) {
        if (!bounds.finite() || !Double.isFinite(alpha) || alpha <= 0.0) {
            return false;
        }
        Source source = source();
        if (source.vanilla || allowed("texture", texture, "shader", shader)
                || allowed("source", source.key)) {
            return false;
        }
        decisions++;
        boolean latched = BLOCKED_UNTIL.getOrDefault(source.key, -1L) >= frame;
        OcclusionPolicy.Rect visible = bounds.intersect(OcclusionPolicy.SCREEN);
        if (clip != null) {
            visible = visible.intersect(clip);
        }
        if (visible.area() <= 0.0) {
            return false;
        }
        OcclusionPolicy.Coverage coverage = COVERAGE.computeIfAbsent(source.key, key -> new OcclusionPolicy.Coverage());
        if (OcclusionPolicy.obstructs(visible, null, textured, alpha)
                || coverage.add(visible, textured, alpha)) {
            // A short, source-specific latch also suppresses subordinate scanlines/tiles next frame.
            BLOCKED_UNTIL.put(source.key, frame + 2);
            reportBlock(source.key, texture.isEmpty() ? shader : "texture:" + texture);
            return true;
        }
        return latched;
    }

    private static Source source() {
        return WALKER.walk(stream -> stream.limit(48)
                .filter(f -> !plumbing(f))
                .findFirst()
                .map(f -> new Source(f.getClassName() + "#" + f.getMethodName(), trusted(f)))
                .orElse(new Source("unknown", false)));
    }

    private static boolean plumbing(StackWalker.StackFrame f) {
        String name = f.getClassName();
        if (name.startsWith(SELF) || name.startsWith(MIXINS)
                || name.startsWith("java.") || name.startsWith("jdk.") || name.startsWith("sun.")
                || name.startsWith("org.spongepowered.") || name.startsWith("com.llamalad7.")) {
            return true;
        }
        boolean bridge = name.equals("net.minecraft.client.gui.GuiGraphics")
                || name.startsWith("net.minecraftforge.client.event.ViewportEvent")
                || name.equals("net.minecraft.client.renderer.PostChain")
                || name.startsWith("com.mojang.blaze3d.vertex.")
                || name.equals("com.mojang.blaze3d.systems.RenderSystem");
        // Injected methods in an engine class are not engine provenance. Our own merged
        // wrappers are plumbing; foreign merged handlers remain visible to source().
        return bridge && (trusted(f) || ownMixin(f));
    }

    private static boolean trusted(StackWalker.StackFrame f) {
        Class<?> owner = f.getDeclaringClass();
        if (!VANILLA.get(owner)) {
            return false;
        }
        String signature = f.getMethodName() + f.getDescriptor();
        return TRUSTED_METHODS.get(owner).computeIfAbsent(signature, ignored -> {
            try {
                Method method = owner.getDeclaredMethod(f.getMethodName(), f.getMethodType().parameterArray());
                return method.getAnnotation(MixinMerged.class) == null;
            } catch (ReflectiveOperationException | LinkageError | SecurityException unavailable) {
                return false;
            }
        });
    }

    private static boolean ownMixin(StackWalker.StackFrame f) {
        try {
            Method method = f.getDeclaringClass().getDeclaredMethod(f.getMethodName(),
                    f.getMethodType().parameterArray());
            MixinMerged merged = method.getAnnotation(MixinMerged.class);
            return merged != null && merged.mixin().startsWith(MIXINS);
        } catch (ReflectiveOperationException | LinkageError | SecurityException unavailable) {
            return false;
        }
    }

    private static boolean allowed(String type, String value) {
        return allowed(type, value, "", "");
    }

    private static boolean allowed(String type, String value, String otherType, String otherValue) {
        try {
            List<? extends String> rules = ModConfig.wardOcclusionAllow.get();
            for (String rule : rules) {
                int split = rule.indexOf(':');
                if (split <= 0) {
                    continue;
                }
                String kind = rule.substring(0, split);
                String pattern = rule.substring(split + 1);
                if (kind.equals(type) && !value.isEmpty() && OcclusionPolicy.wildcard(pattern, value)
                        || kind.equals(otherType) && !otherValue.isEmpty() && OcclusionPolicy.wildcard(pattern, otherValue)) {
                    return true;
                }
            }
        } catch (IllegalStateException notLoaded) {
            // Config may not be loaded yet. There is no built-in third-party allow list.
        }
        return false;
    }

    private static void reportBlock(String source, String resource) {
        if (!reportedOnce) {
            reportedOnce = true;
            LOGGER.info("[avaritia] 防遮挡已触发：{} {}（只过滤客户端画面）", source, resource);
        }
    }

    private static void reportFailure(RuntimeException broken) {
        if (!failedOnce) {
            failedOnce = true;
            LOGGER.warn("[avaritia] 防遮挡绘制检查失败，本次绘制放行", broken);
        }
    }

    private record Source(String key, boolean vanilla) {
    }
}
