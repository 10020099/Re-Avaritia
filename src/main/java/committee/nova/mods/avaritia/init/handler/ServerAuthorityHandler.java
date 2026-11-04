package committee.nova.mods.avaritia.init.handler;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.ward.HealthConsistency;
import committee.nova.mods.avaritia.ward.HealthWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端权威心跳：绕过一切「实体自身方法被改写」的情况。
 *
 * <h2>为什么必须是这个挂载点</h2>
 * <p>本模组大多数防护都挂在 {@code LivingEntity} 的 Mixin 上
 * （{@code getHealth} / {@code tickDeath} / {@code die} / {@code isAlive} …）。
 * 那套做法依赖一个前提：<b>Mixin 注入的字节码还在那里</b>。</p>
 *
 * <p>但这个前提可以被一个很直接的手法推翻：运行时
 * {@code Instrumentation.retransformClasses(clazz, ...)} 会用类的<b>初始字节码</b>
 * 重跑一遍转换器。如果转换器链里没有 Mixin 的 transformer（或者顺序被换掉了），
 * 之前在类加载阶段注入的代码就被<b>整体抹掉</b>——不报错，也不恢复。</p>
 *
 * <p>而 {@code retransformClasses} 的目标由「实例 → 父类」决定。一个玩家对象
 * 对应的类链是 {@code ServerPlayer → Player → LivingEntity}：<b>正好全部都在
 * 被重写的范围里</b>。</p>
 *
 * <p>所以只要有任何一方对实体类做 retransform，我们挂在 {@code LivingEntity} 上
 * 的全部防护就会静默失效。这就是「明明写了守卫，却一点作用都没有」的原因。</p>
 *
 * <h2>为什么 {@code MinecraftServer} 是安全的</h2>
 * <ul>
 *   <li>它<b>不在</b>任何实体的继承链上，按「实体类 → LivingEntity」遍历永远碰不到它；</li>
 *   <li>它是整个服务端的根对象，任何针对它的 retransform 都会立刻炸掉整个游戏，
 *       没人会这么干；</li>
 *   <li>{@link TickEvent.ServerTickEvent} 由 Forge 在 {@code MinecraftServer.tickServer}
 *       里派发，是<b>事件总线</b>调用，不经过任何实体方法的字节码。</li>
 * </ul>
 *
 * <h2>它做什么</h2>
 * <ol>
 *   <li>对每个在线玩家，读三个互相独立的量：{@code getHealth()} 读数、
 *       同步槽存储值、{@code getMaxHealth()} 上限；</li>
 *   <li>三者出现矛盾（读数或槽远低于上限）就判定血量被外部压低；</li>
 *   <li>把血抬回上限，并清掉 {@code deathTime} / {@code dead} / 移除标记；</li>
 *   <li>把同步槽强制标脏，保证客户端收到修正后的血量。</li>
 * </ol>
 *
 * <p>本类<b>完全不依赖</b>任何实体类上的 Mixin，只用到 {@code Entity} 的公开方法与
 * 几个 AT 放开的字段。即使所有 Mixin 都被抹掉，它依然工作。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia")
public final class ServerAuthorityHandler {

    /** 诊断开关：{@code -Davaritia.ward.diag=true}。 */
    private static final boolean DIAG = Boolean.getBoolean("avaritia.ward.diag");

    /** 诊断日志节流：UUID → 上次打印的 tick。 */
    private static final Map<UUID, Long> DIAG_LAST = new ConcurrentHashMap<>();

