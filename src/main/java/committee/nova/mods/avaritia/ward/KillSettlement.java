package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.ForgeEventFactory;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 寰宇剑的「击杀结算」层。
 *
 * <h3>为什么需要它</h3>
 * <p>寰宇剑的左键不走原版攻击管线：{@code onLeftClickEntity} 返回 {@code true}，
 * 把 {@code Player.attack} 在第 3 行就短路掉，之后 {@code LivingEntity.hurt} →
 * {@code LivingEntity.die} 那整条链一个字节都不会执行。血量是剑自己
 * {@code setHealth} 写下去的，死亡是剑自己 {@code die()} 判的。</p>
 *
 * <p>于是原版「告知系统」的两个出口全部丢失：</p>
 * <ul>
 *   <li>{@code ServerPlayer.awardKillScore} —— 里面调 {@code CriteriaTriggers.PLAYER_KILLED_ENTITY}。
 *       <b>这是全 Minecraft 唯一触发它的地方</b>，例如某条进度就挂了 55 个 criterion，
 *       原版「怪物猎人」全部依赖它。</li>
 *   <li>{@code LivingEntity.dropAllDeathLoot} —— 战利品表、装备掉落、抢夺附魔。</li>
 * </ul>
 *
 * <h3>本类的立场</h3>
 * <p><b>不迁就任何生物自己的结算实现。</b>不去凑 {@code LivingDeathEvent} 的取消语义，
 * 不去管某些模组自定义的箱子流程，也不管目标模组有没有把
 * {@code getDirectEntity} 写脏。剑就是剑，砍死了就是砍死了：</p>
 * <ul>
 *   <li>归属 —— 直接调 {@code awardKillScore} + {@code killedEntity}；</li>
 *   <li>掉落 —— 直接调原版 {@code dropFromLootTable} + {@code dropCustomDeathLoot}，
 *       跳过 {@code dropAllDeathLoot} 里那两道闸（{@code shouldDropLoot()} 与
 *       {@code doMobLoot} 规则），因为这类 BOSS 的 {@code shouldDropLoot()} 恒为
 *       {@code false}（它想自己塞箱子），而我们不陪它玩箱子。</li>
 * </ul>
 *
 * <h3>抢夺为什么自动生效</h3>
 * <p>{@code LootingEnchantFunction.run} 只做两件事：读 {@code KILLER_ENTITY}
 * 看是不是 {@code LivingEntity}，然后调 {@code LootContext.getLootingModifier()}。</p>
 * <pre>
 * getLootingModifier()
 *   → ForgeHooks.getLootingLevel(this_entity, killer_entity, damage_source)
 *   → EnchantmentHelper.getLootingLevel(killer)
 *   → EnchantmentHelper.getEnchantmentLevel(Enchantments.MOB_LOOTING, killer)
 *   → getItemEnchantmentLevel(ench, stack)   ← 被本模组 EnchantmentHelperMixin 接住
 *   → InitEnchantItem.getInitEnchantLevel → InfinitySwordItem 返回 10
 * </pre>
 * <p>所以只要让 {@code KILLER_ENTITY} 与 {@code LAST_DAMAGE_PLAYER} 都是玩家，
 * 抢夺 X 一行额外代码都不用写。</p>
 *
 * <h3>不碰什么</h3>
 * <ul>
 *   <li>不碰秒杀流程本身（{@link InfinityStrike} 与 {@code InfinitySwordItem.hurt} 原样不动）；</li>
 *   <li>不碰 {@code LivingDeathEvent} 的派发（FTB 任务靠它，照常）；</li>
 *   <li>不碰自己人（四件无尽甲）—— 那是 {@link WardGuard} 的职责，本类根本不会被调到。</li>
 * </ul>
 */
public final class KillSettlement {

