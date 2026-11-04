package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.LifecycleWard;
import committee.nova.mods.avaritia.ward.StackWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.capabilities.CapabilityProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 能力失效拦截（移植自永恒之爱 CapabilityProviderMixin.invalidateCaps）。
 *
 * <p>Forge Capability 的 {@code invalidateCaps} 是实体移除流程的一环。
 * 对手可以单独触发它，让实体的所有能力查询永久返回空（饰品栏 / 背包能力凭空消失）。
 * 不可信栈触发、且目标是受保护实体时取消。Forge 方法，{@code remap = false}。</p>
 */
@Mixin(value = CapabilityProvider.class, remap = false)
public abstract class InfinityCapsWardMixin {

    @Inject(method = "invalidateCaps", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardInvalidateCaps(CallbackInfo ci) {
        if (!InfinityWard.CAPS_WARD) {
            return;
        }
        Object self = this;
        if (!(self instanceof LivingEntity)) {
            return;
        }
        if (LifecycleWard.isProtectedLiving((Entity) self) && StackWard.isUntrustedStack()) {
            ci.cancel();
        }
    }
}
