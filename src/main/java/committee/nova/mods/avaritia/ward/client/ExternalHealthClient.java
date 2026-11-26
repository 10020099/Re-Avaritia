package committee.nova.mods.avaritia.ward.client;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.common.net.ClientPacketProxy;
import committee.nova.mods.avaritia.common.net.S2CExternalHealthPacket;
import committee.nova.mods.avaritia.ward.ExternalHealthPlan;
import committee.nova.mods.avaritia.ward.HealthConsistency;
import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.LinkedHashMap;
import java.util.UUID;

/** Bounded main-thread inbox. Dimension, id, UUID and local plan must all agree. */
@Mod.EventBusSubscriber(modid = "avaritia", value = Dist.CLIENT)
public final class ExternalHealthClient {
    private record Pending(S2CExternalHealthPacket packet, ClientLevel level, long expires) { }
    private static final LinkedHashMap<UUID, Pending> PENDING = new LinkedHashMap<>();
    private static ClientLevel lastLevel;
    private ExternalHealthClient() { }

    public static void receive(S2CExternalHealthPacket packet) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(packet.dimension)) return;
        if (lastLevel != level) { PENDING.clear(); lastLevel = level; }
        if (!apply(level, packet)) {
            if (PENDING.size() >= 128) PENDING.remove(PENDING.keySet().iterator().next());
            PENDING.put(packet.uuid, new Pending(packet, level, level.getGameTime() + 40));
        }
    }

    private static boolean apply(ClientLevel level, S2CExternalHealthPacket packet) {
        Entity entity = level.getEntity(packet.entityId);
        if (entity == null) return false;
        if (!(entity instanceof LivingEntity living) || entity instanceof Player
                || !entity.getUUID().equals(packet.uuid) || InfinityWard.hasFullSet(living)) return true;
        ExternalHealthPlan plan = ExternalHealthPlan.of(entity.getClass());
        if (plan.isEmpty() || !plan.fingerprint().equals(packet.fingerprint)) {
            Const.LOGGER.warn("外置血池同步: {} 本地读取链与服务器不同，拒绝反射写入", entity.getType());
            return true;
        }
        double[] values = packet.values();
        if (!plan.applyValues(entity, packet.fingerprint, values)) return false;
        // The raw slot is just a vanilla mirror, never a substitute for updating external stores.
        double health = Double.POSITIVE_INFINITY;
        for (int i = 0; i < values.length; i++) {
            if (plan.slots().get(i).primary()) health = Math.min(health, values[i]);
        }
        if (Double.isFinite(health)) HealthConsistency.forceStore(living, (float) health);
        return true;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (level != lastLevel) { PENDING.clear(); lastLevel = level; }
        if (level == null) return;
        var it = PENDING.values().iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            if (p.level != level || level.getGameTime() > p.expires || apply(level, p.packet)) it.remove();
        }
    }
}