    /**
     * 已结算过的实体：{@code UUID → 到期 gameTime}。
     *
     * <p>{@code die()} 在同一次攻击里可能被调两次（{@code hurt()} 末尾一次、
     * {@code onLeftClickEntity} 末尾一次），{@code dead = true} 已经能挡住第二次，
     * 但那是剑自己的字段写入，万一有别的模组在中间把它清回来就会双掉。
     * 这里用独立记录兜一层，代价只有一次 map 查找。</p>
     */
    private static final Map<UUID, Long> SETTLED = new ConcurrentHashMap<>();

    /** 结算标记保留时长（tick）。5 秒足够覆盖任何重试。 */
    private static final long SETTLE_TTL = 100L;

    /**
     * 「正在补跑子类死亡后处理」标记。
     *
     * <p>置位期间 {@code ForgeHooks.onLivingDeath} 会被 Mixin 强制返回 {@code true}，
     * 于是原版 {@code LivingEntity.die()} 主体立刻 return、事件不重复派发，
     * 但子类写在 {@code super.die()} 之后的代码（授予进度、生成战利品箱）照常执行。</p>
     *
     * <p>用 ThreadLocal 而不是静态布尔：服务端区块线程与主线程可能同时处理死亡。</p>
     */
    private static final ThreadLocal<Boolean> REPLAYING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private KillSettlement() {
    }

    /** 供 {@code ForgeHooksDeathMixin} 查询：当前是否在补跑子类死亡后处理。 */
    public static boolean isReplayingSubclassDeath() {
        return REPLAYING.get();
    }

    /**
     * 给一次「非原版」的击杀补上原版应有的全部结算。
     *
     * @param level  目标所在的服务端世界
     * @param victim 被打死的生物
     * @param killer 击杀者（通常是玩家；非玩家就只掉落不归属）
     * @param source 致死伤害源
     * @return true = 本次真的做了结算；false = 已结算过／前置条件不满足
     */
    public static boolean settle(ServerLevel level, LivingEntity victim,
                                 @Nullable LivingEntity killer, DamageSource source) {
        if (level == null || victim == null || source == null) {
            return false;
        }
        if (victim instanceof Player) {
            // 玩家不该由这条路径结算：自己人由 WardGuard 兜住，
            // 真被外人打死了也不该由我们发击杀分。
            return false;
        }

        UUID id = victim.getUUID();
        long now = level.getGameTime();
        // 顺手清理过期条目，避免 UUID 长期驻留
        SETTLED.entrySet().removeIf(e -> now > e.getValue());
        if (SETTLED.containsKey(id)) {
            return false;
        }
        SETTLED.put(id, now + SETTLE_TTL);

        // 补位复活闸：登记这次判死，窗口期内同类型同维度的「替身」进不了世界。
        // 到期时间在登记那一刻按当时的窗口配置固化（之后改配置不影响本条目）。
        RespawnGateWard.record(level, victim.getType(), now);

        Player player = killer instanceof Player p ? p : null;

        // 先把归属写进实体本身。后面两个掉落方法都读这两个字段：
        //   dropFromLootTable → if (hitByPlayer && this.lastHurtByPlayer != null) 才塞 LAST_DAMAGE_PLAYER
        //   LootingEnchantFunction → 靠 KILLER_ENTITY，ForgeHooks.getLootingLevel 也读 killer
        if (player != null) {
            victim.setLastHurtByPlayer(player);
            victim.setLastHurtByMob(player);
            victim.lastHurtByPlayerTime = 100;
        }

        credit(level, victim, killer, source, player);
        drop(victim, killer, source, player);
        awardExperience(level, victim, player);
        // 放在最后：与原版顺序一致（先 super.die() 做完原版的事，再跑子类后处理）。
        // 也避免某些 procedure 先 discard 掉实体、导致我们这边掷表拿不到实体。
        replaySubclassDeath(victim, source);

        return true;
    }

    // -------------------------------------------------- 补跑子类死亡后处理

