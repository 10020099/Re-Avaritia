package committee.nova.mods.avaritia.ward.aim;

import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.lang.reflect.Method;
import java.security.CodeSource;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/** Per-call provenance and an independent local-player rotation ledger. No per-tick trust windows. */
public final class AimSourceWard {
    private static final String SELF = AimSourceWard.class.getPackageName() + ".";
    private static final String MIXINS = "committee.nova.mods.avaritia.init.mixins.";
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final Set<String> ENTITY_BRIDGES = Set.of("setYRot", "m_146922_", "setXRot", "m_146926_",
            "setRot", "m_19915_", "turn", "m_19884_", "lookAt", "m_7618_", "moveTo", "m_7678_",
            "absMoveTo", "m_19890_");
    private static final Map<Entity, State> STATES = new WeakHashMap<>();
    private static final ThreadLocal<Object> CAMERA_WRITE = new ThreadLocal<>();
    private static final ThreadLocal<Deque<Entity>> ROTATION_WRITE = new ThreadLocal<>();
    private static final ClassValue<Boolean> GAME = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            boolean forge = type.getName().startsWith("net.minecraftforge.client.event.");
            if (!forge && !type.getName().startsWith("net.minecraft.")) return false;
            try {
                Class<?> anchor = forge ? net.minecraftforge.common.MinecraftForge.class : Entity.class;
                CodeSource source = type.getProtectionDomain().getCodeSource();
                return source != null && source.equals(anchor.getProtectionDomain().getCodeSource())
                        && type.getClassLoader() == anchor.getClassLoader();
            } catch (SecurityException denied) { return false; }
        }
    };

    private AimSourceWard() { }
    private record Source(String key, String owner, String method, boolean game, boolean internal) { }

    private static boolean ownMerged(StackWalker.StackFrame frame) {
        try {
            Method method = frame.getDeclaringClass().getDeclaredMethod(frame.getMethodName(), frame.getMethodType().parameterArray());
            MixinMerged merged = method.getAnnotation(MixinMerged.class);
            return merged != null && merged.mixin().startsWith(MIXINS);
        } catch (ReflectiveOperationException | LinkageError | SecurityException absent) { return false; }
    }

    private static boolean engine(StackWalker.StackFrame frame) {
        if (!GAME.get(frame.getDeclaringClass())) return false;
        try {
            if (frame.getMethodName().equals("<init>")) return true;
            Method method = frame.getDeclaringClass().getDeclaredMethod(frame.getMethodName(), frame.getMethodType().parameterArray());
            return method.getAnnotation(MixinMerged.class) == null;
        } catch (ReflectiveOperationException | LinkageError | SecurityException absent) { return false; }
    }

    private static Source source() {
        return WALKER.walk(frames -> frames.limit(64).filter(frame -> {
            String owner = frame.getClassName(), name = frame.getMethodName();
            if (owner.startsWith(SELF) || owner.startsWith(MIXINS) || owner.startsWith("java.")
                    || owner.startsWith("jdk.") || owner.startsWith("sun.") || owner.startsWith("org.spongepowered.")
                    || owner.startsWith("com.llamalad7.")) return false;
            if (ownMerged(frame)) return false;
            if (owner.startsWith("net.minecraftforge.client.event.")) return false;
            if (owner.equals("net.minecraft.client.Minecraft")
                    && Set.of("setCameraEntity", "m_91118_").contains(name)) return false;
            if (!engine(frame)) return true;
            if ((owner.equals("net.minecraft.world.entity.Entity") || owner.equals("net.minecraft.server.level.ServerPlayer"))
                    && ENTITY_BRIDGES.contains(name)) return false;
            if (owner.equals("net.minecraft.client.Camera") && !name.equals("setup") && !name.equals("m_90575_")) return false;
            return true;
        }).findFirst().map(frame -> new Source(frame.getClassName() + "#" + frame.getMethodName(),
                frame.getClassName(), frame.getMethodName(), engine(frame), false))
                .orElse(new Source("unknown", "", "", false, false)));
    }

    private static boolean named(Source source, String owner, String... names) {
        return source.game && source.owner.equals(owner) && List.of(names).contains(source.method);
    }

    public static boolean allowed(String capability, String value) {
        try {
            for (String rule : ModConfig.wardAimAllow.get()) {
                int split = rule.indexOf(':');
                if (split > 0 && rule.substring(0, split).equals(capability) && glob(rule.substring(split + 1), value)) return true;
            }
        } catch (IllegalStateException notLoaded) { }
        return false;
    }

    private static boolean glob(String pattern, String value) {
        int p = 0, v = 0, star = -1, retry = 0;
        while (v < value.length()) {
            if (p < pattern.length() && pattern.charAt(p) == value.charAt(v)) { p++; v++; }
            else if (p < pattern.length() && pattern.charAt(p) == '*') { star = p++; retry = v; }
            else if (star >= 0) { p = star + 1; v = ++retry; }
            else return false;
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
    }

    private static boolean permitted(Source origin, String capability) { return allowed(capability, origin.key); }

    public static boolean permittedCurrent(String capability) {
        return permitted(source(), capability);
    }

    private static boolean eventConstructor(String eventClass, String... setters) {
        return WALKER.walk(frames -> {
            boolean sawSetter = false;
            var iterator = frames.iterator();
            while (iterator.hasNext()) {
                StackWalker.StackFrame frame = iterator.next();
                String owner = frame.getClassName(), method = frame.getMethodName();
                if (owner.startsWith("committee.nova.mods.avaritia.ward.aim.") || owner.startsWith(MIXINS)
                        || owner.startsWith("java.") || owner.startsWith("jdk.")
                        || owner.startsWith("org.spongepowered.") || owner.startsWith("com.llamalad7.")) continue;
                if (owner.equals(eventClass) && List.of(setters).contains(method)) { sawSetter = true; continue; }
                if (sawSetter && owner.equals(eventClass) && method.equals("<init>")) return true;
                return false;
            }
            return false;
        });
    }

    public static boolean isFovModifierInitialization() {
        return eventConstructor("net.minecraftforge.client.event.ComputeFovModifierEvent", "setNewFovModifier");
    }

    public static boolean isViewportAnglesInitialization() {
        return eventConstructor("net.minecraftforge.client.event.ViewportEvent$ComputeCameraAngles", "setYaw", "setPitch", "setRoll");
    }

    public static boolean isViewportFovInitialization() {
        return eventConstructor("net.minecraftforge.client.event.ViewportEvent$ComputeFov", "setFOV");
    }

    private static boolean teleportSource(Source origin) {
        if (origin.game && origin.owner.startsWith("net.minecraft.server.commands.")) return true;
        return named(origin, "net.minecraft.server.level.ServerPlayer", "teleportTo", "m_8999_", "m_264318_", "m_6021_",
                "restoreFrom", "m_9015_", "changeDimension", "m_5489_", "startRiding", "m_7998_",
                "startSleeping", "m_5802_", "stopSleepInBed", "m_6145_", "stopSleeping", "m_5796_")
                || named(origin, "net.minecraft.server.network.ServerGamePacketListenerImpl", "teleport", "m_9774_", "m_9780_")
                || named(origin, "net.minecraft.world.entity.Entity", "teleportTo", "m_264318_", "changeDimension", "m_5489_", "startRiding", "m_7998_", "recreateFromPacket", "m_141965_")
                || origin.game && origin.owner.startsWith("net.minecraft.world.entity.vehicle.")
                && Set.of("clampRotation", "m_38321_", "positionRider", "m_19956_", "onPassengerTurned", "m_7340_").contains(origin.method);
    }

    public static boolean trustedRotation() {
        Source origin = source();
        if (permitted(origin, "rotation")) return true;
        if (named(origin, "net.minecraft.client.MouseHandler", "turnPlayer", "m_91523_")) return true;
        if (named(origin, "net.minecraft.client.player.LocalPlayer", "turn", "m_19884_")
                && WALKER.walk(frames -> frames.anyMatch(frame -> frame.getClassName().equals("net.minecraft.client.MouseHandler")
                && List.of("turnPlayer", "m_91523_").contains(frame.getMethodName())))) return true;
        if (named(origin, "net.minecraft.client.multiplayer.ClientPacketListener", "handleLogin", "m_5998_",
                "handleRespawn", "m_7992_", "handleSetEntityPassengersPacket", "m_6403_")) return true;
        if (named(origin, "net.minecraft.server.network.ServerGamePacketListenerImpl", "handleMovePlayer", "m_7185_")) return true;
        if (teleportSource(origin)) return true;
        return origin.game && origin.owner.startsWith("net.minecraft.world.entity.")
                && Set.of("stopSleepInBed", "m_6145_", "stopSleeping", "m_5796_").contains(origin.method);
    }

    private static boolean vanillaCameraSetupCall() {
        return WALKER.walk(frames -> {
            boolean[] sawSetup = {false};
            var iterator = frames.iterator();
            while (iterator.hasNext()) {
                StackWalker.StackFrame frame = iterator.next();
                String owner = frame.getClassName(), method = frame.getMethodName();
                if (!sawSetup[0]) {
                    if (owner.equals("net.minecraft.client.Camera") && Set.of("setup", "m_90575_").contains(method)) sawSetup[0] = true;
                    continue;
                }
                if (owner.startsWith(SELF) || owner.startsWith(MIXINS) || owner.startsWith("java.")
                        || owner.startsWith("org.spongepowered.") || owner.startsWith("com.llamalad7.")) continue;
                return engine(frame) && owner.equals("net.minecraft.client.renderer.GameRenderer")
                        && Set.of("renderLevel", "m_109089_").contains(method);
            }
            return false;
        });
    }

    public static boolean trustedCamera() {
        Source origin = source();
        return CAMERA_WRITE.get() != null || vanillaCameraSetupCall() || permitted(origin, "camera");
    }

    public static boolean cameraWriteAllowed(Object camera) {
        return CAMERA_WRITE.get() == camera || trustedCamera();
    }

    public static void cameraWrite(Object camera, Runnable operation) {
        Object previous = CAMERA_WRITE.get();
        CAMERA_WRITE.set(camera);
        try { operation.run(); }
        finally { if (previous == null) CAMERA_WRITE.remove(); else CAMERA_WRITE.set(previous); }
    }

    public static boolean rotationAllowed(Entity entity) {
        Deque<Entity> stack = ROTATION_WRITE.get();
        return stack != null && !stack.isEmpty() && stack.peek() == entity || trustedRotation();
    }

    public static boolean trustedObserverSync() {
        Source origin = source();
        return named(origin, "net.minecraft.client.multiplayer.ClientPacketListener", "handleSetCamera", "m_6447_");
    }

    // Ordinary aim ward keeps its original client source gate; advanced camera behavior is separate.
    private static final Set<String> BASIC_TRUSTED_FRAMES = Set.of(
            "m_91523_", "m_19884_", "m_19915_", "m_19890_", "m_7678_", "m_5682_",
            "m_5998_", "m_6403_", "m_7410_", "m_7992_",
            "turnPlayer", "turn", "setRot", "absMoveTo", "moveTo",
            "handleMovePlayer", "handleLogin", "handleSetEntityPassengersPacket", "handleMoveVehicle", "handleRespawn");
    private static final Map<UUID, Boolean> BASIC_DECIDED = new ConcurrentHashMap<>();
    private static volatile long basicDecidedTick = -1;

    private static boolean basicTrustedSource() {
        try {
            return StackWalker.getInstance().walk(stream -> stream.limit(12)
                    .anyMatch(frame -> BASIC_TRUSTED_FRAMES.contains(frame.getMethodName())));
        } catch (Throwable unavailable) {
            return true;
        }
    }

    /** Original basic-ward client source gate; kept independent from the advanced ledger. */
    public static boolean shouldBlockClientRotation(Entity entity, boolean yaw, long gameTime) {
        if (!AimWard.AIM || !(entity instanceof Player player) || !AimWard.isProtectedPlayer(player)
                || player.isSleeping() || player.isDeadOrDying() || player.isPassenger()) return false;
        if (gameTime != basicDecidedTick) {
            basicDecidedTick = gameTime;
            BASIC_DECIDED.clear();
        }
        UUID id = player.getUUID();
        Boolean trusted = BASIC_DECIDED.get(id);
        if (trusted == null) {
            trusted = basicTrustedSource();
            BASIC_DECIDED.put(id, trusted);
        }
        return !trusted;
    }

    /** Advanced-only rotation writes use instantaneous provenance, never the basic per-tick latch. */
    public static boolean shouldBlockAdvancedClientRotation(Entity entity) {
        return AimWard.AIM_CAMERA && AimWard.protectedRotation(entity) && !trustedRotation();
    }

    public static boolean blockLookAt(Entity entity) {
        if (!AimWard.protectedRotation(entity)) return false;
        Source origin = source();
        return !permitted(origin, "rotation") && !teleportSource(origin);
    }

    public static boolean isLocalClientPlayer(Player player) {
        if (player == null || player.level() == null || !player.level().isClientSide()) return false;
        try {
            ClassLoader loader = player.getClass().getClassLoader();
            Class<?> minecraft = Class.forName("net.minecraft.client.Minecraft", false, loader);
            java.lang.reflect.Method accessor = null;
            for (java.lang.reflect.Method candidate : minecraft.getMethods()) {
                if (java.lang.reflect.Modifier.isStatic(candidate.getModifiers())
                        && candidate.getParameterCount() == 0 && candidate.getReturnType() == minecraft
                        && (candidate.getName().equals("getInstance") || candidate.getName().equals("m_91087_"))) {
                    accessor = candidate;
                    break;
                }
            }
            if (accessor == null) return false;
            Object instance = accessor.invoke(null);
            for (java.lang.reflect.Field field : minecraft.getFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())
                        && field.getType().isAssignableFrom(player.getClass()) && field.get(instance) == player) return true;
            }
            return false;
        } catch (ReflectiveOperationException | LinkageError | SecurityException unavailable) { return false; }
    }

    private static boolean ledger(Entity entity) {
        return AimWard.AIM_CAMERA && entity instanceof Player player && isLocalClientPlayer(player)
                && !player.isDeadOrDying() && AimWard.isProtectedPlayer(player);
    }

    private static final class State {
        final Object level;
        float yaw, pitch, yawOld, pitchOld;
        State(Entity entity) {
            level = entity.level(); yaw = entity.getYRot(); pitch = entity.getXRot();
            yawOld = entity.yRotO; pitchOld = entity.xRotO;
        }
    }

    private static State state(Entity entity) {
        State state = STATES.get(entity);
        if (state == null || state.level != entity.level()) {
            state = new State(entity); STATES.put(entity, state);
        }
        return state;
    }

    public static void recordTrusted(Entity entity, float yaw, float pitch) {
        if (!ledger(entity) || !Float.isFinite(yaw) || !Float.isFinite(pitch)) return;
        State state = state(entity); state.yaw = yaw; state.pitch = pitch;
    }

    public static void accepted(Entity entity, float value, boolean yaw) {
        if (!ledger(entity) || !Float.isFinite(value) || !rotationAllowed(entity)) return;
        State state = state(entity);
        if (yaw) state.yaw = value; else state.pitch = value;
    }

    public static void repair(Entity entity) {
        if (!ledger(entity)) { STATES.remove(entity); return; }
        State state = state(entity);
        if (entity instanceof AimRotationAccess access) access.avaritia$restoreAim(state.yaw, state.pitch, state.yawOld, state.pitchOld);
    }

    public static void beginTick(Entity entity) {
        if (!ledger(entity)) { STATES.remove(entity); return; }
        State state = state(entity);
        if (entity.isPassenger() || entity instanceof Player player && player.isSleeping()) {
            state.yaw = entity.getYRot(); state.pitch = entity.getXRot();
            state.yawOld = entity.yRotO; state.pitchOld = entity.xRotO;
            return;
        }
        state.yawOld = state.yaw; state.pitchOld = state.pitch;
        repair(entity);
    }

    public static void endTick(Entity entity) { repair(entity); }

    public static void resyncAfterTick(Entity entity) {
        if (!ledger(entity)) return;
        if (entity.isPassenger() || entity instanceof Player player && player.isSleeping()) sync(entity, entity.getYRot(), entity.getXRot());
    }

    public static boolean beforeTurn(Entity entity) {
        if (!AimWard.protectedRotation(entity)) return true;
        if (!trustedRotation()) return false;
        repair(entity);
        return true;
    }

    public static void afterTurn(Entity entity, double dx, double dy) {
        if (!ledger(entity)) return;
        State state = state(entity);
        state.yaw = entity.getYRot(); state.pitch = entity.getXRot();
        state.yawOld = entity.yRotO; state.pitchOld = entity.xRotO;
        repair(entity);
    }

    public static float view(Entity entity, float partial, boolean yaw, float original) {
        if (!ledger(entity) || allowed("camera", "*")) return original;
        State state = state(entity);
        return yaw ? state.yawOld + (state.yaw - state.yawOld) * partial
                : state.pitchOld + (state.pitch - state.pitchOld) * partial;
    }

    public static void sync(Entity entity, float yaw, float pitch) {
        if (!ledger(entity)) return;
        State state = state(entity); state.yaw = yaw; state.pitch = pitch; state.yawOld = yaw; state.pitchOld = pitch;
        repair(entity);
    }

    public static boolean syncPositionAllowed() {
        Source origin = source();
        return permitted(origin, "rotation")
                || named(origin, "net.minecraft.client.multiplayer.ClientPacketListener", "handleLogin", "m_5998_",
                "handleRespawn", "m_7992_", "handleSetEntityPassengersPacket", "m_6403_", "handleMovePlayer", "m_5682_")
                || named(origin, "net.minecraft.server.network.ServerGamePacketListenerImpl", "teleport", "m_9774_", "m_9780_")
                || teleportSource(origin);
    }

    public static void syncPosition(Entity entity, float yaw, float pitch) {
        if (!ledger(entity) || !syncPositionAllowed()) return;
        sync(entity, yaw, pitch);
    }

    public static void authoritativePacketRotation(Entity entity, Runnable operation) {
        Deque<Entity> stack = ROTATION_WRITE.get();
        if (stack == null) {
            stack = new ArrayDeque<>();
            ROTATION_WRITE.set(stack);
        }
        stack.push(entity);
        try {
            operation.run();
        } finally {
            stack.pop();
            if (stack.isEmpty()) ROTATION_WRITE.remove();
        }
    }

    public static void syncAuthoritativeRotation(Entity entity) {
        sync(entity, entity.getYRot(), entity.getXRot());
    }

    public static void forget(UUID id) {
        STATES.keySet().removeIf(entity -> entity.getUUID().equals(id));
        BASIC_DECIDED.remove(id);
    }
    public static void clearAll() {
        STATES.clear();
        BASIC_DECIDED.clear();
        basicDecidedTick = -1;
    }
}
