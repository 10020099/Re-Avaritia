package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code die()} 入口守卫：挡住「别的东西直接调 die()」。
 *
 * <h3>为什么事件层不够</h3>
 * <p>原版 {@code LivingEntity.die(...)} 内部会调 {@code ForgeHooks.onLivingDeath}，
 * 所以 {@code LivingDeathEvent} 能被取消。但只要有模组<b>自己重写了一份 die</b>
 * 并且不调 {@code ForgeHooks}，事件就永远不发出 —— 现有的 {@code onDeath} 处理器一次都不会执行。</p>
 *
 * <p>本模组自己的 {@code InfinitySwordItem.die()} 就是这种写法（虽然已经补了事件，
 * 但别的模组不一定补）。这里在入口直接挡，不依赖任何事件。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityDieWardMixin {

    @Inject(method = "die", at = @At("HEAD"), cancellable = true)
    private void avaritia$noDie(DamageSource source, CallbackInfo ci) {
        if (!InfinityWard.DIE_WARD) {
            return;
        }
        if (InfinityWard.isProtected((LivingEntity) (Object) this)) {
            ci.cancel();
        }
    }
}