    /**
     * 让目标自己的 {@code die()} 覆写跑一遍，但只跑「{@code super.die()} 之后」的部分。
     *
     * <h3>为什么必须这么做</h3>
     * <p>大量模组（MCreator 生成的一律如此）把「死亡后处理」写在自己的覆写里：</p>
     * <pre>
     * public void die(DamageSource source) {
     *     super.die(source);                    // 原版主体
     *     XxxDeathProcedure.execute(...);       // ← 授予进度、setblock 生成战利品箱
     * }
     * </pre>
     * <p>寰宇剑的 {@link #settle} 只补了「原版该做的事」，而这些<b>子类额外写的</b>
     * 后处理一行都不会跑。某些模组就是典型：
     * {@code defeat_druid}、{@code forever_night}、{@code defeat_cube}
     * 三个进度全部挂在各自实体的 {@code die()} 里授予，用左键砍永远拿不到。</p>
     *
     * <h3>怎么做到"只跑后半段"</h3>
     * <p>不能直接 {@code victim.die(source)}——那会把原版主体也重跑一遍：
     * 事件重复派发、击杀分重复发、掉落重复。<br>
     * 靠 {@link #REPLAYING} + {@link committee.nova.mods.avaritia.init.mixins.ForgeHooksDeathMixin}
     * 让 {@code ForgeHooks.onLivingDeath} 在这个窗口内恒返回 {@code true}，
     * 原版主体第一行就 return，剩下的子类代码照常执行。</p>
     *
     * <h3>防翻车</h3>
     * <ul>
     *   <li>只对 {@code Level} 为服务端实例时执行，客户端不参与；</li>
     *   <li>{@code finally} 一定复位标记，异常也不会卡住后续死亡；</li>
     *   <li>整个调用包在 try/catch 里：目标模组的后处理炸了不该让击杀流程失败。</li>
     * </ul>
     */
    private static void replaySubclassDeath(LivingEntity victim, DamageSource source) {
        if (!ModConfig.swordReplayDeathHook.get()) {
            return;
        }
        // 目标已经被移除（例如自己 discard 过），没有任何覆写可跑
        if (victim.isRemoved()) {
            return;
        }
        REPLAYING.set(Boolean.TRUE);
        try {
            victim.die(source);
        } catch (Throwable t) {
            // 目标模组的后处理异常不该中断我们的击杀流程
            org.apache.logging.log4j.LogManager.getLogger("Avaritia/KillSettlement")
                    .warn("补跑 {} 的死亡后处理时异常（已忽略）", victim.getType(), t);
        } finally {
            REPLAYING.set(Boolean.FALSE);
        }
    }

    // ------------------------------------------------------------------ 归属

    /**
     * 让系统知道「这个玩家杀了这个生物」。
     *
     * <p>两个调用缺一不可：</p>
     * <ul>
     *   <li>{@code killedEntity} —— {@code Entity} 默认返回 {@code true}，
     *       {@code Player} 覆写版会 {@code awardStat(Stats.ENTITY_KILLED)}；</li>
     *   <li>{@code awardKillScore} —— {@code ServerPlayer} 覆写版里才有计分板
     *       （{@code playerKillCount} / {@code totalKillCount}）与
     *       {@code CriteriaTriggers.PLAYER_KILLED_ENTITY}（森林之静 / 怪物猎人）。</li>
     * </ul>
     *
     * <p>{@code victim.deathScore} 是 {@code int} 且无初值，默认 {@code 0}，
     * 天然满足原版的 {@code >= 0} 条件；AT 已把它放开。</p>
     */
    private static void credit(ServerLevel level, LivingEntity victim, @Nullable LivingEntity killer,
                               DamageSource source, @Nullable Player player) {
        if (!ModConfig.swordForceCredit.get()) {
            return;
        }
        if (player == null) {
            return;
        }

        // 逐实体类型的击杀统计（Stats.ENTITY_KILLED），与原版 die() 同一位置调用
        player.killedEntity(level, victim);

        // 计分板 + PLAYER_KILLED_ENTITY（森林之静 / 怪物猎人 的唯一入口）
        if (victim.deathScore >= 0) {
            player.awardKillScore(victim, victim.deathScore, source);
        }
    }

