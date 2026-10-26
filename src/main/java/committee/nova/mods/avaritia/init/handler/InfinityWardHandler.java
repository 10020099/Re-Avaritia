package committee.nova.mods.avaritia.init.handler;

import committee.nova.mods.avaritia.ward.ErasureWard;
import committee.nova.mods.avaritia.ward.FieldWard;
import committee.nova.mods.avaritia.ward.HealthWard;
import committee.nova.mods.avaritia.ward.IdentityWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.KickWard;
import committee.nova.mods.avaritia.ward.MaidCompat;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 无尽套防护层的驱动。
 *
 * <h3>tick 顺序（有依赖，不能调换）</h3>
 * <ol>
 *   <li>{@link ErasureWard#maintain} —— 先撤销被写死的 {@code dead} / {@code removalReason}；</li>
 *   <li>{@link FieldWard#tick} —— 读 {@link HealthWard#lastKnown} 算血量降幅，识别领域节奏并锁血。
 *       <b>必须排在 floor 之前</b>：floor 每 tick 都会更新快照，先跑 floor 的话降幅永远是 0；</li>
 *   <li>{@link HealthWard#floor} —— 最后兜底：血量健康则刷新快照，≤0 则回补。</li>
 * </ol>
 *
 * <h3>防踢的放行时机</h3>
 * <p>{@link ServerStoppingEvent} 之后 {@link KickWard} 一律放行，否则关服会卡在"踢不掉玩家"。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia")
public final class InfinityWardHandler {

    private InfinityWardHandler() {
    }

    @SubscribeEvent
    public static void onLivingTick(LivingEvent.LivingTickEvent event) {
        LivingEntity entity = event.getEntity();
        // Capture equipment baseline on both sides: More/Buer run attack callbacks client-side too.
        if (entity instanceof ServerPlayer || MaidCompat.isMaid(entity)) {
            ErasureWard.observe(entity);
        }
        if (entity.level().isClientSide()) {
            return;
        }
        // 只处理玩家与女仆，别让每只怪都走一遍判定
        if (!(entity instanceof ServerPlayer) && !MaidCompat.isMaid(entity)) {
            return;
        }
        // ★ 身份完整性必须最先做。
        //   一旦对象头里的类指针被改写，后面所有读取（背包、属性、血量）
        //   都可能落到别人的覆写实现上，判定会整体失真。
        //   放在最前面，保证后续逻辑看到的永远是「本人」。
        if (entity instanceof ServerPlayer player) {
            IdentityWard.verify(player);
        }
        if (!InfinityWard.isProtected(entity)) {
            ErasureWard.maintain(entity); // continue a recently stripped wearer through memory window
            return;
        }
        ErasureWard.maintain(entity);
        FieldWard.tick(entity);
        // 先修最大上限，再修当前血量：上限没修好时地板补出来的数值没有意义
        HealthWard.guardMaxHealth(entity);
        HealthWard.floor(entity);
        // 主动回血（轮盘"反转再生"同款）：独立的通道，不依赖原版饱食度机制
        HealthWard.regenerate(entity);
    }

    /** 下线时清掉所有快照，避免 UUID 长期驻留。 */
    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        var id = event.getEntity().getUUID();
        ErasureWard.forget(id);
        FieldWard.forget(id);
        HealthWard.forget(id);
        IdentityWard.forget(id);
        KickWard.forget(id);
        // ErasureWard uses strong entity references while an attack is being repaired;
        // explicitly release the entry after the actual logout completes.
    }

    /** 服务器开始关停：防踢全面放行。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        KickWard.onServerStopping();
    }

    /** 服务器启动完成：复位防踢状态。 */
    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        // 兜底刷新一次：正常情况下 WardConfigSync 已经在 ModConfigEvent 里刷新过，
        // 但若本类早于配置加载被初始化，这里再保证一次开关是配置里的真实值。
        InfinityWard.refresh();
        KickWard.onServerStarted();
    }
}
