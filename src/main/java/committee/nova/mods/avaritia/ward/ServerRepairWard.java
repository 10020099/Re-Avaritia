package committee.nova.mods.avaritia.ward;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端每 tick 状态修复（自永恒之爱 ProtectionTickEvents 移植，与 ErasureWard 互补）。
 *
 * <p>ErasureWard 管「清除攻击」的识别与快照恢复；本类管「每 tick 兜底把被写脏的
 * 状态压回健康值」：</p>
 * <ul>
 *   <li>清 {@code dead} / {@code removalReason}（维度与卸载类原因除外）；</li>
 *   <li>受伤 / 死亡 / 火焰 / 冰冻计时清零，{@code noGravity} / {@code discardFriction} 还原，
 *       空气补满，{@code canUpdate} 复位；</li>
 *   <li>血量同步槽强制回健康值（读数层之外的字段级兜底）；</li>
 *   <li>姿势 DYING → STANDING；</li>
 *   <li>位置非法（非有限 / 出界 / Y 越界）→ 回传安全点（按维度记忆），速度清零。</li>
 * </ul>
 *
 * <p>处于正常生命期事件（跨维度 / 销毁流程）中的实体一律让行
 * （{@link LifecycleWard#isLifecycleProtected}）。</p>
 */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid = "avaritia")
public final class ServerRepairWard {

    /** 安全点记忆：UUID → （维度，位置）。 */
    private static final Map<UUID, SafePosition> SAFE = new ConcurrentHashMap<>();

    private static final double COORD_LIMIT = 3.0E7D;
    private static final double Y_MARGIN = 64.0D;

    private ServerRepairWard() {
    }

    private record SafePosition(ResourceKey<Level> dimension, Vec3 position) {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !InfinityWard.CLIENT_REPAIR_WARD) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            // 起始阶段：只对位置健康的佩戴者刷新安全点
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!InfinityWard.hasFullSet(player) || LifecycleWard.isLifecycleProtected(player)
                        || !isValid(player)) {
                    continue;
                }
                SAFE.put(player.getUUID(), new SafePosition(player.level().dimension(), player.position()));
            }
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!InfinityWard.hasFullSet(player)) {
                SAFE.remove(player.getUUID());
                continue;
            }
            if (LifecycleWard.isLifecycleProtected(player)) {
                continue;
            }
            repair(player);
        }
    }

    private static void repair(ServerPlayer player) {
        try {
            player.dead = false;
            ErasureWard.clearVolatileState(player);
            player.hurtTime = 0;
            player.hurtDuration = 0;
            player.deathTime = 0;
            player.setNoGravity(false);
            player.setDiscardFriction(false);
            player.setTicksFrozen(0);
            player.setRemainingFireTicks(0);
            player.setAirSupply(player.getMaxAirSupply());
            float protectedHealth = Math.max(1.0F, player.getMaxHealth());
            try {
                if (player.getEntityData().get(LivingEntity.DATA_HEALTH_ID) < protectedHealth) {
                    player.getEntityData().set(LivingEntity.DATA_HEALTH_ID, protectedHealth);
                }
            } catch (Throwable ignored) {
                // 数据对象未就绪时忽略
            }
            if (player.getPose() == Pose.DYING) {
                player.setPose(Pose.STANDING);
            }
            if (!isValid(player)) {
                SafePosition safe = SAFE.get(player.getUUID());
                Vec3 target;
                if (safe != null && safe.dimension().equals(player.level().dimension())
                        && isValid(player.level(), safe.position())) {
                    target = safe.position();
                } else {
                    target = fallback((ServerLevel) player.level());
                }
                player.moveTo(target.x, target.y, target.z);
                player.setDeltaMovement(Vec3.ZERO);
                SAFE.put(player.getUUID(), new SafePosition(player.level().dimension(), target));
            }
        } catch (Throwable ignored) {
            // 修复逻辑任何一步失败都不能炸进 tick 循环
        }
    }

    private static boolean isValid(ServerPlayer player) {
        return isValid(player.level(), player.position());
    }

    private static boolean isValid(Level level, Vec3 pos) {
        if (pos == null || level == null) {
            return false;
        }
        if (!Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)) {
            return false;
        }
        if (Math.abs(pos.x) >= COORD_LIMIT || Math.abs(pos.z) >= COORD_LIMIT) {
            return false;
        }
        return pos.y >= level.getMinBuildHeight() - Y_MARGIN
                && pos.y <= level.getMaxBuildHeight() + Y_MARGIN;
    }

    private static Vec3 fallback(ServerLevel level) {
        BlockPos spawn = level.getSharedSpawnPos();
        return new Vec3(spawn.getX() + 0.5D,
                Math.max(spawn.getY(), level.getMinBuildHeight() + 1),
                spawn.getZ() + 0.5D);
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        SAFE.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        SAFE.remove(event.getEntity().getUUID());
        LifecycleWard.forget(event.getEntity().getUUID());
    }
}
