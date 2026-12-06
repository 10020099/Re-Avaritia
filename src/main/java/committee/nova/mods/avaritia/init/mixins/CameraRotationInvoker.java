package committee.nova.mods.avaritia.init.mixins;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Camera.class)
public interface CameraRotationInvoker {
    @Invoker("setRotation")
    void avaritia$setRotation(float yaw, float pitch);

    @Invoker("setPosition")
    void avaritia$setPosition(Vec3 position);
}
