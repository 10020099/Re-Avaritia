package committee.nova.mods.avaritia.init.mixins;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.systems.RenderSystem;
import committee.nova.mods.avaritia.ward.client.OcclusionWard;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Filter before geometry joins a shared GUI batch; never cancel the entire HUD event. */
@Mixin(GuiGraphics.class)
public abstract class OcclusionGuiMixin {
    @Unique
    private ScreenRectangle avaritia$occlusionClip;

    @Inject(method = "applyScissor", at = @At("TAIL"))
    private void avaritia$rememberClip(ScreenRectangle clip, CallbackInfo ci) {
        avaritia$occlusionClip = clip;
    }

    @WrapMethod(method = "innerBlit(Lnet/minecraft/resources/ResourceLocation;IIIIIFFFF)V")
    private void avaritia$texture(ResourceLocation texture, int x0, int x1, int y0, int y1, int z,
                                 float u0, float u1, float v0, float v1, Operation<Void> original) {
        if (OcclusionWard.blockGui((GuiGraphics) (Object) this, texture, x0, y0, x1, y1, z,
                RenderSystem.getShaderColor()[3], avaritia$occlusionClip)) {
            return;
        }
        OcclusionWard.enterGuiDraw();
        try {
            original.call(texture, x0, x1, y0, y1, z, u0, u1, v0, v1);
        } finally {
            OcclusionWard.exitGuiDraw();
        }
    }

    @WrapMethod(method = "innerBlit(Lnet/minecraft/resources/ResourceLocation;IIIIIFFFFFFFF)V")
    private void avaritia$tintedTexture(ResourceLocation texture, int x0, int x1, int y0, int y1, int z,
                                       float u0, float u1, float v0, float v1,
                                       float red, float green, float blue, float alpha, Operation<Void> original) {
        if (OcclusionWard.blockGui((GuiGraphics) (Object) this, texture, x0, y0, x1, y1, z,
                alpha * RenderSystem.getShaderColor()[3], avaritia$occlusionClip)) {
            return;
        }
        OcclusionWard.enterGuiDraw();
        try {
            original.call(texture, x0, x1, y0, y1, z, u0, u1, v0, v1, red, green, blue, alpha);
        } finally {
            OcclusionWard.exitGuiDraw();
        }
    }

    @WrapMethod(method = "fill(Lnet/minecraft/client/renderer/RenderType;IIIIII)V")
    private void avaritia$solid(RenderType type, int x0, int y0, int x1, int y1, int z, int color,
                               Operation<Void> original) {
        if (OcclusionWard.blockGui((GuiGraphics) (Object) this, null, x0, y0, x1, y1, z,
                (color >>> 24) / 255.0F * RenderSystem.getShaderColor()[3], avaritia$occlusionClip)) {
            return;
        }
        OcclusionWard.enterGuiDraw();
        try {
            original.call(type, x0, y0, x1, y1, z, color);
        } finally {
            OcclusionWard.exitGuiDraw();
        }
    }

    @WrapMethod(method = "fillGradient(Lnet/minecraft/client/renderer/RenderType;IIIIIII)V")
    private void avaritia$gradient(RenderType type, int x0, int y0, int x1, int y1,
                                  int topColor, int bottomColor, int z, Operation<Void> original) {
        float alpha = Math.max(topColor >>> 24, bottomColor >>> 24) / 255.0F;
        if (OcclusionWard.blockGui((GuiGraphics) (Object) this, null, x0, y0, x1, y1, z,
                alpha * RenderSystem.getShaderColor()[3], avaritia$occlusionClip)) {
            return;
        }
        OcclusionWard.enterGuiDraw();
        try {
            original.call(type, x0, y0, x1, y1, topColor, bottomColor, z);
        } finally {
            OcclusionWard.exitGuiDraw();
        }
    }
}
