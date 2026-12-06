package committee.nova.mods.avaritia.ward.aim;

import committee.nova.mods.avaritia.init.mixins.CameraRotationInvoker;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SpyglassItem;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.ViewportEvent;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Advanced view guard: camera state is independently recorded after vanilla camera geometry. */
public final class AimCameraWard {
    private static final Map<Camera, CameraState> CAMERAS = new WeakHashMap<>();
    private static final Map<Camera, float[]> VIEWPORT_PERMITS = new WeakHashMap<>();
    private static final Set<Camera> APPLIED_VIEWPORT = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<Player, Boolean> FOV_MODIFIER_PERMITS = new WeakHashMap<>();
    private static final ThreadLocal<Camera> FRAME_FOV_PERMIT = new ThreadLocal<>();

    private AimCameraWard() { }

    private static final class CameraState {
        final Entity observer;
        final Object level;
        final boolean detached;
        final float partialTick;
        final Vec3 position;
        final float yaw, pitch;

        CameraState(Camera camera, Entity observer, boolean detached, float partialTick) {
            this.observer = observer;
            this.level = observer.level();
            this.detached = detached;
            this.partialTick = partialTick;
            this.position = camera.getPosition();
            this.yaw = camera.getYRot();
            this.pitch = camera.getXRot();
        }
    }

    public static boolean active(Player player) {
        Minecraft mc = Minecraft.getInstance();
        return AimWard.AIM_CAMERA && player != null && player == mc.player
                && !player.isDeadOrDying() && !player.isSleeping() && !player.isPassenger()
                && AimWard.isProtectedPlayer(player) && mc.screen == null && mc.getOverlay() == null
                && mc.level != null;
    }

    public static void clearAll() {
        synchronized (CAMERAS) {
            CAMERAS.clear();
            VIEWPORT_PERMITS.clear();
            APPLIED_VIEWPORT.clear();
            FOV_MODIFIER_PERMITS.clear();
        }
        FRAME_FOV_PERMIT.remove();
    }

    /** Camera.setup applies vanilla interpolation, perspective mirroring and third-person collision first. */
    public static void correct(Camera camera, Entity entity, BlockGetter level, boolean detached,
                               boolean thirdPerson, float partialTick) {
        synchronized (CAMERAS) {
            VIEWPORT_PERMITS.remove(camera);
            APPLIED_VIEWPORT.remove(camera);
            if (!(entity instanceof Player player) || !active(player)) {
                CAMERAS.remove(camera);
                return;
            }
            CAMERAS.put(camera, new CameraState(camera, entity, detached, partialTick));
        }
    }

    private static CameraState state(Camera camera) {
        synchronized (CAMERAS) { return CAMERAS.get(camera); }
    }

    public static boolean allowCameraWrite(Camera camera) {
        Entity observer = camera.getEntity();
        return !(observer instanceof Player player) || !active(player)
                || AimSourceWard.cameraWriteAllowed(camera);
    }

    /** Forge's event constructor initializes vanilla values before the event is posted. */
    public static void beginViewport(ViewportEvent.ComputeCameraAngles event) {
        Camera camera = event.getCamera();
        if (camera == null) return;
        synchronized (CAMERAS) { VIEWPORT_PERMITS.remove(camera); }
    }

    public static boolean allowViewportMutation(ViewportEvent.ComputeCameraAngles event) {
        Camera camera = event.getCamera();
        Entity observer = camera == null ? null : camera.getEntity();
        return !(observer instanceof Player player) || !active(player)
                || AimSourceWard.permittedCurrent("camera");
    }

    /** Called only from a permitted event setter's TAIL; the allowance cannot leak to later callbacks. */
    public static void acceptViewportSetter(ViewportEvent.ComputeCameraAngles event, int axis, float value) {
        if (!allowViewportMutation(event)) return;
        Camera camera = event.getCamera();
        CameraState vanilla = camera == null ? null : state(camera);
        if (vanilla == null) return;
        synchronized (CAMERAS) {
            float[] angles = VIEWPORT_PERMITS.computeIfAbsent(camera,
                    ignored -> new float[]{vanilla.yaw, vanilla.pitch, 0.0F});
            angles[axis] = value;
        }
    }

