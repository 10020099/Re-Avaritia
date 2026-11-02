package committee.nova.mods.avaritia.init.mixins;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * {@code Camera.setRotation(float, float)} 是 protected，跨包调不到；
 * 通过 Invoker 调用（必须走方法，它会同步更新旋转矩阵，不能只改字段）。
 */
@Mixin(Camera.class)
public interface CameraRotationInvoker {

    @Invoker("setRotation")
    void avaritia$setRotation(float yaw, float pitch);
}