    // ------------------------------------------------------------------ 掉落

    /**
     * {@code LivingEntity.shouldDropLoot()} 的反射句柄，按「类 → 方法」缓存。
     *
     * <p>缓存的是 {@code LivingEntity} 上那份声明；调用时靠 {@code Method.invoke}
     * 的虚分派拿到子类覆写结果。</p>
     */
    private static final Map<Class<?>, java.lang.reflect.Method> SHOULD_DROP_LOOT = new ConcurrentHashMap<>();

    /**
     * {@code shouldDropLoot()} 的两个可能名字。
     *
     * <p>开发环境（official 映射）叫 {@code shouldDropLoot}；
     * 生产环境 Forge 把类重映射成 SRG，叫 {@code m_6125_}。
     * 反射按字符串查找，必须两个都试——只写一个必然在另一半环境里
     * 抛 {@code NoSuchMethodException}，然后静默退化成「用默认掉落」，
     * 于是这类 BOSS 又变成双倍。</p>
     */
    private static final String[] SHOULD_DROP_LOOT_NAMES = {"shouldDropLoot", "m_6125_"};

    /**
     * 目标是否「愿意用默认方式掉落战利品」。
     *
     * <p>原版 {@code LivingEntity.shouldDropLoot()} 默认 {@code true}，
     * {@code Monster} 也覆写为 {@code true}；但<b>有一类 BOSS 普遍覆写成
     * {@code !bossDropChests}</b>——语义是「我的战利品不走默认掉落，我自己塞箱子」。</p>
     *
     * <p>返回 {@code false} 时我们不去掷默认掉落表，交给目标自己的 {@code die()} 覆写
     * （{@link #replaySubclassDeath} 会调它）。</p>
     *
     * <p>必须走反射：{@code shouldDropLoot()} 在 {@code LivingEntity} /
     * {@code Monster} / 各 BOSS 里都重写过，编译期直接调会绑到
     * {@code LivingEntity} 那份，拿不到子类的覆写结果。</p>
     *
     * @return true = 目标想用默认掉落；false = 目标自己负责掉落
     */
    private static boolean wantsDefaultLoot(LivingEntity victim) {
        java.lang.reflect.Method method = SHOULD_DROP_LOOT.get(victim.getClass());
        if (method == null) {
            for (String name : SHOULD_DROP_LOOT_NAMES) {
                try {
                    method = LivingEntity.class.getDeclaredMethod(name);
                    method.setAccessible(true);
                    SHOULD_DROP_LOOT.put(victim.getClass(), method);
                    break;
                } catch (NoSuchMethodException ignored) {
                    // 试下一个名字
                } catch (Throwable ignored) {
                    // setAccessible 被模块系统拒绝等情况，同样试下一个
                }
            }
        }
        if (method == null) {
            // 两个名字都找不到：版本/映射不匹配，保守地认为用默认掉落
            return true;
        }
        try {
            Object result = method.invoke(victim);
            return !(result instanceof Boolean b) || b;
        } catch (Throwable t) {
            // 反射调用失败不影响击杀主流程，退回默认掉落
            return true;
        }
    }

