package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.ErasureWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * MoreAvaritia's entry-point fences. These are deliberately minimal target hooks: all eligibility,
 * snapshots, state restoration and logging remain in the generic ErasureWard.
 *
 * <p>2.5 right-click routes through {@code applyAoeAttack(Player,List,...)}; filtering its argument
 * prevents hurt/superAttack/killEntity from being invoked on protected wearers. Left-click / direct
 * callers are guarded at the corresponding generic endpoints.</p>
 */
@Pseudo
@Mixin(targets = "net.wzz.more_avaritia.util.InfinityUtils", remap = false)
public abstract class InfinityMoreAvaritiaMixin {

    @ModifyVariable(method = "applyAoeAttack", at = @At("HEAD"), argsOnly = true,
            index = 1, remap = false, require = 0)
    private static List<? extends Entity> avaritia$filterWarders(List<? extends Entity> targets) {
        try {
            if (targets == null || targets.isEmpty()) {
                return targets;
            }
            List<Entity> filtered = new ArrayList<>(targets.size());
            boolean changed = false;
            for (Entity target : targets) {
                if (target instanceof LivingEntity living && ErasureWard.isProtectedForAttack(target)) {
                    // Capture/mark on both logical sides because More's callbacks also execute locally;
                    // restore the client copy before omitting it from the AOE list.
                    ErasureWard.shouldBlockAttack(living, "more.aoe-filter");
                    changed = true;
                } else {
                    filtered.add(target);
                }
            }
            return changed ? filtered : targets;
        } catch (Throwable ignored) {
            return targets;
        }
    }

    @Inject(method = "superAttack", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockSuperAttack(LivingEntity target, CallbackInfo ci) {
        if (ErasureWard.isProtectedForAttack(target)
                && ErasureWard.shouldBlockAttack(target, "more.superAttack")) {
            ci.cancel();
        }
    }

    @Inject(method = "easyAttack", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockEasyAttack(LivingEntity target, Player attacker, CallbackInfo ci) {
        if (ErasureWard.isProtectedForAttack(target)
                && ErasureWard.shouldBlockAttack(target, "more.easyAttack")) {
            ci.cancel();
        }
    }

    @Inject(method = "killEntity", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private static void avaritia$blockKillEntity(Entity target, LivingEntity attacker, CallbackInfo ci) {
        if (target instanceof LivingEntity living
                && ErasureWard.isProtectedForAttack(target)
                && ErasureWard.shouldBlockAttack(living, "more.killEntity")) {
            ci.cancel();
        }
    }
}
