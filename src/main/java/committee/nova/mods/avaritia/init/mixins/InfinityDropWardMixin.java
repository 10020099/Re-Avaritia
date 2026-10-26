package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 死亡掉落守卫：「不会真死的人不该掉落」。
 *
 * <h3>要防的具体现象</h3>
 * <p>清除类攻击会先把血量直写成 0，然后<b>每 tick</b> 走一遍
 * 「掉经验 → 掉战利品 → 调 die → 移除」。血量被前几层拦住、实体没真死，
 * 但<b>掉落是独立调用的</b>（{@code forceDropLootAndExperience} 之类直接调
 * {@code getExperienceReward()} 并生成 {@code ExperienceOrb}），
 * 于是原地无限刷经验 —— 实体既没死也没活着。</p>
 *
 * <p>既然佩戴者<b>永远不会真正死亡</b>，那它就不该产生任何死亡掉落。
 * 三个入口一起掐：经验、全部掉落、自定义掉落。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityDropWardMixin {

    @Inject(method = "getExperienceReward", at = @At("HEAD"), cancellable = true)
    private void avaritia$noDeathExperience(CallbackInfoReturnable<Integer> cir) {
        if (!InfinityWard.DROP_WARD) {
            return;
        }
        if (InfinityWard.isProtected((LivingEntity) (Object) this)) {
            cir.setReturnValue(0);
        }
    }

    @Inject(method = "dropAllDeathLoot", at = @At("HEAD"), cancellable = true)
    private void avaritia$noDeathLoot(DamageSource source, CallbackInfo ci) {
        if (!InfinityWard.DROP_WARD) {
            return;
        }
        if (InfinityWard.isProtected((LivingEntity) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "dropCustomDeathLoot", at = @At("HEAD"), cancellable = true)
    private void avaritia$noCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit, CallbackInfo ci) {
        if (!InfinityWard.DROP_WARD) {
            return;
        }
        if (InfinityWard.isProtected((LivingEntity) (Object) this)) {
            ci.cancel();
        }
    }
}
