package committee.nova.mods.avaritia.ward.aim;

import committee.nova.mods.avaritia.init.config.ModConfig;
import committee.nova.mods.avaritia.ward.hold.HoldWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Common-side rotation entry policy. Both switches reject the first external write. */
public final class AimWard {
    private AimWard() { }

    private static boolean flag(String key, boolean fallback) {
        String value = System.getProperty("avaritia.ward." + key);
        if (value != null) return Boolean.parseBoolean(value.trim());
        Boolean configured = ModConfig.wardSwitch(key);
        return configured == null ? fallback : configured;
    }

    public static boolean AIM = flag("aim", true);
    public static boolean AIM_CAMERA = flag("aim_camera", false);

    public static void refresh() {
        AIM = flag("aim", true);
        AIM_CAMERA = flag("aim_camera", false);
        TRACKERS.clear();
        AimSourceWard.clearAll();
        AimCameraWard.clearAll();
    }

    public static boolean isProtectedPlayer(Player player) {
        if (player == null) return false;
        try {
            if (player.getInventory() == null) return false;
            for (int slot = 0; slot < 4; slot++) {
                if (!HoldWard.isProtectedStack(player.getInventory().armor.get(slot))) return false;
            }
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }

    /** Advanced client rotation target only. Basic server locking uses the historical fingerprint below. */
    public static boolean protectedRotation(Entity entity) {
        if (!AIM_CAMERA || !(entity instanceof Player player) || entity.level() == null
                || player.isDeadOrDying() || !isProtectedPlayer(player)) return false;
        if (player.isSleeping() || player.isPassenger()) return false;
        return !entity.level().isClientSide() || AimSourceWard.isLocalClientPlayer(player);
    }

    /** Preserve the basic ward's original server-side repeated-angle fingerprint. */
    private static final float SAME_EPS = 0.05F;
    private static final int LOCK_THRESHOLD = 3;
    private static final class Tracker {
        float yaw = Float.NaN;
        int yawCount;
        float pitch = Float.NaN;
        int pitchCount;
    }
    private static final Map<UUID, Tracker> TRACKERS = new ConcurrentHashMap<>();
    private static volatile boolean reportedOnce;
    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("Avaritia/Aim");

    private static boolean trackSame(Tracker tracker, float value, boolean yaw) {
        if (yaw) {
            if (!Float.isNaN(tracker.yaw) && Math.abs(tracker.yaw - value) <= SAME_EPS) {
                tracker.yawCount++;
                return tracker.yawCount >= LOCK_THRESHOLD;
            }
            tracker.yaw = value;
            tracker.yawCount = 1;
            return false;
        }
        if (!Float.isNaN(tracker.pitch) && Math.abs(tracker.pitch - value) <= SAME_EPS) {
            tracker.pitchCount++;
            return tracker.pitchCount >= LOCK_THRESHOLD;
        }
        tracker.pitch = value;
        tracker.pitchCount = 1;
        return false;
    }

    /** Basic ward's original repeated-angle fingerprint; client writes use the source gate. */
    public static boolean shouldBlockRotation(Entity entity, float value, boolean yaw) {
        if (!AIM || !(entity instanceof Player player) || !isProtectedPlayer(player)) return false;
        if (player.isSleeping() || player.isDeadOrDying() || player.isPassenger()) return false;
        if (entity.level() == null || entity.level().isClientSide()) return false;
        if (!trackSame(TRACKERS.computeIfAbsent(player.getUUID(), ignored -> new Tracker()), value, yaw)) return false;
        if (!reportedOnce) {
            reportedOnce = true;
            LOGGER.info("[avaritia] 防视角锁定已触发：连续写同一朝向被判定为锁定，已拒绝。");
        }
        return true;
    }
}
