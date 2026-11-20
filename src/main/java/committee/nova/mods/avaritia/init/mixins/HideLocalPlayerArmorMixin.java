package committee.nova.mods.avaritia.init.mixins;

import com.mojang.blaze3d.vertex.PoseStack;
import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HumanoidArmorLayer.class)
public abstract class HideLocalPlayerArmorMixin<T extends LivingEntity, M extends HumanoidModel<T>, A extends HumanoidModel<T>> {

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/LivingEntity;FFFFFF)V",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$hideLocalPlayerArmor(PoseStack poseStack, MultiBufferSource buffers, int packedLight,
                                                T entity, float limbSwing, float limbSwingAmount,
                                                float partialTick, float ageInTicks, float netHeadYaw,
                                                float headPitch, CallbackInfo ci) {
        if (ModConfig.hidePlayerArmor.get() && entity == Minecraft.getInstance().player) {
            ci.cancel();
        }
    }
}
