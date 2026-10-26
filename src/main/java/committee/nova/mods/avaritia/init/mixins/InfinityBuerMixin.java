package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.ErasureWard;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Verified Buer 1.0.1 removal fallbacks; all decisions/state repair live in ErasureWard. */
@Pseudo
@Mixin(targets = "com.luoyanyuchen.buer.coremod.KillRestoreTracker", remap = false)
public abstract class InfinityBuerMixin {

    @Inject(method = "hardKill", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockHardKill(LivingEntity target, DamageSource source, CallbackInfo ci) {
        if (ErasureWard.shouldBlockBuerRemoval(target)) {
            ci.cancel();
        }
    }

    @Inject(method = "killRestoredDie", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockKillRestoredDie(LivingEntity target, CallbackInfo ci) {
        if (ErasureWard.shouldBlockBuerRemoval(target)) {
            ci.cancel();
        }
    }

    @Inject(method = "add", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockRegister(LivingEntity target, CallbackInfo ci) {
        if (ErasureWard.shouldBlockBuerRemoval(target)) {
            ci.cancel();
        }
    }

    @Inject(method = "forceRemoveEntity", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockForceRemove(Entity target, Entity.RemovalReason reason,
                                                   CallbackInfoReturnable<Boolean> cir) {
        if (ErasureWard.shouldWardRemoval(target, reason, "buer.forceRemove")) {
            // hardKill0 only calls superRemove when forceRemoveEntity returns false.
            cir.setReturnValue(Boolean.TRUE);
        }
    }

    @Inject(method = "broadcastForceRemove", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockClientPurge(Entity target, CallbackInfo ci) {
        if (ErasureWard.shouldBlockBuerRemoval(target)) {
            ci.cancel();
        }
    }
}