    private ServerAuthorityHandler() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            try {
                maintain(player, now);
            } catch (Throwable t) {
                // 单个玩家出问题不该中断整轮
            }
        }
    }

    /**
     * 对单个玩家做一次权威维护。
     *
     * <p>顺序有依赖，不要调换：先判断是否受保护 → 再读三个量 → 再纠正。
     * 判定必须用「上限」当基准，因为它是最不可能被改动的量
     * （{@code getMaxHealth()} 在 1.20.1 是 {@code public final}）。</p>
     */
    private static void maintain(ServerPlayer player, long now) {
        if (!InfinityWard.hasFullSet(player)) {
            return;
        }

        // ★ 关键：先压制「外部记录值」。
        //
        // 有一类实现把 getHealth() 夹成 min(真值, 外部表里的递减值)。
        // 同步槽是好的（20.0），但读数一路掉到 0 —— 因为夹的是返回值。
        // 既然是 min，只要让外部表里的值 >= 真值，夹取就自己失效。
        // 这是纯数据结构维护，不碰方法体，所以不受 retransform 影响。
        committee.nova.mods.avaritia.ward.RecordSuppressor.suppress(player);

        // ★ 最高优先级：把佩戴者登记进外部的「排除名单」。
        //
        // 很多实现遍历目标时是这样跳过的：
        //     if (EXCLUDED.containsKey(t.getUUID())) continue;
        // 或整体短路：
        //     if (!EXCLUDED.containsKey(player.getUUID())) { attack(player); }
        //
        // 于是「不被打」不需要对抗任何伤害计算 —— 只要让那个 containsKey 成立。
        // 操作对象是一张 Map，是纯数据结构：不改方法体、不受字节码重定义影响、
        // 也不和对方抢写权。这与「削伤害」「补血量」是两个层面的做法：
        // 后两者在对方的计算链里争中间值，前者让整段处理逻辑根本不进入。
        committee.nova.mods.avaritia.ward.ExemptionRegistry.register(player);

        // ★ 身份完整性也必须在这里做一次。
        //
        // 原本它只挂在 LivingEvent.LivingTickEvent 上。但有一类实现会把
        // 「死亡计时激活时直接 return」插到实体 tick 的<b>最前面</b>，
        // 于是整段实体 tick 被跳过 —— 挂在实体 tick 上的所有守卫一起失联。
        //
        // 而「换掉对象头里的类指针」正是这类实现用来伪造死亡状态的手段：
        // 换成一个 getHealth() 常量 0、isDeadOrDying() 恒 true 的子类。
        // 这条路不经过任何伤害计算，只在对象头上写一次。
        //
        // 放到 MinecraftServer 的 tick 上，它就跳不掉了：
        // MinecraftServer 不在任何实体的继承链上，实体 tick 被跳过也影响不到它。
        committee.nova.mods.avaritia.ward.IdentityWard.verify(player);

        // ★ 同步数据对象也必须回到原版类。
        //
        // 「读一次血量就把夹紧值钉进槽里」那种实现，靠的是把 getEntityData()
        // 换成带累加器的子类。只补槽、只补表都会被下一次读取打回来，
        // 所以这里直接把对象头还原成原版类 —— 子类那段读取逻辑就不存在了。
        committee.nova.mods.avaritia.ward.IdentityWard.enforceVanillaSyncData(player);

        float reported = player.getHealth();
        float max = player.getMaxHealth();
        // ★ 关键：槽值走公开 API {@code entityData.get(DATA_HEALTH_ID)}。
        // 它是原版 getHealth() 内部用的那一条，不经过任何包装，
        // 所以「让 getHealth() 撒谎」的手法影响不到它。这才是真值。
        Float slot = HealthConsistency.storedHealth(player);

        boolean badDeath = player.deathTime > 0 || player.dead || player.isRemoved();
        // 上限是 public final，改不了，所以「远低于上限」就是不可信状态
        boolean badReported = max > 0.0F && reported < max - 0.01F;
        boolean badSlot = slot != null && max > 0.0F && slot < max - 0.01F;

        if (DIAG && (badReported || badSlot || badDeath)) {
            Long last = DIAG_LAST.get(player.getUUID());
            if (last == null || now - last >= 20L) {
                DIAG_LAST.put(player.getUUID(), now);
                Const.LOGGER.debug("[权威心跳] {} 读数={} 槽={} 上限={} deathTime={} dead={} 移除={}",
                        player.getName().getString(), reported, slot, max,
                        player.deathTime, player.dead, player.isRemoved());
            }
        }

        if (!badReported && !badSlot && !badDeath) {
            return;
        }

        // 只往槽里抬，不往低处写：避免和心泵互相拉扯
        if (slot == null || slot < max) {
            HealthConsistency.forceStore(player, max);
        }
        // setHealth 会走我们自己的写入守卫，被拦是正常的；
        // 槽已经由 forceStore 写好，这里只是尽量让读数也跟上。
        try {
            player.setHealth(max);
        } catch (Throwable ignored) {
            // 被 Mixin 拦下不算错误
        }
        player.deathTime = 0;
        player.hurtTime = 0;
        if (player.dead) {
            player.dead = false;
        }
        if (player.isRemoved()) {
            committee.nova.mods.avaritia.ward.ErasureWard.maintain(player);
        }

        // ★ 决定性的一步：直接把正确血量发给客户端。
        //
        // 客户端看到的血量完全由 ClientboundSetHealthPacket 决定。
        // 原版在 ServerPlayer.doTick() 里发它，值取自 getHealth() —— 也就是被夹的值。
        // 于是：读数被夹 → 低值下发 → 客户端 LocalPlayer 归零 → 弹死亡界面
        //      → 玩家点重生 → 请求回服务端 → 换实体 → 又进领域 → 循环。
        //
        // getHealth() 在 LivingEntity 上，改不动（Mixin 会被 retransform 抹掉）；
        // 但"发给客户端的值"我们可以直接决定。补发一个正确值即可。
        pushCorrectHealth(player, max);

        // 兜底再确认一次：如果 setHealth 被别的 Mixin 拦了，这里读回来仍是低值
        float after = player.getHealth();
        if (DIAG && after < max - 0.01F) {
            Const.LOGGER.debug("[权威心跳] {} 读数仍为 {}（槽={}），已强制向客户端补发 {}",
                    player.getName().getString(), after, HealthConsistency.storedHealth(player), max);
        }
    }

    /**
     * 强制把<b>正确血量</b>发给客户端。
     *
     * <h2>为什么必须发这个包</h2>
     * <p>客户端看到的血量<b>完全</b>由 {@code ClientboundSetHealthPacket} 决定。
     * 原版在 {@code ServerPlayer.doTick()} 里发它，值取自 {@code getHealth()}：</p>
     * <pre>
     * this.connection.send(new ClientboundSetHealthPacket(
     *         this.getHealth(),                 // ← 被外部夹住的值
     *         this.foodData.getFoodLevel(),
     *         this.foodData.getSaturationLevel()));
     * </pre>
     * <p>链路是：读数被夹 → 这个包带着低值下发 → 客户端 {@code LocalPlayer}
     * 血量归零 → <b>弹出死亡界面</b> → 玩家点重生 → 请求回到服务端
     * → {@code PlayerList.respawn()} 移除旧实体、造新实体 → 又进领域 → 又一轮。</p>
     *
     * <p>服务端其实从没判定过死亡（{@code dead} 一直是 false、
     * {@code deathTime} 一直是 0）。玩家之所以被"打死"，完全是这条链路造成的。</p>
     *
     * <h2>为什么这一层可靠</h2>
     * <p>它跑在 {@code MinecraftServer} 的 tick 事件上。{@code MinecraftServer}
     * 不在任何实体的继承链上，按「实体类 → LivingEntity」遍历永远碰不到它，
     * 因此不受 {@code retransformClasses} 影响。</p>
     *
     * <p>补发放在 Phase.END，晚于原版 {@code doTick()}，保证我们的值覆盖它。</p>
     */
    private static void pushCorrectHealth(ServerPlayer player, float max) {
        try {
            if (player.connection == null) {
                return;
            }
            var food = player.getFoodData();
            player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetHealthPacket(
                    max,
                    food.getFoodLevel(),
                    food.getSaturationLevel()));
            // 同时改写原版「值没变就不发包」的缓存，
            // 避免它下一 tick 又拿被夹的低值覆盖我们。
            if (LAST_SENT_HEALTH != null) {
                LAST_SENT_HEALTH.setFloat(player, max);
            }
        } catch (Throwable ignored) {
            // 发包失败不影响其它维护
        }
    }

    /** {@code ServerPlayer.lastSentHealth}，用于抑制原版的「重复值不发包」。 */
    private static final java.lang.reflect.Field LAST_SENT_HEALTH = findLastSentHealth();

    private static java.lang.reflect.Field findLastSentHealth() {
        for (var fi : committee.nova.mods.avaritia.ward.ReflectAccess.fieldsOf(ServerPlayer.class)) {
            if (fi.name().equals("lastSentHealth") || fi.name().equals("f_9012_")) {
                try {
                    var f = ServerPlayer.class.getDeclaredField(fi.name());
                    f.setAccessible(true);
                    return f;
                } catch (Throwable ignored) {
                    // 继续找
                }
            }
        }
        return null;
    }
}