    public static float viewportAngle(ViewportEvent.ComputeCameraAngles event, int axis, float current) {
        Camera camera = event.getCamera();
        Entity observer = camera == null ? null : camera.getEntity();
        if (!(observer instanceof Player player) || !active(player)) return current;
        CameraState vanilla = state(camera);
        if (vanilla == null || vanilla.observer != observer || vanilla.level != observer.level()) return current;
        synchronized (CAMERAS) {
            float[] allowed = VIEWPORT_PERMITS.get(camera);
            if (allowed != null) return allowed[axis];
        }
        return axis == 0 ? vanilla.yaw : axis == 1 ? vanilla.pitch : 0.0F;
    }

    public static boolean allowRotation(Camera camera, float yaw, float pitch) {
        Entity observer = camera.getEntity();
        if (!(observer instanceof Player player) || !active(player)) return true;
        CameraState vanilla = state(camera);
        if (vanilla == null || vanilla.observer != observer || vanilla.level != observer.level()) return false;
        if (close(yaw, vanilla.yaw) && close(pitch, vanilla.pitch)) return true;
        synchronized (CAMERAS) {
            float[] allowed = VIEWPORT_PERMITS.get(camera);
            if (allowed != null && close(yaw, allowed[0]) && close(pitch, allowed[1])) {
                VIEWPORT_PERMITS.remove(camera);
                APPLIED_VIEWPORT.add(camera);
                return true;
            }
        }
        return AimSourceWard.permittedCurrent("camera");
    }

    /** A configured camera producer may set position/rotation through the actual camera API. */
    public static void acceptedCameraWrite(Camera camera) {
        if (!AimSourceWard.permittedCurrent("camera")) return;
        Entity observer = camera.getEntity();
        if (!(observer instanceof Player player) || !active(player)) return;
        CameraState old = state(camera);
        if (old == null || old.observer != observer || old.level != observer.level()) return;
        synchronized (CAMERAS) { CAMERAS.put(camera, new CameraState(camera, observer, old.detached, old.partialTick)); }
    }

    private static void apply(Camera camera, CameraState accepted, boolean restoreRotation) {
        if (accepted == null || accepted.observer != camera.getEntity() || accepted.level != accepted.observer.level()) return;
        CameraRotationInvoker invoker = (CameraRotationInvoker) camera;
        AimSourceWard.cameraWrite(camera, () -> {
            if (restoreRotation) invoker.avaritia$setRotation(accepted.yaw, accepted.pitch);
            invoker.avaritia$setPosition(accepted.position);
        });
    }

    /** Final repair runs after Forge's camera event, immediately before world rendering. */
    public static void restore(Camera camera) {
        Entity observer = camera.getEntity();
        if (!(observer instanceof Player player) || !active(player)) return;
        CameraState expected = state(camera);
        if (expected == null || expected.observer != observer || expected.level != observer.level()) return;
        boolean keepAllowedViewportRotation;
        synchronized (CAMERAS) { keepAllowedViewportRotation = APPLIED_VIEWPORT.remove(camera); }
        boolean rotationMatches = close(camera.getYRot(), expected.yaw) && close(camera.getXRot(), expected.pitch);
        boolean positionMatches = camera.getPosition().distanceToSqr(expected.position) < 1.0E-8;
        if ((!rotationMatches || !positionMatches) && !keepAllowedViewportRotation) {
            apply(camera, expected, true);
        } else if (!positionMatches) {
            apply(camera, expected, false);
        }
    }

    public static void migrated(Player player) {
        if (player == null) return;
        synchronized (CAMERAS) {
            CAMERAS.entrySet().removeIf(entry -> entry.getValue().observer == player);
            VIEWPORT_PERMITS.keySet().removeIf(camera -> camera.getEntity() == player);
            APPLIED_VIEWPORT.removeIf(camera -> camera.getEntity() == player);
        }
        AimSourceWard.sync(player, player.getYRot(), player.getXRot());
    }

    public static boolean allowViewportMutation(Camera camera) {
        Entity observer = camera == null ? null : camera.getEntity();
        return !(observer instanceof Player player) || !active(player)
                || AimSourceWard.isViewportAnglesInitialization()
                || AimSourceWard.permittedCurrent("camera");
    }

