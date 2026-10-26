package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.ErasureWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 实体清除防护 L3-b：拦住「从 tick 列表摘除」。
 *
 * <p>有些抹除链不碰 {@code removalReason}，而是直接把实体从
 * {@code ServerLevel.entityTickList} 里拿掉。结果就是：实体还在世界里、
 * 客户端还能看见，但服务端再也不会 tick 它——比彻底删掉更难排查。</p>
 *
 * <p>拦掉这一步后，实体继续参与 tick，{@link ErasureWard#maintain} 才有机会修复状态。</p>
 */
@Mixin(EntityTickList.class)
public abstract class InfinityEntityTickListMixin {

    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void avaritia$wardTickListRemoval(Entity entity, CallbackInfo ci) {
        if (ErasureWard.shouldWardTickListRemoval(entity)) {
            ci.cancel();
        }
    }
}
