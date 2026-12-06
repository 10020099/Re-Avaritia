package committee.nova.mods.avaritia.init.mixins;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import committee.nova.mods.avaritia.ward.aim.AimCameraWard;
import committee.nova.mods.avaritia.ward.aim.AimSourceWard;
import committee.nova.mods.avaritia.ward.aim.AimWard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundPlayerLookAtPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.world.entity.RelativeMovement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class AimClientPacketMixin {
    @Inject(method = "handleLookAt", at = @At("HEAD"), cancellable = true)
    private void avaritia$rejectForcedLook(ClientboundPlayerLookAtPacket packet, CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (AimWard.AIM_CAMERA && AimWard.protectedRotation(player)
                && !AimSourceWard.permittedCurrent("rotation")) ci.cancel();
    }

    @WrapMethod(method = "handleMovePlayer")
    private void avaritia$positionAndRotation(ClientboundPlayerPositionPacket packet, Operation<Void> original) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread() || mc.player == null) { original.call(packet); return; }
        LocalPlayer player = mc.player;
        if (!AimWard.AIM_CAMERA) { original.call(packet); return; }
        AimSourceWard.repair(player);
        boolean oldProtected = AimWard.protectedRotation(player);
        double x = packet.getX() + (packet.getRelativeArguments().contains(RelativeMovement.X) ? player.getX() : 0);
        double y = packet.getY() + (packet.getRelativeArguments().contains(RelativeMovement.Y) ? player.getY() : 0);
        double z = packet.getZ() + (packet.getRelativeArguments().contains(RelativeMovement.Z) ? player.getZ() : 0);
        boolean positionChanged = player.distanceToSqr(x, y, z) >= 1.0E-10;
        boolean trustedRotation = AimSourceWard.trustedRotation();
        // handleMovePlayer only receives authoritative server corrections; moving corrections are legitimate sync.
        // Rotation-only corrections stay guarded because they are indistinguishable from a forced view packet.
        boolean trustedPosition = positionChanged;
        boolean acceptPacketRotation = trustedRotation || trustedPosition
                || oldProtected && !AimWard.protectedRotation(player);
        boolean rejectRotation = AimWard.protectedRotation(player) && !acceptPacketRotation;
        ClientboundPlayerPositionPacket accepted = packet;
        if (rejectRotation) {
            float yaw = player.getYRot(), pitch = player.getXRot();
            accepted = new ClientboundPlayerPositionPacket(packet.getX(), packet.getY(), packet.getZ(),
                    packet.getRelativeArguments().contains(RelativeMovement.Y_ROT) ? 0.0F : yaw,
                    packet.getRelativeArguments().contains(RelativeMovement.X_ROT) ? 0.0F : pitch,
                    packet.getRelativeArguments(), packet.getId());
        }
        ClientboundPlayerPositionPacket packetToApply = accepted;
        Runnable applyPacket = () -> original.call(packetToApply);
        if (trustedPosition || trustedRotation || oldProtected && !AimWard.protectedRotation(player)) {
            AimSourceWard.authoritativePacketRotation(player, applyPacket);
        } else {
            applyPacket.run();
        }
        // The original path still applies position, confirms teleport, and responds with player position.
        if (trustedPosition || trustedRotation || oldProtected && !AimWard.protectedRotation(player)) {
            AimSourceWard.syncAuthoritativeRotation(player);
        }
        AimCameraWard.migrated(player);
    }
}
