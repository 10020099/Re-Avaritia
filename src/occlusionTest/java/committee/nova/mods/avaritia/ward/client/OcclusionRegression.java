package committee.nova.mods.avaritia.ward.client;

import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import javax.tools.*;
import java.io.*;
import java.lang.reflect.*;
import java.net.URI;
import java.net.URL;
import java.nio.*;
import java.nio.file.*;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.*;

/** Runs unchanged compiled guard code with explicit game-service fixtures and real offscreen GL. */
public final class OcclusionRegression {
    private static final String BASE = "committee.nova.mods.avaritia.";
    private static final String WARD = BASE + "ward.client.OcclusionWard";
    private static final Path ROOT = Path.of(System.getProperty("avaritia.audit.root"));
    private static final Path GUARD_CLASSES = Path.of(System.getProperty("avaritia.audit.classes",
            ROOT.resolve("build/classes/java/main").toString()));
    private static final boolean BASELINE = Boolean.getBoolean("avaritia.audit.baseline");
    private static Loader loader;
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static Class<?> type(String name) throws Exception { return loader.loadClass(name); }
    private static Object make(String name) throws Exception { return type(name).getConstructor().newInstance(); }
    private static Object call(String owner, String method, Class<?>[] signature, Object... args) throws Exception {
        try { return type(owner).getMethod(method, signature).invoke(null, args); }
        catch (InvocationTargetException failure) { throw new AssertionError(owner + "." + method, failure.getCause()); }
    }
    private static void field(String owner, String name, Object value) throws Exception { type(owner).getField(name).set(null, value); }
    private static Object mc() throws Exception { return type("net.minecraft.client.Minecraft").getField("INSTANCE").get(null); }
    private static void mcField(String name, Object value) throws Exception { mc().getClass().getField(name).set(mc(), value); }
    private static void nextFrame() throws Exception { call(WARD, "beginFrame", new Class<?>[0]); }
    private static void clearLatch() throws Exception { for (int i = 0; i < 3; i++) nextFrame(); }
    private static void rules(List<String> rules) throws Exception { field("net.minecraftforge.common.ForgeConfigSpec$ConfigValue", "value", rules); }
    private static Object texture(String id) throws Exception {
        return type("net.minecraft.resources.ResourceLocation").getConstructor(String.class).newInstance(id);
    }
    private static boolean gui(String owner, String method, Object graphics, String texture,
                               int x0, int y0, int x1, int y1, float alpha, Object clip) throws Exception {
        return (Boolean) call(owner, method, new Class<?>[]{type("net.minecraft.client.gui.GuiGraphics"),
                type("net.minecraft.resources.ResourceLocation"), int.class, int.class, int.class, int.class,
                float.class, type("net.minecraft.client.gui.navigation.ScreenRectangle")},
                graphics, texture == null ? null : texture(texture), x0, y0, x1, y1, alpha, clip);
    }

    private static void policyTests() {
        check(OcclusionPolicy.obstructs(OcclusionPolicy.SCREEN, null, true, 1), "fullscreen image");
        check(OcclusionPolicy.obstructs(new OcclusionPolicy.Rect(-.2, -.2, 1.2, 1.2), null, true, 1), "overscan image");
        check(!OcclusionPolicy.obstructs(new OcclusionPolicy.Rect(1.1, 0, 2, 1), null, true, 1), "offscreen image");
        check(!OcclusionPolicy.obstructs(OcclusionPolicy.SCREEN, new OcclusionPolicy.Rect(0, 0, .1, .1), true, 1), "scissor reduces coverage");
        check(!OcclusionPolicy.obstructs(OcclusionPolicy.SCREEN, null, true, 0), "fully transparent draw retained");
        check(OcclusionPolicy.obstructs(OcclusionPolicy.SCREEN, null, true, 1.0 / 255), "first visible fade-in frame blocked");
        check(OcclusionPolicy.obstructs(OcclusionPolicy.SCREEN, null, false, .01), "faint full-screen flash blocked");
        check(OcclusionPolicy.obstructs(new OcclusionPolicy.Rect(0, .4, 1, .4 + 1.0 / 2160), null, false, .01), "high-resolution single scanline blocked");
        check(!OcclusionPolicy.obstructs(OcclusionPolicy.SCREEN, new OcclusionPolicy.Rect(0, 0, .1, .001), false, .01), "clipped thin line retained");
        check(!OcclusionPolicy.obstructs(new OcclusionPolicy.Rect(Double.NaN, 0, 1, 1), null, true, 1), "invalid coordinates");
        check(!OcclusionPolicy.obstructs(OcclusionPolicy.SCREEN, null, false, Double.NaN), "invalid alpha");
        check(OcclusionPolicy.obstructs(new OcclusionPolicy.Rect(0, 0, 1, .08), null, false, 1), "letterbox bar");
        check(OcclusionPolicy.obstructs(new OcclusionPolicy.Rect(0, 0, .08, 1), null, false, 1), "side curtain");
        check(!OcclusionPolicy.obstructs(new OcclusionPolicy.Rect(.02, .02, .18, .18), null, true, 1), "minimap-sized widget");
        check(OcclusionPolicy.obstructs(new OcclusionPolicy.Rect(.35, .35, .65, .65), null, true, 1), "opaque crosshair panel");
        OcclusionPolicy.Coverage sparse = new OcclusionPolicy.Coverage();
        for (int i = 0; i < 20; i++) {
            check(!sparse.add(new OcclusionPolicy.Rect(0, 0, .08, .08), true, 1), "overlapping widgets do not accumulate twice");
            check(!sparse.add(new OcclusionPolicy.Rect(.92, .92, 1, 1), true, 1), "distant widgets do not fill empty gap");
        }
        OcclusionPolicy.Coverage tiles = new OcclusionPolicy.Coverage();
        boolean blocked = false;
        for (int i = 0; i < 100; i++) blocked |= tiles.add(new OcclusionPolicy.Rect((i % 10) / 10.0,
                (i / 10) / 10.0, (i % 10 + 1) / 10.0, (i / 10 + 1) / 10.0), true, 1);
        check(blocked, "tiled screen coverage detected");
        check(OcclusionPolicy.wildcard("demo:*", "demo:image"), "resource wildcard");
        check(!OcclusionPolicy.wildcard("demo:*", "other:image"), "wildcard namespace isolated");
        check(OcclusionPolicy.wildcard("a*b*c", "a12b34c"), "multiple wildcard segments");
        check(!OcclusionPolicy.wildcard("*#draw", "x#drawLater"), "source match not prefix");
        System.out.println("PASS geometry policy, clipping, transparency, sparse widgets and tiled masks");
    }

