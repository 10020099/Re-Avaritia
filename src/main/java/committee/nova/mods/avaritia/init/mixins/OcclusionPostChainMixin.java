package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.client.OcclusionWard;
import com.mojang.blaze3d.pipeline.RenderTarget;
import org.spongepowered.asm.mixin.Final;
import net.minecraft.client.renderer.PostChain;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PostChain.class)
public abstract class OcclusionPostChainMixin {
    @Shadow
    @Final
    private RenderTarget screenTarget;

    @Shadow
    public abstract String getName();

    @Inject(method = "process", at = @At("HEAD"), cancellable = true)
    private void avaritia$filterPostChain(float partialTick, CallbackInfo ci) {
        if (OcclusionWard.blockPostChain(getName(), screenTarget)) {
            ci.cancel();
        }
    }
}
