package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.ErasureWard;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Erasure L3 source gate: stop PersistentEntitySectionManager from removing the real entity.
 *
 * <p>The callback parameter is only RemovalReason. Forge 1.20.1 adds a direct {@code realEntity}
 * field to this bridge; the wheel mod uses that field for the same reason. This is the point More's
 * {@code levelCallback.onRemove(DISCARDED)} calls to unregister the entity from the world index.</p>
 */
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback", remap = false)
public abstract class InfinityEntityStorageMixin {

    @Shadow(remap = false)
    @Final
    private Entity realEntity;

    @Inject(method = "m_142472_", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void avaritia$wardStorageRemove(Entity.RemovalReason reason, CallbackInfo ci) {
        if (ErasureWard.shouldWardStorageRemoval(this.realEntity, reason)) {
            ci.cancel();
        }
    }
}
