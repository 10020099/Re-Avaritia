package committee.nova.mods.avaritia.init.mixins;

import com.mojang.blaze3d.vertex.PoseStack;
import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "committee.nova.mods.avaritia.client.render.entity.InfinityArmorRender", remap = false)
public abstract class HideLocalInfinityArmorMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true, remap = false)
    private void avaritia$hideLocalInfinityArmor(PoseStack poseStack, MultiBufferSource buffers, int packedLight,
                                                  LivingEntity entity, float limbSwing, float limbSwingAmount,
                                                  float partialTick, float ageInTicks, float netHeadYaw,
                                                  float headPitch, CallbackInfo ci) {
        if (ModConfig.hidePlayerArmor.get() && entity == Minecraft.getInstance().player) {
            ci.cancel();
        }
    }
}
