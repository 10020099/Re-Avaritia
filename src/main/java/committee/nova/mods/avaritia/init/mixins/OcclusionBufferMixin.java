package committee.nova.mods.avaritia.init.mixins;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import committee.nova.mods.avaritia.ward.client.OcclusionWard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Actual render-thread entry, including calls that bypass GuiGraphics or were queued. */
@Mixin(BufferUploader.class)
public abstract class OcclusionBufferMixin {
    @Inject(method = "_drawWithShader", at = @At("HEAD"), cancellable = true)
    private static void avaritia$filterScreenQuad(BufferBuilder.RenderedBuffer buffer, CallbackInfo ci) {
        if (OcclusionWard.blockDirect(buffer)) {
            // The original upload normally owns this release. A canceled draw still must release it.
            buffer.release();
            ci.cancel();
        }
    }
}