    private static void integrationTests() throws Exception {
        String panel = "example.overlay.Panel";
        Object graphics = make("net.minecraft.client.gui.GuiGraphics");
        Class<?> game = type("net.minecraft.client.Minecraft");
        Object player = game.getField("player").get(mc());
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "switch defaults off");
        field(BASE + "ward.InfinityWard", "OCCLUSION_WARD", true);
        check(gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "external fullscreen blocked");
        clearLatch();
        check(!gui(panel, "draw", graphics, "demo:small", 0, 0, 64, 32, 1, null), "small HUD retained");
        check(!gui("net.minecraft.client.gui.Gui", "normal", graphics, "minecraft:full", 0, 0, 800, 600, 1, null), "vanilla HUD retained");
        check(gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "vanilla call did not grant tick trust");
        check(!gui("net.minecraftforge.client.gui.overlay.ForgeGui", "normal", graphics, "minecraft:full", 0, 0, 800, 600, 1, null), "Forge HUD retained");
        check(gui("net.minecraft.client.gui.Gui", "foreignMerged", graphics, "demo:full", 0, 0, 800, 600, 1, null), "foreign merged handler not trusted as vanilla");
        check(gui("net.minecraft.client.gui.Spoof", "normal", graphics, "demo:full", 0, 0, 800, 600, 1, null), "vanilla-looking class from addon not trusted");
        check(gui(panel, "viaWrapper", graphics, "demo:full", 0, 0, 800, 600, 1, null), "own merged wrapper does not hide addon provenance");
        clearLatch();
        Object clip = type("net.minecraft.client.gui.navigation.ScreenRectangle").getConstructor(int.class, int.class, int.class, int.class)
                .newInstance(0, 0, 80, 60);
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, clip), "GUI scissor respected");
        Object pose = graphics.getClass().getField("matrix").get(graphics);
        ((Matrix4f)pose).translation(1600, 0, 0);
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "GUI translated offscreen");
        ((Matrix4f)pose).identity().scale(10, 10, 1);
        check(gui(panel, "draw", graphics, "demo:scaled", 0, 0, 80, 60, 1, null), "scaled geometry classified after transform");
        ((Matrix4f)pose).identity();
        rules(List.of("texture:demo:full"));
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "explicit texture allowance overrides latch");
        check(gui(panel, "draw", graphics, "demo:different", 0, 0, 800, 600, 1, null), "allowance does not leak to another resource");
        rules(List.of("source:example.overlay.Panel#draw"));
        check(!gui(panel, "draw", graphics, "demo:different", 0, 0, 800, 600, 1, null), "exact source allowance");
        rules(List.of());
        mcField("screen", make("net.minecraft.client.gui.screens.Screen"));
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "open screen retained");
        mcField("screen", null);
        mcField("overlay", make("net.minecraft.client.gui.screens.Overlay"));
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "loading overlay retained");
        mcField("overlay", null);
        type("net.minecraft.world.entity.player.Player").getField("protectedArmor").set(player, false);
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "incomplete armor unprotected");
        type("net.minecraft.world.entity.player.Player").getField("protectedArmor").set(player, true);
        type("net.minecraft.world.entity.player.Player").getField("dead").set(player, true);
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "dead player not filtered");
        type("net.minecraft.world.entity.player.Player").getField("dead").set(player, false);
        mcField("player", null);
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "logout safe");
        mcField("player", player);
        field(BASE + "ward.InfinityWard", "OCCLUSION_WARD", false);
        check(!gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "hot switch disable");
        field(BASE + "ward.InfinityWard", "OCCLUSION_WARD", true);
        check(gui(panel, "draw", graphics, "demo:full", 0, 0, 800, 600, 1, null), "hot switch enable");
        System.out.println("PASS production guard: HUD provenance, merged handlers, transforms, allowances, armor and hot switching");
    }

    private static Object quad(int count) throws Exception {
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 24).order(ByteOrder.nativeOrder());
        float[][] xy = {{0, 0}, {0, 600}, {800, 600}, {800, 0}};
        for (float[] p : xy) vertices.putFloat(p[0]).putFloat(p[1]).putFloat(0).putFloat(0).putFloat(0).putInt(-1);
        vertices.flip();
        Object format = type("com.mojang.blaze3d.vertex.DefaultVertexFormat").getField("POSITION_TEX_COLOR").get(null);
        Class<?> rendered = type("com.mojang.blaze3d.vertex.BufferBuilder$RenderedBuffer");
        // javac retains the game's non-static member-class metadata when resolving
        // the production method signature, so the fixture also receives an outer instance.
        Constructor<?> constructor = rendered.getDeclaredConstructors()[0];
        return constructor.getParameterCount() == 4
                ? constructor.newInstance(make("com.mojang.blaze3d.vertex.BufferBuilder"), vertices, format, count)
                : constructor.newInstance(vertices, format, count);
    }

    private static boolean direct(Object quad) throws Exception {
        return (Boolean) call("example.overlay.Panel", "direct", new Class<?>[]{type("com.mojang.blaze3d.vertex.BufferBuilder$RenderedBuffer")}, quad);
    }

    private static void residualTests() throws Exception {
        String panel = "example.overlay.Panel";
        Object graphics = make("net.minecraft.client.gui.GuiGraphics");
        int leaked = 0;
        clearLatch();
        for (int frame = 0; frame < 360; frame++) {
            nextFrame();
            // A recurring narrow, faint rolling band from a separate visual source.
            float alpha = (frame % 13 + 1) / 255.0F;
            int y = Math.floorMod(frame * 9, 740) - 70;
            if (y + 28 > 0 && y < 600
                    && !gui(panel, "signal", graphics, null, 0, y, 800, y + 28, alpha, null)) leaked++;
        }
        if (BASELINE) check(leaked > 0, "baseline must reproduce rolling-band leakage");
        else check(leaked == 0, "rolling band remains blocked through faint alpha and arbitrary source frames");
        int bandLeaks = leaked;
        clearLatch();
        leaked = 0;
        // Short pulses whose phase never reaches the old transparency threshold.
        for (int tick = 0; tick < 25; tick++) {
            nextFrame();
            float alpha = (tick % 9) / 255.0F;
            boolean blocked = gui(panel, "pulse", graphics, null, 0, 0, 800, 600, alpha, null);
            if (alpha > 0 && !blocked) leaked++;
            if (alpha == 0) check(!blocked, "zero alpha remains a no-op even while latched");
        }
        if (BASELINE) check(leaked > 0, "baseline must reproduce low-alpha pulse leakage");
        else check(leaked == 0, "pulses blocked from the first nonzero alpha");
        clearLatch();
        boolean first = gui(panel, "signal", graphics, null, 0, 100, 800, 101, 1.0F / 255, null);
        boolean sub = gui(panel, "signal", graphics, null, 200, 200, 202, 201, 1.0F / 255, null);
        if (BASELINE) check(!first && !sub, "baseline ignores faint scanline and subordinate noise");
        else check(first && sub, "recognized source also blocks faint subordinate speckles");
        check(!gui(panel, "unrelated", graphics, "demo:widget", 5, 5, 69, 37, .05F, null), "signal source latch does not suppress other small HUD sources");
        clearLatch();
        for (int y = 0; y < 600; y += 4) {
            boolean blocked = gui(panel, "signal", graphics, null, 0, y, 800, y + 1, .01F, null);
            if (!BASELINE) check(blocked, "each scanline blocked including the first in the batch");
        }
        System.out.println((BASELINE ? "REPRODUCED baseline" : "PASS fixed")
                + " residual patterns: rolling-band leaks=" + bandLeaks + ", faint-pulse leaks=" + leaked);
    }

    private static float readFloat(Object event, String name) throws Exception {
        return (Float) event.getClass().getMethod(name).invoke(event);
    }

    private static Object fogEvent(Object camera, boolean color) throws Exception {
        if (color) {
            return type("net.minecraftforge.client.event.ViewportEvent$ComputeFogColor")
                    .getConstructor(type("net.minecraft.client.Camera"), float.class, float.class, float.class, float.class)
                    .newInstance(camera, .5F, .6F, .7F, .8F);
        }
        Class<?> mode = type("net.minecraft.client.renderer.FogRenderer$FogMode");
        Class<?> fluid = type("net.minecraft.world.level.material.FogType");
        Class<?> shape = type("com.mojang.blaze3d.shaders.FogShape");
        return type("net.minecraftforge.client.event.ViewportEvent$RenderFog")
                .getConstructor(mode, fluid, type("net.minecraft.client.Camera"), float.class, float.class, float.class, shape)
                .newInstance(mode.getField("FOG_TERRAIN").get(null), fluid.getField("NONE").get(null),
                        camera, .5F, 32F, 128F, shape.getField("CYLINDER").get(null));
    }

    private static void fogTests() throws Exception {
        Object camera = make("net.minecraft.client.Camera");
        Object player = mc().getClass().getField("player").get(mc());
        camera.getClass().getField("entity").set(camera, player);
        String panel = "example.overlay.Panel";
        Object color = fogEvent(camera, true);
        check(Math.abs(readFloat(color, "getRed") - .6F) < .00001F, "real fog event constructor retains initial red");
        check(Math.abs(readFloat(color, "getGreen") - .7F) < .00001F, "real fog event constructor retains initial green");
        check(Math.abs(readFloat(color, "getBlue") - .8F) < .00001F, "real fog event constructor retains initial blue");
        call(panel, "fogColor", new Class<?>[]{Object.class}, color);
        check(Math.abs(readFloat(color, "getRed") - .6F) < .00001F, "merged event blocks extra red mutation");
        check(Math.abs(readFloat(color, "getGreen") - .7F) < .00001F, "merged event blocks extra green mutation");
        check(Math.abs(readFloat(color, "getBlue") - .8F) < .00001F, "merged event blocks extra blue mutation");
        Object distance = fogEvent(camera, false);
        check(readFloat(distance, "getNearPlaneDistance") == 32F && readFloat(distance, "getFarPlaneDistance") == 128F,
                "real fog constructor retains environment planes");
        call(panel, "fogDistance", new Class<?>[]{Object.class}, distance);
        check(readFloat(distance, "getNearPlaneDistance") == 32F, "near-plane setter and scale blocked");
        check(readFloat(distance, "getFarPlaneDistance") == 128F, "far-plane setter and scale blocked");
        check(distance.getClass().getMethod("getFogShape").invoke(distance).toString().equals("CYLINDER"), "fog shape retained");
        check((Boolean)distance.getClass().getMethod("isCanceled").invoke(distance), "canceled event still has safe original planes");
        Class<?> fluid = type("net.minecraft.world.level.material.FogType");
        for (String environment : List.of("WATER", "LAVA", "POWDER_SNOW")) {
            camera.getClass().getField("fluid").set(camera, fluid.getField(environment).get(null));
            Object waterColor = fogEvent(camera, true);
            call(panel, "fogColor", new Class<?>[]{Object.class}, waterColor);
            check(readFloat(waterColor, "getRed") == .01F, environment + " color extensions retained");
            Object waterDistance = fogEvent(camera, false);
            call(panel, "fogDistance", new Class<?>[]{Object.class}, waterDistance);
            check(Math.abs(readFloat(waterDistance, "getFarPlaneDistance") - .3F) < .00001F,
                    environment + " distance extensions retained");
        }
        camera.getClass().getField("fluid").set(camera, fluid.getField("NONE").get(null));
        rules(List.of("source:example.overlay.Panel#fogColor"));
        color = fogEvent(camera, true);
        call(panel, "fogColor", new Class<?>[]{Object.class}, color);
        check(readFloat(color, "getRed") == .01F, "fog source allowance retained");
        rules(List.of());
        color = fogEvent(camera, true);
        call(panel, "fogColor", new Class<?>[]{Object.class}, color);
        check(readFloat(color, "getRed") == .6F, "fog allowance does not create a tick trust window");
        field(BASE + "ward.InfinityWard", "OCCLUSION_WARD", false);
        color = fogEvent(camera, true);
        call(panel, "fogColor", new Class<?>[]{Object.class}, color);
        check(readFloat(color, "getRed") == .01F, "fog switch off restores external effects immediately");
        field(BASE + "ward.InfinityWard", "OCCLUSION_WARD", true);
        camera.getClass().getField("entity").set(camera, make("net.minecraft.world.entity.Entity"));
        color = fogEvent(camera, true);
        call(panel, "fogColor", new Class<?>[]{Object.class}, color);
        check(readFloat(color, "getRed") == .01F, "non-player camera effects retained");
        camera.getClass().getField("entity").set(camera, player);
        player.getClass().getField("protectedArmor").set(player, false);
        color = fogEvent(camera, true);
        call(panel, "fogColor", new Class<?>[]{Object.class}, color);
        check(readFloat(color, "getRed") == .01F, "incomplete armor does not guard fog");
        player.getClass().getField("protectedArmor").set(player, true);
        mcField("screen", make("net.minecraft.client.gui.screens.Screen"));
        color = fogEvent(camera, true);
        call(panel, "fogColor", new Class<?>[]{Object.class}, color);
        check(readFloat(color, "getRed") == .01F, "screen exemptions also apply to fog");
        mcField("screen", null);
        System.out.println("PASS real transformed fog event execution: initialization, setters/scales, shape, water/lava/snow, source rules and switch");
    }

    private static void directTests() throws Exception {
        String render = "com.mojang.blaze3d.systems.RenderSystem";
        Object quad = quad(4);
        Matrix4f projection = new Matrix4f().setOrtho(0, 800, 600, 0, -1000, 1000);
        field(render, "projection", projection);
        field(render, "modelView", new Matrix4f());
        check(direct(quad), "direct fullscreen shader quad blocked");
        int before = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        check(direct(quad), "repeated direct guard");
        check(GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == before, "guard does not bind another target");
        clearLatch();
        field(render, "projection", new Matrix4f().setPerspective(1.2f, 1.3f, .1f, 100));
        check(!direct(quad), "world perspective draws retained");
        field(render, "projection", projection);
        check(!direct(quad(8)), "arbitrary mesh batches retained");
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glViewport(0, 0, 800, 600);
        GL11.glScissor(0, 0, 40, 30);
        check(!direct(quad), "direct GL scissor respected");
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        int fbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo);
        check(!direct(quad), "unrelated offscreen FBO retained");
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        GL30.glDeleteFramebuffers(fbo);
        check((Boolean) call("com.mojang.blaze3d.pipeline.RenderTarget", "foreignMerged", new Class<?>[]{type("com.mojang.blaze3d.vertex.BufferBuilder$RenderedBuffer")}, quad), "foreign merged framebuffer handler classified");
        check(!(Boolean) call("net.minecraft.client.gui.Gui", "directNormal", new Class<?>[]{type("com.mojang.blaze3d.vertex.BufferBuilder$RenderedBuffer")}, quad), "engine direct draw retained");
        Class<?> callback = Class.forName("org.spongepowered.asm.mixin.injection.callback.CallbackInfo");
        Object ci = callback.getConstructor(String.class, boolean.class).newInstance("audit", true);
        Object disposable = quad(4);
        Class<?> mixin = type(BASE + "init.mixins.OcclusionBufferMixin");
        Method handler = mixin.getDeclaredMethod("avaritia$filterScreenQuad", disposable.getClass(), callback);
        handler.setAccessible(true);
        handler.invoke(null, disposable, ci);
        check((Boolean) callback.getMethod("isCancelled").invoke(ci), "actual production mixin canceled");
        check(disposable.getClass().getField("releases").getInt(disposable) == 1, "canceled buffer released exactly once");
        Object mainTarget = mc().getClass().getField("target").get(mc());
        Class<?> targetClass = type("com.mojang.blaze3d.pipeline.RenderTarget");
        Class<?>[] postSignature = {String.class, targetClass};
        check((Boolean)call(WARD, "blockPostChain", postSignature, "demo:shaders/post/mask.json", mainTarget), "custom chain on player target blocked");
        check(!(Boolean)call(WARD, "blockPostChain", postSignature, "minecraft:shaders/post/entity_outline.json", mainTarget), "built-in outline retained");
        check(!(Boolean)call(WARD, "blockPostChain", postSignature, "demo:shaders/post/mask.json", make("com.mojang.blaze3d.pipeline.RenderTarget")), "offscreen chain retained");
        rules(List.of("shader:demo:*"));
        check(!(Boolean)call(WARD, "blockPostChain", postSignature, "demo:shaders/post/mask.json", mainTarget), "shader allowance");
        rules(List.of());
        check(GL11.glGetError() == GL11.GL_NO_ERROR, "GL state checks caused no error");
        System.out.println("PASS real offscreen GL: direct shader quads, perspective/FBO/scissor exclusions, post chains and buffer release");
    }

    private static String drawMethod(String name, String annotation) {
        return annotation + " public static boolean " + name + "(net.minecraft.client.gui.GuiGraphics g, net.minecraft.resources.ResourceLocation t, int x0,int y0,int x1,int y1,float a,net.minecraft.client.gui.navigation.ScreenRectangle c) {return " + WARD + ".blockGui(g,t,x0,y0,x1,y1,0,a,c);}";
    }
    // MixinMerged has @Target({}); the real transformer adds it in bytecode, so do we.
    private static final String MERGED = "";
    private static void add(Map<String,String> sources, String name, String body) {
        sources.put(name, "package " + name.substring(0,name.lastIndexOf('.')) + ";\n" + body);
    }
    private static Map<String,byte[]> fixtures() throws Exception {
        Map<String,String> s = new LinkedHashMap<>();
        add(s,"net.minecraft.resources.ResourceLocation","public class ResourceLocation {public static final String DEFAULT_NAMESPACE=\"minecraft\";private final String id;public ResourceLocation(String s){id=s;}public String toString(){return id;}}");
        add(s,"net.minecraft.world.entity.Entity","public class Entity {}");
        add(s,"net.minecraft.world.entity.player.Player","public class Player extends net.minecraft.world.entity.Entity {public boolean protectedArmor=true,dead;public boolean isDeadOrDying(){return dead;}}");
        add(s,"net.minecraft.world.level.material.FogType","public enum FogType {NONE,WATER,LAVA,POWDER_SNOW;}");
        add(s,"net.minecraft.client.Camera","public class Camera {public net.minecraft.world.entity.Entity entity;public net.minecraft.world.level.material.FogType fluid=net.minecraft.world.level.material.FogType.NONE;public net.minecraft.world.entity.Entity getEntity(){return entity;}public net.minecraft.world.level.material.FogType getFluidInCamera(){return fluid;}}");
        add(s,"net.minecraft.client.renderer.GameRenderer","public class GameRenderer {}");
        add(s,"net.minecraftforge.client.event.ViewportEvent","public class ViewportEvent extends net.minecraftforge.eventbus.api.Event {private final net.minecraft.client.Camera camera;public ViewportEvent(net.minecraft.client.renderer.GameRenderer r,net.minecraft.client.Camera c,double t){camera=c;}public net.minecraft.client.Camera getCamera(){return camera;}}");
        add(s,"net.minecraft.client.player.LocalPlayer","public class LocalPlayer extends net.minecraft.world.entity.player.Player {}");
        add(s,"net.minecraft.client.multiplayer.ClientLevel","public class ClientLevel {}");
        add(s,"net.minecraft.client.gui.screens.Screen","public class Screen {}");
        add(s,"net.minecraft.client.gui.screens.Overlay","public class Overlay {}");
        add(s,"net.minecraft.client.Minecraft","public class Minecraft {public static final Minecraft INSTANCE=new Minecraft();public net.minecraft.client.renderer.GameRenderer gameRenderer=new net.minecraft.client.renderer.GameRenderer();public net.minecraft.client.multiplayer.ClientLevel level=new net.minecraft.client.multiplayer.ClientLevel();public net.minecraft.client.gui.screens.Screen screen;public net.minecraft.client.gui.screens.Overlay overlay;public net.minecraft.client.player.LocalPlayer player=new net.minecraft.client.player.LocalPlayer();public com.mojang.blaze3d.pipeline.RenderTarget target=new com.mojang.blaze3d.pipeline.RenderTarget();public static Minecraft getInstance(){return INSTANCE;}public net.minecraft.client.gui.screens.Overlay getOverlay(){return overlay;}public com.mojang.blaze3d.pipeline.RenderTarget getMainRenderTarget(){return target;}}");
        add(s,BASE+"ward.InfinityWard","public class InfinityWard {public static boolean OCCLUSION_WARD=false;}");
        add(s,BASE+"ward.aim.AimWard","public class AimWard {public static boolean isProtectedPlayer(net.minecraft.world.entity.player.Player p){return p!=null&&p.protectedArmor;}}");
        add(s,"net.minecraftforge.common.ForgeConfigSpec","public class ForgeConfigSpec {public static class ConfigValue<T> {public static Object value=java.util.List.of();public T get(){return (T)value;}}}");
        add(s,BASE+"init.config.ModConfig","public class ModConfig {public static final net.minecraftforge.common.ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> wardOcclusionAllow=new net.minecraftforge.common.ForgeConfigSpec.ConfigValue<>();}");
        add(s,"net.minecraft.client.gui.navigation.ScreenRectangle","public record ScreenRectangle(int left,int top,int width,int height) {public int right(){return left+width;}public int bottom(){return top+height;}}");
        add(s,"com.mojang.blaze3d.vertex.PoseStack","public class PoseStack {public final org.joml.Matrix4f matrix;public PoseStack(org.joml.Matrix4f m){matrix=m;}public Pose last(){return new Pose(matrix);}public record Pose(org.joml.Matrix4f pose){}}");
        add(s,"net.minecraft.client.gui.GuiGraphics","public class GuiGraphics {public final org.joml.Matrix4f matrix=new org.joml.Matrix4f();public int guiWidth(){return 800;}public int guiHeight(){return 600;}public com.mojang.blaze3d.vertex.PoseStack pose(){return new com.mojang.blaze3d.vertex.PoseStack(matrix);}"+drawMethod("ownWrapper","")+"}");
        String direct="public static boolean directNormal(com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer b){return "+WARD+".blockDirect(b);}";
        add(s,"net.minecraft.client.gui.Gui","public class Gui {"+drawMethod("normal","")+drawMethod("foreignMerged",MERGED)+direct+"}");
        add(s,"net.minecraft.client.gui.Spoof","public class Spoof {"+drawMethod("normal","")+"}");
        add(s,"net.minecraftforge.client.gui.overlay.ForgeGui","public class ForgeGui {"+drawMethod("normal","")+"}");
        String via="public static boolean viaWrapper(net.minecraft.client.gui.GuiGraphics g,net.minecraft.resources.ResourceLocation t,int x0,int y0,int x1,int y1,float a,net.minecraft.client.gui.navigation.ScreenRectangle c){return net.minecraft.client.gui.GuiGraphics.ownWrapper(g,t,x0,y0,x1,y1,a,c);}";
        String fogColor = "public static void fogColor(Object e)throws Exception {for(String n:new String[]{\"setRed\",\"setGreen\",\"setBlue\"})e.getClass().getMethod(n,float.class).invoke(e,.01F);}";
        String fogDistance = "public static void fogDistance(Object e)throws Exception {e.getClass().getMethod(\"setNearPlaneDistance\",float.class).invoke(e,0F);e.getClass().getMethod(\"setFarPlaneDistance\",float.class).invoke(e,3F);e.getClass().getMethod(\"scaleNearPlaneDistance\",float.class).invoke(e,.1F);e.getClass().getMethod(\"scaleFarPlaneDistance\",float.class).invoke(e,.1F);e.getClass().getMethod(\"setFogShape\",com.mojang.blaze3d.shaders.FogShape.class).invoke(e,com.mojang.blaze3d.shaders.FogShape.SPHERE);e.getClass().getMethod(\"setCanceled\",boolean.class).invoke(e,true);}";
        add(s,"example.overlay.Panel","public class Panel {"+drawMethod("draw","")+drawMethod("signal","")+drawMethod("pulse","")+drawMethod("unrelated","")+via+fogColor+fogDistance+"public static boolean direct(com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer b){return "+WARD+".blockDirect(b);}}");
        add(s,"com.mojang.blaze3d.pipeline.RenderTarget","public class RenderTarget {public int frameBufferId=0;"+MERGED+" public static boolean foreignMerged(com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer b){return "+WARD+".blockDirect(b);}}");
        add(s,"com.mojang.blaze3d.platform.GlStateManager","public class GlStateManager {public static int _getInteger(int k){return org.lwjgl.opengl.GL11.glGetInteger(k);}}");
        add(s,"com.mojang.blaze3d.systems.RenderSystem","public class RenderSystem {public static org.joml.Matrix4f projection=new org.joml.Matrix4f(),modelView=new org.joml.Matrix4f();public static boolean isOnRenderThread(){return true;}public static float[] getShaderColor(){return new float[]{1,1,1,1};}public static org.joml.Matrix4f getProjectionMatrix(){return projection;}public static org.joml.Matrix4f getModelViewMatrix(){return modelView;}public static net.minecraft.client.renderer.ShaderInstance getShader(){return new net.minecraft.client.renderer.ShaderInstance();}}");
        add(s,"net.minecraft.client.renderer.ShaderInstance","public class ShaderInstance {public String getName(){return \"demo:filter\";}}");
        add(s,"com.mojang.blaze3d.vertex.VertexFormat","public class VertexFormat {public final int stride;public final boolean uv;public VertexFormat(int s,boolean u){stride=s;uv=u;}public int getVertexSize(){return stride;}public boolean hasUV(int i){return uv&&i==0;}public enum Mode {QUADS,TRIANGLES;}}");
        add(s,"com.mojang.blaze3d.vertex.DefaultVertexFormat","public class DefaultVertexFormat {public static final VertexFormat POSITION_TEX_COLOR=new VertexFormat(24,true),POSITION_TEX=new VertexFormat(20,true),POSITION_COLOR=new VertexFormat(16,false),POSITION=new VertexFormat(12,false);}");
        add(s,"com.mojang.blaze3d.vertex.BufferBuilder","public class BufferBuilder {public record DrawState(VertexFormat format,int vertexCount,VertexFormat.Mode mode,boolean indexOnly) {} public static class RenderedBuffer {private final java.nio.ByteBuffer data;private final DrawState state;public int releases;public RenderedBuffer(java.nio.ByteBuffer b,VertexFormat f,int n){data=b;state=new DrawState(f,n,VertexFormat.Mode.QUADS,false);}public java.nio.ByteBuffer vertexBuffer(){return data;}public DrawState drawState(){return state;}public void release(){releases++;}}}");
        Map<String,Bytes> output = new HashMap<>();
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        try (StandardJavaFileManager standard = compiler.getStandardFileManager(null,null,null)) {
            JavaFileManager manager = new ForwardingJavaFileManager<>(standard) {
                @Override public JavaFileObject getJavaFileForOutput(Location location,String name,JavaFileObject.Kind kind,FileObject sibling) {
                    Bytes bytes=new Bytes(name,kind);output.put(name,bytes);return bytes;
                }
            };
            List<JavaFileObject> units=new ArrayList<>();
            s.forEach((n,c)->units.add(new Source(n,c)));
            check(compiler.getTask(null,manager,null,List.of("-proc:none","--release","17","-Xlint:none","-classpath",System.getProperty("java.class.path")),null,units).call(),"fixture compilation");
        }
        Map<String,byte[]> bytes=new HashMap<>();
        output.forEach((n,b)-> {
            org.objectweb.asm.ClassReader reader=new org.objectweb.asm.ClassReader(b.out.toByteArray());
            org.objectweb.asm.ClassWriter writer=new org.objectweb.asm.ClassWriter(0);
            reader.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9,writer) {
                @Override public org.objectweb.asm.MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions) {
                    org.objectweb.asm.MethodVisitor mv=super.visitMethod(access,name,desc,signature,exceptions);
                    if(name.equals("foreignMerged")||name.equals("ownWrapper")) {
                        org.objectweb.asm.AnnotationVisitor annotation=mv.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;",true);
                        annotation.visit("mixin",name.equals("ownWrapper")?BASE+"init.mixins.OcclusionGuiMixin":"example.mixin.Foreign");
                        annotation.visit("priority",1000);annotation.visitEnd();
                    }
                    return mv;
                }
            },0);
            bytes.put(n,writer.toByteArray());
        });
        return bytes;
    }
    private static final class Source extends SimpleJavaFileObject {
        final String text;Source(String name,String text){super(URI.create("string:///"+name.replace('.','/')+Kind.SOURCE.extension),Kind.SOURCE);this.text=text;}
        @Override public CharSequence getCharContent(boolean ignore){return text;}
    }
    private static final class Bytes extends SimpleJavaFileObject {
        final ByteArrayOutputStream out=new ByteArrayOutputStream();Bytes(String name,Kind kind){super(URI.create("memory:///"+name.replace('.','/')+kind.extension),kind);}
        @Override public OutputStream openOutputStream(){return out;}
    }
    private static final class Loader extends ClassLoader {
        final Map<String,byte[]> fixtures;
        Loader(Map<String,byte[]> fixtures){super(OcclusionRegression.class.getClassLoader());this.fixtures=fixtures;}
        @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException {
            boolean fogEvent = name.equals("net.minecraftforge.client.event.ViewportEvent$ComputeFogColor")
                    || name.equals("net.minecraftforge.client.event.ViewportEvent$RenderFog");
            boolean policy = name.equals(BASE+"ward.client.OcclusionPolicy") || name.startsWith(BASE+"ward.client.OcclusionPolicy$");
            if (!fixtures.containsKey(name) && !name.startsWith(WARD) && !policy && !fogEvent
                    && !name.equals(BASE+"init.mixins.OcclusionBufferMixin")) return super.loadClass(name,resolve);
            synchronized(getClassLoadingLock(name)) {
                Class<?> c=findLoadedClass(name);
                if(c==null) {
                    byte[] bytes=fixtures.get(name);
                    Path classes = fogEvent ? ROOT.resolve(".tmp/occlusion-mixin-audit/mojmap") : GUARD_CLASSES;
                    if(bytes==null)try{bytes=Files.readAllBytes(classes.resolve(name.replace('.','/')+".class"));}catch(IOException e){throw new ClassNotFoundException(name,e);}
                    try {
                        String location=name.contains("Spoof")||name.startsWith("example.")?"file:/fixture-addon.jar":name.startsWith("net.minecraftforge.")?"file:/fixture-forge.jar":"file:/fixture-game.jar";
                        c=defineClass(name,bytes,0,bytes.length,new ProtectionDomain(new CodeSource(new URL(location),(Certificate[])null),null,this,null));
                    }catch(Exception e){throw new ClassNotFoundException(name,e);}
                }
                if(resolve)resolveClass(c);return c;
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (!BASELINE) policyTests();
        loader=new Loader(fixtures());
        if(!GLFW.glfwInit())throw new AssertionError("GLFW initialization");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE,GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR,3);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR,3);
        long window=GLFW.glfwCreateWindow(64,64,"occlusion-offscreen-audit",0,0);
        if(window==0)throw new AssertionError("hidden GL context");
        try {
            GLFW.glfwMakeContextCurrent(window);GL.createCapabilities();
            System.out.println("OPENGL="+GL11.glGetString(GL11.GL_VERSION));
            integrationTests();residualTests();directTests();
            if (!BASELINE) fogTests();
        } finally {GLFW.glfwDestroyWindow(window);GLFW.glfwTerminate();}
        System.out.println("PASS occlusion regression: "+checks+" assertions; game services are fixtures, not a live modpack");
    }
}