    /**
     * 补充战利品。
     *
     * <h3>分两种情况</h3>
     * <ol>
     *   <li><b>目标愿意走默认掉落</b>（绝大多数生物）—— 我们代替原版
     *       {@code dropAllDeathLoot} 掷一次表。之所以不直接调 {@code dropAllDeathLoot}，
     *       是因为它带 {@code doMobLoot} 与 {@code shouldDropLoot} 两道闸，
     *       而这里的判断已经做过，重复判断会让 {@code doMobLoot=false} 时出现行为差异。
     *       另外，剑自己的 {@code die()} 已经不再调 {@code dropAllDeathLoot}，
     *       所以这里不会双份。</li>
     *   <li><b>目标自己负责掉落</b>（这类 BOSS，{@code shouldDropLoot() == false}）——
     *       我们什么都不做。{@link #replaySubclassDeath} 会调它的 {@code die()}，
     *       由它自己把战利品塞进箱子 / 按自定义方式发放。</li>
     * </ol>
     *
     * <p>早期版本这里无条件绕过 {@code shouldDropLoot}，导致这类 BOSS
     * 既被我们掷了一份落地、又被 {@code replay} 触发塞了一份进箱子 —— 双倍。
     * 现在把决定权交回目标。</p>
     */
    private static void drop(LivingEntity victim, @Nullable LivingEntity killer,
                             DamageSource source, @Nullable Player player) {
        if (!ModConfig.swordForceLoot.get()) {
            return;
        }

        // 目标自己管掉落 → 让它的 die() 去发，我们不插手
        if (!wantsDefaultLoot(victim)) {
            return;
        }

        boolean hitByPlayer = player != null || victim.lastHurtByPlayerTime > 0;

        // 战利品表（含 looting_enchant → 抢夺 X）
        victim.dropFromLootTable(source, hitByPlayer);

        // 自定义死亡掉落：手上装备、Mob 覆写的特殊掉落
        int looting = ForgeHooks.getLootingLevel(victim, killer, source);
        victim.dropCustomDeathLoot(source, looting, hitByPlayer);
    }

    // ------------------------------------------------------------------ 经验

    private static void awardExperience(ServerLevel level, LivingEntity victim, @Nullable Player player) {
        if (!ModConfig.swordForceXp.get()) {
            return;
        }
        // 经验掉落同样受 doMobLoot 管辖，这里保持与原版一致
        if (!level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)) {
            return;
        }
        int reward = ForgeEventFactory.getExperienceDrop(victim, player, victim.getExperienceReward());
        if (reward <= 0) {
            return;
        }
        ExperienceOrb.award(level, victim.position(), reward);
    }

    // ------------------------------------------------------------------ 备用通道

    /**
     * 备用通道：绕过 {@code getLootTable()} 可能被改脏的情况，自己构造 LootParams 掷表。
     *
     * <p>正常路径（{@link #drop}）已经够用且更贴近原版；这个方法是为「{@code dropFromLootTable}
     * 被别的模组 mixin 拦掉」这类情况准备的兜底，调用方自己决定什么时候用。</p>
     */
    public static void forceDropByTable(ServerLevel level, LivingEntity victim,
                                        @Nullable LivingEntity killer, DamageSource source) {
        ResourceLocation tableId = victim.getLootTable();
        LootTable table = level.getServer().getLootData().getLootTable(tableId);
        if (table == LootTable.EMPTY) {
            return;
        }

        LootParams.Builder builder = new LootParams.Builder(level)
                .withParameter(LootContextParams.THIS_ENTITY, victim)
                .withParameter(LootContextParams.ORIGIN, victim.position())
                .withParameter(LootContextParams.DAMAGE_SOURCE, source)
                .withOptionalParameter(LootContextParams.KILLER_ENTITY, killer)
                .withOptionalParameter(LootContextParams.DIRECT_KILLER_ENTITY, killer)
                .withOptionalParameter(LootContextParams.LAST_DAMAGE_PLAYER,
                        killer instanceof Player p ? p : null);

        if (killer instanceof Player p) {
            builder = builder.withLuck(p.getLuck());
        }

        table.getRandomItems(builder.create(LootContextParamSets.ENTITY), (ItemStack stack) -> {
            ItemEntity item = victim.spawnAtLocation(stack);
            if (item != null) {
                item.setDeltaMovement(
                        (level.random.nextDouble() - level.random.nextDouble()) * 0.2D,
                        0.2D,
                        (level.random.nextDouble() - level.random.nextDouble()) * 0.2D);
            }
        });
    }

    // ------------------------------------------------------------------ 工具

    /** 玩家下线时清理，避免 UUID 长期驻留。 */
    public static void forget(UUID id) {
        SETTLED.remove(id);
    }

    /** 供调试：当前结算表大小。 */
    public static int settledCount() {
        return SETTLED.size();
    }
}
