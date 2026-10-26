package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.ErasureWard;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Client half of Buer's custom purge packet handler. Must remain in the client-only mixin list. */
@Pseudo
@Mixin(targets = "com.luoyanyuchen.buer.coremod.KillRestoreTracker", remap = false)
public abstract class InfinityBuerClientMixin {

    @Inject(method = "forceRemoveClientEntity", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockBuerClientPurge(ClientLevel level, int entityId, CallbackInfo ci) {
        if (level == null) {
            return;
        }
        Entity target = level.getEntity(entityId);
        if (target instanceof LivingEntity living && ErasureWard.isProtectedForAttack(living)) {
            ErasureWard.shouldBlockAttack(living, "buer.client-force-remove");
            ci.cancel();
        }
    }
}