    private static boolean intentionalItemFov(Player player) {
        if (!player.isUsingItem()) return false;
        Item item = player.getUseItem().getItem();
        return item instanceof BowItem || item instanceof CrossbowItem || item instanceof SpyglassItem;
    }

    /** New Forge viewport/FOV mutation guards belong to the advanced switch only. */
    private static boolean fovProtected(Player player) {
        return AimWard.AIM_CAMERA && player instanceof LocalPlayer
                && !player.isDeadOrDying() && AimWard.isProtectedPlayer(player);
    }

    public static boolean allowFovMutation(Player player) {
        return !fovProtected(player) || intentionalItemFov(player)
                || AimSourceWard.isFovModifierInitialization()
                || AimSourceWard.permittedCurrent("fov");
    }

    public static boolean allowViewportFovMutation(Camera camera) {
        Entity observer = camera == null ? null : camera.getEntity();
        return !(observer instanceof Player player) || !fovProtected(player) || intentionalItemFov(player)
                || AimSourceWard.isViewportFovInitialization()
                || AimSourceWard.permittedCurrent("fov");
    }

    public static void acceptedFovModifier(Player player) {
        if (fovProtected(player) && !intentionalItemFov(player) && AimSourceWard.permittedCurrent("fov")) {
            synchronized (CAMERAS) { FOV_MODIFIER_PERMITS.put(player, Boolean.TRUE); }
        }
    }

    public static void beginFov(Camera camera) { FRAME_FOV_PERMIT.remove(); }

    public static void allowViewportFov(Camera camera) {
        Entity observer = camera == null ? null : camera.getEntity();
        if (observer instanceof Player player && fovProtected(player) && AimSourceWard.permittedCurrent("fov")) {
            FRAME_FOV_PERMIT.set(camera);
        }
    }

    public static boolean allowObserverChange(Entity next) {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (!active(player) || player.isSpectator() || next == player || next == mc.getCameraEntity()) return true;
        return AimSourceWard.trustedObserverSync() || AimSourceWard.permittedCurrent("observer");
    }

    public static boolean blockViewport(ViewportEvent event) {
        return event != null && event.getCamera() != null && !allowViewportMutation(event.getCamera());
    }

    public static boolean shouldSuppressScreenShake(Player player) {
        return AimWard.AIM && player != null && !player.isDeadOrDying() && AimWard.isProtectedPlayer(player);
    }

    /** Advanced mode additionally suppresses shake even when the basic ward is disabled. */
    public static boolean shouldSuppressAdvancedScreenShake(Player player) {
        return AimWard.AIM_CAMERA && player != null && !player.isDeadOrDying()
                && AimWard.isProtectedPlayer(player);
    }

    public static Double clampFov(Minecraft minecraft, Camera camera, double fov) {
        // Preserve the basic ward's original extreme-FOV clamp when advanced camera mode is off.
        if (AimWard.AIM && !AimWard.AIM_CAMERA && minecraft != null && minecraft.player != null
                && !minecraft.player.isDeadOrDying() && AimWard.isProtectedPlayer(minecraft.player)) {
            int base = minecraft.options.fov().get();
            if (base > 0 && (fov < base * 0.5D || fov > base * 1.5D)) return (double) base;
        }
        if (!fovProtected(minecraft == null ? null : minecraft.player) || camera == null
                || camera.getEntity() != minecraft.player || intentionalItemFov(minecraft.player)) return null;
        boolean permittedFrame = FRAME_FOV_PERMIT.get() == camera;
        FRAME_FOV_PERMIT.remove();
        synchronized (CAMERAS) {
            if (FOV_MODIFIER_PERMITS.remove(minecraft.player) != null) permittedFrame = true;
        }
        if (permittedFrame) return null;
        int base = minecraft.options.fov().get();
        if (base <= 0 || fov >= base * 0.5D && fov <= base * 1.5D) return null;
        return (double) base;
    }

    private static boolean close(float a, float b) { return Math.abs(Mth.wrapDegrees(a - b)) < 0.01F; }
}
