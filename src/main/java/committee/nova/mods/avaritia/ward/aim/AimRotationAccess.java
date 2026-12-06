package committee.nova.mods.avaritia.ward.aim;

/** Implemented by the Entity mixin; direct restoration never re-enters guarded setters. */
public interface AimRotationAccess {
    void avaritia$restoreAim(float yaw, float pitch, float yawOld, float pitchOld);
}
