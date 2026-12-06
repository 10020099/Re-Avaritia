package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.client.OcclusionWard;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class OcclusionFrameMixin {
    @Inject(method = "runTick", at = @At("HEAD"))
    private void avaritia$beginOcclusionFrame(boolean renderLevel, CallbackInfo ci) {
        OcclusionWard.beginFrame();
    }
}
