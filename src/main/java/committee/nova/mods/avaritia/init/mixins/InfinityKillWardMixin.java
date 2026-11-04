package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import committee.nova.mods.avaritia.ward.StackWard;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code Entity.kill} 入口拦截（移植自永恒之爱 EntityMixin.kill）。
 *
 * <p>{@code kill} = 血量写 0 + {@code die(KILLED)}，是 {@code /kill} 与
 * 一部分模组「强制处死」的入口。可信栈（原版命令）放行——反正 {@code die} 与
 * 血量层已有独立守卫；不可信栈直接吃掉。</p>
 */
@Mixin(Entity.class)
public abstract class InfinityKillWardMixin {

    @Inject(method = "kill", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardKill(CallbackInfo ci) {
        if (!InfinityWard.KILL_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (LifecycleWard.isProtectedLiving(self) && StackWard.isUntrustedStack()) {
            ci.cancel();
        }
    }
}
