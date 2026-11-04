package committee.nova.mods.avaritia.ward;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 维度过渡保护（自永恒之爱 DimensionTransition 移植）。
 *
 * <h2>为什么需要</h2>
 * <p>跨维度时实体先被 {@code CHANGED_DIMENSION} 移除、再在目标维度重建。
 * 防护层若不识别这一过程，就会把「正常跨维度」当成「清除攻击」拦下，
 * 或每 tick 修复把过渡中的实体往回拉。</p>
 *
 * <h2>做法</h2>
 * <p>{@code EntityTravelToDimensionEvent}（{@code LOWEST}，此时取消与否已尘埃落定）
 * 给实体打 100 tick 的 pending 标记；换维度完成 / 登出 / 超时 / 关服时清除。
 * 标记存续期间，{@link LifecycleWard} 视该实体为「生命周期受保护」，各层让行。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia")
public final class DimensionTransitionWard {

    /** pending 标记最长存续（tick）。 */
    private static final int PENDING_TICKS = 100;

    private static final class Pending {
        final Entity entity;
        final ResourceKey<Level> target;
        final int startTick;

        Pending(Entity entity, ResourceKey<Level> target, int startTick) {
            this.entity = entity;
            this.target = target;
            this.startTick = startTick;
        }
    }

    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

    private DimensionTransitionWard() {
    }

    /** 实体是否处于跨维度过渡窗口。 */
    public static boolean isTransitioning(Entity entity) {
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return false;
        }
        Pending pending = PENDING.get(entity.getUUID());
        if (pending == null) {
            return false;
        }
        MinecraftServer server = entity.getServer();
        if (server == null || server.getTickCount() - pending.startTick >= PENDING_TICKS) {
            PENDING.remove(entity.getUUID(), pending);
            return false;
        }
        return true;
    }

    /** 过渡完成 / 登出：清标记。 */
    private static void clear(Entity entity) {
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return;
        }
        PENDING.remove(entity.getUUID());
        LifecycleWard.forget(entity.getUUID());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTravelToDimension(EntityTravelToDimensionEvent event) {
        if (!InfinityWard.DIM_WARD) {
            return;
        }
        Entity entity = event.getEntity();
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return;
        }
        MinecraftServer server = entity.getServer();
        PENDING.put(entity.getUUID(), new Pending(entity, event.getDimension(),
                server == null ? 0 : server.getTickCount()));
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        clear(event.getEntity());
    }

    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        clear(event.getEntity());
    }

    /** 超时清理：每 tick 末检查 pending 表，目标维度已能查到实体或已超时的条目移除。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        PENDING.forEach((uuid, pending) -> {
            MinecraftServer server = pending.entity.getServer();
            ServerLevel targetLevel = server == null ? null : server.getLevel(pending.target);
            if ((server == null || server.getTickCount() - pending.startTick >= PENDING_TICKS
                    || (targetLevel != null && targetLevel.getEntity(uuid) != null))
                    && PENDING.remove(uuid, pending)) {
                LifecycleWard.forget(uuid);
            }
        });
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        PENDING.clear();
    }
}
