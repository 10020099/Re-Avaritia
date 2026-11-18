package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.HealthWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Save-side health hygiene for protected living entities.
 *
 * <p>A runtime transformer can bypass the public setter and place a lethal float
 * directly into the synced health item. Read-side authority keeps gameplay alive, but
 * without this pass that raw value would still be serialized as the entity's
 * {@code Health} tag. The physical stored value is repaired every tick; this mixin is
 * the final generic backstop that guarantees a protected entity cannot persist a
 * lethal or non-finite externally written health value.</p>
 */
@Mixin(Entity.class)
public abstract class InfinityEntitySaveHealthMixin {

    @Inject(method = "saveWithoutId", at = @At("RETURN"))
    private void avaritia$sanitizeSavedHealth(CompoundTag tag, CallbackInfoReturnable<CompoundTag> cir) {
        if (!InfinityWard.NBT_WARD || !InfinityWard.HEALTH_AUTHORITY) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (!(self instanceof LivingEntity living) || !InfinityWard.isProtected(living)) {
            return;
        }

        float authority = HealthWard.shadowOf(living);
        if (!(authority > 0.0F)) {
            authority = HealthWard.lastKnown(living);
        }
        if (!(authority > 0.0F)) {
            authority = living.getMaxHealth();
        }
        if (!(authority > 0.0F) || !Float.isFinite(authority)) {
            return;
        }

        if (tag.contains("Health")) {
            float written = tag.getFloat("Health");
            if (!Float.isFinite(written) || written < authority - 1.0E-3F) {
                tag.putFloat("Health", authority);
            }
        }
        if (tag.contains("DeathTime") && tag.getInt("DeathTime") != 0) {
            tag.putShort("DeathTime", (short) 0);
        }
        if (tag.contains("dead") && tag.getBoolean("dead")) {
            tag.putBoolean("dead", false);
        }
    }
}
