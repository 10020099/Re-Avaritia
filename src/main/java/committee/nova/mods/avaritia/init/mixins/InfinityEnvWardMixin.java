package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import committee.nova.mods.avaritia.ward.StackWard;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 环境物理写入拦截（移植自永恒之爱 EntityMixin）：
 * 冻结三件套 / 窒息空气 / 雷击 / 击退 / 摩擦丢弃 / 隐身。
 *
 * <p>这些都是「不写血量也能恶心死你」的旁路：冻在原地动不了、窒息扣血、
 * 雷击附加燃烧、击退飞出、隐身让你找不到自己。命中即拦（原版自身的写入
 * 一并拦截——佩戴者对环境影响免疫）；{@code setAirSupply} 与
 * {@code setDiscardFriction} 按永恒之爱语义只对不可信栈拦截，
 * 原版溺水/飞行减速流程不受影响。</p>
 */
@Mixin(Entity.class)
public abstract class InfinityEnvWardMixin {

    @Shadow
    @Final
    private static EntityDataAccessor<Integer> DATA_TICKS_FROZEN;

    @Inject(method = "setTicksFrozen", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardSetFrozen(int ticks, CallbackInfo ci) {
        if (!InfinityWard.ENV_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (!(self instanceof LivingEntity) || !LifecycleWard.isProtectedLiving(self)) {
            return;
        }
        // 数据槽一并压回 0：对手可以绕过方法直写槽位
        try {
            SynchedEntityData data = self.getEntityData();
            if (data.get(DATA_TICKS_FROZEN) != 0) {
                data.set(DATA_TICKS_FROZEN, 0);
            }
        } catch (Throwable ignored) {
            // 数据对象未就绪时忽略
        }
        ci.cancel();
    }

    @Inject(method = "getTicksFrozen", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardGetFrozen(CallbackInfoReturnable<Integer> cir) {
        if (!InfinityWard.ENV_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (self instanceof LivingEntity && LifecycleWard.isProtectedLiving(self)) {
            cir.setReturnValue(0);
        }
    }

    @Inject(method = "isFullyFrozen", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardFullyFrozen(CallbackInfoReturnable<Boolean> cir) {
        if (!InfinityWard.ENV_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (self instanceof LivingEntity && LifecycleWard.isProtectedLiving(self)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "setAirSupply", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardAirSupply(int ticks, CallbackInfo ci) {
        if (!InfinityWard.ENV_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (!(self instanceof LivingEntity) || !LifecycleWard.isProtectedLiving(self)) {
            return;
        }
        // 原版溺水等流程（可信栈）放行；模组强制窒息（不可信栈）拦
        if (StackWard.isUntrustedStack()) {
            ci.cancel();
        }
    }

    @Inject(method = "thunderHit", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardThunderHit(ServerLevel level, LightningBolt bolt, CallbackInfo ci) {
        if (!InfinityWard.ENV_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (self instanceof LivingEntity && LifecycleWard.isProtectedLiving(self)) {
            ci.cancel();
        }
    }

    @Inject(method = "setInvisible", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardInvisible(boolean invisible, CallbackInfo ci) {
        if (!InfinityWard.ENV_WARD || !invisible) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (self instanceof LivingEntity && LifecycleWard.isProtectedLiving(self)) {
            ci.cancel();
        }
    }

    @Inject(method = "isInvisible", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardIsInvisible(CallbackInfoReturnable<Boolean> cir) {
        if (!InfinityWard.ENV_WARD) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (self instanceof LivingEntity && LifecycleWard.isProtectedLiving(self)) {
            cir.setReturnValue(false);
        }
    }
}
