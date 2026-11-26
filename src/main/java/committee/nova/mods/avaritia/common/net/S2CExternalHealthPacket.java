package committee.nova.mods.avaritia.common.net;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.ward.ExternalHealthPlan;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.UUID;
import java.util.function.Supplier;

/** Separate optional versioned channel: existing main packet IDs stay unchanged. */
public final class S2CExternalHealthPacket {
    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            Const.rl("external_health"), () -> VERSION,
            NetworkRegistry.acceptMissingOr(VERSION::equals),
            NetworkRegistry.acceptMissingOr(VERSION::equals));
    private static boolean registered;
    public final ResourceLocation dimension;
    public final int entityId;
    public final UUID uuid;
    public final String fingerprint;
    private final double[] values;

    public S2CExternalHealthPacket(ResourceLocation dimension, int entityId, UUID uuid, String fingerprint, double[] values) {
        if (values.length == 0 || values.length > ExternalHealthPlan.MAX_SLOTS || fingerprint.length() != 64)
            throw new IllegalArgumentException("Invalid external health payload");
        for (double value : values) {
            if (!Double.isFinite(value) || value < 0 || value > Float.MAX_VALUE)
                throw new IllegalArgumentException("Invalid health value");
        }
        this.dimension = dimension;
        this.entityId = entityId;
        this.uuid = uuid;
        this.fingerprint = fingerprint;
        this.values = values.clone();
    }

    public static synchronized void register() {
        if (registered) return;
        CHANNEL.messageBuilder(S2CExternalHealthPacket.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CExternalHealthPacket::write).decoder(S2CExternalHealthPacket::read)
                .consumerNetworkThread(S2CExternalHealthPacket::handle).add();
        registered = true;
    }

    private static S2CExternalHealthPacket read(FriendlyByteBuf buf) {
        ResourceLocation dimension = buf.readResourceLocation();
        int id = buf.readVarInt();
        UUID uuid = buf.readUUID();
        String fingerprint = buf.readUtf(64);
        int count = buf.readVarInt();
        if (count < 1 || count > ExternalHealthPlan.MAX_SLOTS) throw new IllegalArgumentException("Invalid slot count");
        double[] values = new double[count];
        for (int i = 0; i < count; i++) values[i] = buf.readDouble();
        return new S2CExternalHealthPacket(dimension, id, uuid, fingerprint, values);
    }

    private void write(FriendlyByteBuf buf) {
        buf.writeResourceLocation(dimension);
        buf.writeVarInt(entityId);
        buf.writeUUID(uuid);
        buf.writeUtf(fingerprint, 64);
        buf.writeVarInt(values.length);
        for (double value : values) buf.writeDouble(value);
    }

    private void handle(Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> ClientPacketProxy.externalHealth.accept(this));
        context.setPacketHandled(true);
    }

    public double[] values() { return values.clone(); }

    public static void send(LivingEntity victim, String fingerprint, double[] values) {
        if (!registered) return;
        S2CExternalHealthPacket packet = new S2CExternalHealthPacket(victim.level().dimension().location(),
                victim.getId(), victim.getUUID(), fingerprint, values);
        // Filter by actual channel presence: an old client never receives an unknown discriminator.
        for (var player : ((net.minecraft.server.level.ServerLevel) victim.level()).players()) {
            if (CHANNEL.isRemotePresent(player.connection.connection)) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
            }
        }
    }
}
