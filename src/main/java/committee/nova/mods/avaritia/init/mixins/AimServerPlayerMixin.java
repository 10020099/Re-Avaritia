package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.aim.AimSourceWard;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stop both the server write and its following unconditional forced-look packet. */
@Mixin(ServerPlayer.class)
public abstract class AimServerPlayerMixin {
    @Inject(method = "lookAt(Lnet/minecraft/commands/arguments/EntityAnchorArgument$Anchor;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$lookAtPosition(EntityAnchorArgument.Anchor from, Vec3 target, CallbackInfo ci) {
        if (AimSourceWard.blockLookAt((Entity) (Object) this)) ci.cancel();
    }

    @Inject(method = "lookAt(Lnet/minecraft/commands/arguments/EntityAnchorArgument$Anchor;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/commands/arguments/EntityAnchorArgument$Anchor;)V",
            at = @At("HEAD"), cancellable = true)
    private void avaritia$lookAtEntity(EntityAnchorArgument.Anchor from, Entity target, EntityAnchorArgument.Anchor to, CallbackInfo ci) {
        if (AimSourceWard.blockLookAt((Entity) (Object) this)) ci.cancel();
    }
}
