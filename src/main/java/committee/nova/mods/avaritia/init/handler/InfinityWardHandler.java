package committee.nova.mods.avaritia.init.handler;

import committee.nova.mods.avaritia.ward.ErasureWard;
import committee.nova.mods.avaritia.ward.FieldWard;
import committee.nova.mods.avaritia.ward.HealthConsistency;
import committee.nova.mods.avaritia.ward.HealthWard;
import committee.nova.mods.avaritia.ward.IdentityWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.KickWard;
import committee.nova.mods.avaritia.ward.MaidCompat;
import committee.nova.mods.avaritia.ward.RespawnGateWard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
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
        // Capture erasure/equipment baseline on both sides: More/Buer run attack callbacks client-side too.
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
        // MaidSpell owns its TLM maid lifecycle; do not retain Re-Avaritia health baselines for those pets.
        if (!(MaidCompat.isMaid(entity) && MaidCompat.isMaidSpellLoaded())) {
            HealthWard.observeMaxHealthBaseline(entity);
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
        // Restore effective max health before consistency checks, so a lowered limit cannot clamp the heartbeat target.
        HealthWard.guardMaxHealth(entity);
        // 一致性检查读数若被外部夹住，下面的心泵使用真实上限恢复当前血量
        HealthConsistency.verify(entity);
        // 上限先恢复，再修当前血量；否则地板可能把实体补到错误的低上限
        HealthWard.floor(entity);
        // 主动回血（轮盘"反转再生"同款）：独立的通道，不依赖原版饱食度机制
        HealthWard.regenerate(entity);
    }

    /**
     * 服务端 tick 兜底驱动（<b>不依赖实体 tick</b>）。
     *
     * <h3>为什么必须有这一条</h3>
     * <p>{@link #onLivingTick} 挂在 {@code LivingEvent.LivingTickEvent} 上，
     * 而这个事件是在 {@code LivingEntity.tick()} <b>内部</b>派发的。只要有任何一方把
     * {@code tick()} 整体跳过，事件根本不会发出——血量恢复、上限修复、主动回血
     * 全部停摆，防御链从根上断掉。</p>
     *
     * <p>把 {@code tick()} 整个跳过并不是理论上的可能性：运行时字节码重定义
     * （{@code Instrumentation.retransformClasses}）在方法开头插一句
     * {@code if (条件) return;} 就能做到，而且检查的是<b>它自己的</b>状态。
     * 这种情况下实体看起来还在，但它已经不 tick 了。</p>
     *
     * <p>本方法直接遍历玩家列表，走服务端 tick，任何在实体方法体里做的手脚都碰不到它。
     * 只做存活最关键的三件事：修上限、恢复血量、主动回血。
     * {@code FieldWard} 有内部节奏状态，仍留在实体 tick 里，避免一 tick 跑两次。</p>
     */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        var server = event.getServer();
        if (server == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            try {
                if (!InfinityWard.isProtected(player)) {
                    continue;
                }
                // Restore effective max health before consistency checks so a low limit cannot clamp the heartbeat target.
                HealthWard.guardMaxHealth(player);
                HealthConsistency.verify(player);
                HealthWard.floor(player);
                HealthWard.regenerate(player);
            } catch (Throwable ignored) {
                // 单个玩家出问题不该中断整轮
            }
        }
    }

    /**
     * 客户端每 tick 维护：<b>让客户端的血量读数保持正常</b>。
     *
     * <h2>为什么客户端也要做</h2>
     * <p>「死亡界面」是<b>客户端</b>根据自己的血量弹出来的，不是服务端决定的。
     * 完整链路是：</p>
     * <pre>
     * 某处把血量读数夹低（两端各有一份记录）
     *   → 服务端读到低值，把它写进 ClientboundSetHealthPacket 下发
     *     → 客户端 LocalPlayer 血量变低
     *       → 客户端弹死亡界面
     *         → 玩家点重生 → 请求到服务端 → PlayerList.respawn() 换实体
     * </pre>
     *
     * <p>关键点：<b>客户端自己也有一份夹取记录</b>。即使服务端补发满血包，
     * 客户端 {@code getHealth()} 仍会取 {@code min(槽值, 客户端记录)}，
     * 结果还是低值。所以必须两端都抑制，只修服务端等于没修。</p>
     */
    @SubscribeEvent
    public static void onClientTick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) {
            return;
        }
        var mc = net.minecraft.client.Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null) {
            return;
        }
        try {
            if (!InfinityWard.isProtected(player)) {
                return;
            }
            // 客户端同样要抑制外部记录值
            committee.nova.mods.avaritia.ward.RecordSuppressor.suppress(player);

            // Establish the same authoritative shadow on the client. Without this the
            // client HEAD read has no authority after a SetHealth(0) packet and vanilla
            // input handling treats the local player as dead, dropping attack clicks.
            HealthWard.floor(player);

            // 再把同步槽抬回上限：客户端读血量的另一个来源
            float max = player.getMaxHealth();
            if (max > 0.0F) {
                Float slot = HealthConsistency.storedHealth(player);
                if (slot == null || slot < max - 0.01F) {
                    HealthConsistency.forceStore(player, max);
                }
            }
        } catch (Throwable ignored) {
            // 客户端异常不该影响游戏
        }
    }

    /** 下线时清掉所有快照，避免 UUID 长期驻留。 */
    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        var id = event.getEntity().getUUID();
        ErasureWard.forget(id);
        FieldWard.forget(id);
        HealthWard.forget(id);
        HealthConsistency.forget(id);
        IdentityWard.forget(id);
        KickWard.forget(id);
        // ErasureWard uses strong entity references while an attack is being repaired;
        // explicitly release the entry after the actual logout completes.
    }

    /** 服务器开始关停：防踢全面放行。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        KickWard.onServerStopping();
        RespawnGateWard.clear();
    }

    /**
     * 补位复活截断闸：判死登记窗口期内，同类型 + 同维度的实体进不了世界。
     *
     * <p>只拦服务端实体加载；登记表为空 / 开关关闭时是 O(1) 直接放行，
     * 对正常刷怪（刷怪笼 / 自然生成 / 剧情召唤）零影响——它们的生成
     * 不落在「刚判死同类型 + 同维度 + 窗口内」这个交集上。</p>
     */
    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Entity joining = event.getEntity();
        if (joining instanceof ServerPlayer) {
            return;
        }
        if (RespawnGateWard.shouldBlock(joining.getType(), level.dimension(), level.getGameTime())) {
            event.setCanceled(true);
        }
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
