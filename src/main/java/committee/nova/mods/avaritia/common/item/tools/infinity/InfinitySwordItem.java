package committee.nova.mods.avaritia.common.item.tools.infinity;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.api.iface.ISwitchable;
import committee.nova.mods.avaritia.api.iface.IToolTransform;
import committee.nova.mods.avaritia.api.iface.IUndamageable;
import committee.nova.mods.avaritia.api.iface.InitEnchantItem;
import committee.nova.mods.avaritia.common.entity.ImmortalItemEntity;
import committee.nova.mods.avaritia.init.config.ModConfig;
import committee.nova.mods.avaritia.init.registry.*;
import committee.nova.mods.avaritia.util.ToolUtils;
import committee.nova.mods.avaritia.ward.InfinityStrike;
import committee.nova.mods.avaritia.ward.KillFallback;
import committee.nova.mods.avaritia.ward.KillSettlement;
import committee.nova.mods.avaritia.ward.VanillaKill;
import committee.nova.mods.avaritia.ward.WardGuard;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraftforge.entity.PartEntity;
import net.minecraftforge.common.ForgeHooks;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Description:
 * @author cnlimiter
 * Date: 2022/4/2 19:41
 * Version: 1.0
 */
public class InfinitySwordItem extends SwordItem implements InitEnchantItem, ISwitchable, IUndamageable, IToolTransform {

    /**
     * 「本类的 die() 已经自带死亡事件」标记。
     *
     * <p>上游 1.4.2 的 {@link #die(LivingEntity, DamageSource)} 丢弃了
     * {@code ForgeHooks.onLivingDeath} 的返回值，导致事件被取消后仍然强制判死。
     * 本工程已在方法体内补上，并按原版语义处理取消。</p>
     *
     * <p><b>外部补丁必须先检查这个字段。</b>例如 Avaritia Guard 的
     * {@code ReDieDeathEventMixin} 会在 {@code die} 的 HEAD 再补发一次
     * {@code LivingDeathEvent}——源码已经补过的话，同一个事件就会发两次，
     * 任何监听者（任务、统计、掉落）都会结算两遍。</p>
     */
    public static final boolean NATIVE_DEATH_EVENT = true;

    public InfinitySwordItem() {
        super(ModToolTiers.INFINITY, 900, 0F, (new Properties())
                .rarity(ModRarities.COSMIC)
                .stacksTo(1)
                .fireResistant());
    }

    @Override
    public boolean onLeftClickEntity(ItemStack stack, Player player, Entity entity) {
        var level = player.level();
        var endlessDamage = ModConfig.isSwordAttackEndless.get();
        LivingEntity victim = this.resolveVictim(entity);
        if (!level.isClientSide && level instanceof ServerLevel serverLevel && victim != null) {
            var damageSource = player.damageSources().source(ModDamageTypes.INFINITY, victim, player);
            ToolUtils.sweepAttack(serverLevel, player, victim);//横扫

            // 玩家不参与必杀：自己人由 WardGuard 兜住，别人也该有活路。
            if (victim instanceof Player pvp) {
                if (ToolUtils.isInfinite(pvp)) {
                    if (ModConfig.isSwordAttackExplode.get()) {
                        // 玩家身着无尽甲则只造成爆炸伤害
                        serverLevel.explode(player, pvp.getBlockX(), pvp.getBlockY(), pvp.getBlockZ(), 25.0F, Level.ExplosionInteraction.MOB);
                    }
                    return true;//直接返回
                }
                // 非无尽甲玩家：照常受一次普通伤害，但绝不走必杀那条路
                this.hurt(victim, damageSource, endlessDamage ? Float.MAX_VALUE : this.getTier().getAttackDamageBonus());
                return true;
            }

            // ★ 第一层：一般攻击。
            //
            // 削防护（吸收/抗性/保命效果/无敌帧）在 hurt() 里由 InfinityStrike.prepare 完成，
            // 然后走原版伤害流程：写血量 → 目标自己判死 → 它自己调 die() → 掉落结算。
            //
            // 这一层是「弱」的一层，也是绝大多数生物唯一需要的一层。
            // 超级攻击不参与——普通怪不该为极少数目标付出代价。
            if (victim instanceof EnderDragon dragon) {
                dragon.hurt(dragon.head, damageSource, endlessDamage ? Float.MAX_VALUE : this.getTier().getAttackDamageBonus());
            } else {
                this.hurt(victim, damageSource, endlessDamage ? Float.MAX_VALUE : this.getTier().getAttackDamageBonus());
            }

            // ★ 第二层：判死 + 超级攻击 + 收尾。左键与右键共用同一个方法。
            this.attackOne(victim, damageSource);
            return true;
        }
        return false;
    }

    /**
     * 一次攻击的<b>后半段</b>：判死、必要时升级为超级攻击、最后交给收尾流程。
     *
     * <h3>它不负责写伤害</h3>
     * <p>伤害写入留在调用点，因为左键对末影龙有 {@code hurt(head, ...)} 的部位特判，
     * 对玩家有爆炸分支——这些都是"怎么打"，不是"打完怎么判"。
     * 本方法只回答一个问题：<b>这一刀之后，它算不算死了。</b></p>
     *
     * <h3>谁会调用它</h3>
     * <ul>
     *   <li>左键：{@link #onLeftClickEntity} 命中生物时；</li>
     *   <li>右键：{@link #use} 在「右键共享左键攻击逻辑」开关开启时，
     *       对范围内每个生物逐个调用（通过 {@link ToolUtils#aoeAttack}
     *       的生物命中回调）。</li>
     * </ul>
     *
     * <p>两条路走的是<b>同一个方法</b>，所以"一模一样"是结构保证的，
     * 不靠两份代码人工同步。</p>
     *
     * <h3>为什么玩家不在本方法内处理</h3>
     * <p>必杀对玩家代价太大（联机时等于一键清场），所以玩家分支留在两个调用点
     * 各自处理，本方法只接受生物。调用方必须先把 {@code Player} 排除掉。</p>
     *
     * <h3>判据为什么是三个</h3>
     * <ul>
     *   <li>{@code getHealth() <= 0}  —— 常规情况，血量被打空；</li>
     *   <li>{@code isDeadOrDying()}  —— 目标承认自己死了（血量可能被读成别的值）；</li>
     *   <li>{@code isRemoved()}      —— 已经离场（自己 discard 或被打飞了）。</li>
     * </ul>
     * <p>三者全为假才说明遇到了硬骨头：它要么把血量读数锁住、
     * 要么把死亡判定接管了。此时才轮到超级攻击。</p>
     */
    public void attackOne(LivingEntity victim, DamageSource source) {
        if (!ModConfig.isSwordAttackEndless.get()) {
            return;
        }

        boolean resolved = victim.getHealth() <= 0.0F
                || victim.isDeadOrDying()
                || victim.isRemoved();

        if (!resolved && ModConfig.killSuperAttack.get()) {
            // ★ 超级攻击。由弱到强逐层加码，能停就停。
            resolved = this.superAttack(victim, source);
        }

        if (resolved) {
            // 判死完毕。先给它自然死亡的时间：客户端已经收到死亡事件与倒地姿态，
            // 它自己走完就顺手清掉存档备份，走不完才由 VanillaKill 补刀。
            VanillaKill.awaitRemoval(victim);
        } else if (ModConfig.killVerify.get()) {
            // 超级攻击被关掉 → 退回原来的跨 tick 回退管线。
            // L2（走它自己的 hurt 入口）与 L3（借它自己的读写函数把血写成 0）
            // 在接下来的 tick 里接手，具体策略见 KillFallback。
            KillFallback.begin(victim, source, this::die);
        }
    }

    /**
     * 超级攻击：一般攻击判定无效时的逐层加码。
     *
     * <h3>层次为什么是这个顺序</h3>
     * <p>每一层都比上一层「更重」——代价更大、副作用更多、越难撤销。
     * 所以严格按「能停就停」的顺序排列：</p>
     *
     * <table border="1">
     *   <tr><th>层</th><th>手段</th><th>代价</th><th>什么时候不需要往下走</th></tr>
     *   <tr>
     *     <td>L1</td>
     *     <td>{@link SuperAttack#execute}：只推血量数字<br>
     *         （归零配额闸门 + 反复写 0）</td>
     *     <td>只碰当前血量，不动属性、不动上限</td>
     *     <td>血量真的归零了</td>
     *   </tr>
     *   <tr>
     *     <td>L2</td>
     *     <td>{@link InfinityStrike#execute}：压上限 + 归零 + 治疗抑制</td>
     *     <td><b>会把 {@code MAX_HEALTH} 的 baseValue 写成 0</b>，
     *         那是永久改动，救不回来</td>
     *     <td>L1 已归零，不需要动上限</td>
     *   </tr>
     *   <tr>
     *     <td>L3</td>
     *     <td>{@link #die}：判死 + 结算<br>
     *         （掉落 / 归属 / 经验 / 补跑子类后处理）</td>
     *     <td>绕过目标自己的死亡判定；之后还要靠
     *         {@link VanillaKill} 补移除</td>
     *     <td>—（最后一层，无论如何都执行）</td>
     *   </tr>
     * </table>
     *
     * <h3>为什么 L2 必须能被跳过</h3>
     * <p>压上限是有真实代价的。有一类实现会把「累计受伤」这类累加器在反序列化时
     * 按 {@code clamp(value, 0, getMaxHealth())} 夹一遍；上限被压成 0 之后，
     * 存档里那个大数会被夹回 0。表现就是「死亡状态被保存、下次加载时血量回满、
     * 人卡在原地不消失」。</p>
     *
     * <p>所以只要 L1 已经把血量推到 0，就绝不去碰上限。</p>
     *
     * @return 恒为 true：L3 无论如何都会执行，调用方据此进入移除流程
     */
    private boolean superAttack(LivingEntity victim, DamageSource source) {
        // ---- L1：只推血量数字。最轻的一层。 ----
        boolean drained;
        try {
            drained = committee.nova.mods.avaritia.ward.SuperAttack.execute(victim);
        } catch (Throwable t) {
            Const.LOGGER.warn("超级攻击 L1: {} 执行异常 —— {}: {}",
                    victim.getName().getString(),
                    t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
            drained = false;
        }

        // ---- L2：血量还没归零，才值得动上限。 ----
        if (!drained) {
            try {
                InfinityStrike.execute(victim);
            } catch (Throwable t) {
                Const.LOGGER.warn("超级攻击 L2: {} 执行异常 —— {}: {}",
                        victim.getName().getString(),
                        t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
            }
        }

        // ---- L3：判死 + 结算。最后一层。 ----
        //
        // 不能因为 L1「返回了 true」就认为目标认账：有的目标血量读数是假的
        // （硬下限 1.0），{@code getHealth() <= 0} 永远不成立，但它也永远不会自己死。
        // 所以这一层无条件执行——它是「让它死完」的保证，不是「让它死」的尝试。
        this.die(victim, source);
        return true;
    }

    private @Nullable LivingEntity resolveVictim(Entity entity) {
        if (entity instanceof LivingEntity livingEntity) {
            return livingEntity;
        }
        if (entity instanceof PartEntity<?> part && part.getParent() instanceof LivingEntity livingEntity) {
            return livingEntity;
        }
        return null;
    }

    public boolean hurt(LivingEntity victim, DamageSource pSource, float pAmount) {
        if (victim.level().isClientSide || victim.isDeadOrDying()) {
            return false;
        } else {

            // 攻击前先削掉血量防护：伤害吸收、抗性/再生/生命提升效果、无敌帧。
            // 必须在下面的 setHealth 之前，否则这一刀会被吸收或抗性吃掉。
            InfinityStrike.prepare(victim);

            if (victim.isMultipartEntity()) {
                for (Entity part :victim.getParts()) {
                    if (part instanceof PartEntity<?> partEntity && partEntity.getParent() == victim) {
                        part.hurt(pSource, pAmount);
                    }
                }
            }

            if (victim.isSleeping() && !victim.level().isClientSide) {
                victim.stopSleeping();
            }

            boolean flag = false;

            victim.setNoActionTime(0);
            victim.walkAnimation.setSpeed(1.5F);
            victim.lastHurt = pAmount;
            victim.invulnerableTime = 20;
            victim.getCombatTracker().recordDamage(pSource, pAmount);
            victim.setHealth(victim.getHealth() - pAmount);
            victim.gameEvent(GameEvent.ENTITY_DAMAGE);
            victim.hurtDuration = 10;
            victim.hurtTime = victim.hurtDuration;


            Entity entity1 = pSource.getEntity();
            if (entity1 != null) {
                if (entity1 instanceof LivingEntity livingentity1) {
                    if (!pSource.is(DamageTypeTags.NO_ANGER)) {
                        victim.setLastHurtByMob(livingentity1);
                    }
                }

                if (entity1 instanceof Player player1) {
                    victim.setLastHurtByPlayer(player1);
                    victim.lastHurtByPlayerTime = 100;
                } else if (entity1 instanceof net.minecraft.world.entity.TamableAnimal tamableEntity) {
                    if (tamableEntity.isTame()) {
                        LivingEntity livingentity2 = tamableEntity.getOwner();
                        if (livingentity2 instanceof Player player2) {
                            victim.setLastHurtByPlayer(player2);
                        } else {
                            victim.setLastHurtByPlayer(null);
                        }
                        victim.lastHurtByPlayerTime = 100;
                    }
                }
            }

            victim.level().broadcastDamageEvent(victim, pSource);

            if (!pSource.is(DamageTypeTags.NO_IMPACT)) {
                victim.hurtMarked = true;
            }

            if (entity1 != null && !pSource.is(DamageTypeTags.IS_EXPLOSION)) {
                double d0 = entity1.getX() - victim.getX();

                double d1;
                for (d1 = entity1.getZ() - victim.getZ(); d0 * d0 + d1 * d1 < 1.0E-4D; d1 = (Math.random() - Math.random()) * 0.01D) {
                    d0 = (Math.random() - Math.random()) * 0.01D;
                }

                victim.knockback(0.4F, d0, d1);
                if (!flag) {
                    victim.indicateDamage(d0, d1);
                }
            }

            if (victim.isDeadOrDying()) {
                this.die(victim, pSource);
            } else {
                SoundEvent soundevent = SoundEvents.GENERIC_HURT;
                victim.playSound(soundevent, 2F, victim.getVoicePitch());
            }

            boolean flag2 = true;
            victim.lastDamageSource = pSource;
            victim.lastDamageStamp = victim.level().getGameTime();

            if (victim instanceof ServerPlayer) {
                CriteriaTriggers.ENTITY_HURT_PLAYER.trigger((ServerPlayer) victim, pSource, pAmount, pAmount, flag);
            }

            if (entity1 instanceof ServerPlayer) {
                CriteriaTriggers.PLAYER_HURT_ENTITY.trigger((ServerPlayer) entity1, victim, pSource, pAmount, pAmount, flag);
            }

            return flag2;
        }
    }

    public void die(LivingEntity victim, DamageSource pDamageSource) {
        if (!victim.isRemoved() && !victim.dead) {
            // ★ 死亡事件的语义在此处被重新定义，改之前请先读完这一段。
            //
            // 原版是：`if (!ForgeHooks.onLivingDeath(this, source)) return;`
            // 也就是事件一被取消，后面的 awardKillScore / killedEntity / 掉落全部跳过。
            //
            // 但寰宇剑的左键根本不走原版管线（onLeftClickEntity 直接 return true，
            // 把 Player.attack 短路掉），血量是这里 setHealth 硬写的，不是 hurt 算出来的。
            // 如果照抄「取消就全放弃」，那么整合包里任何监听 LivingDeathEvent 的模组
            // （死亡替代 / 复活 / 无敌帧 / BOSS 保护 / 反作弊）都能让一次实打实的击杀
            // 变成「血量归零但没有任何人记这笔账」—— 表现就是成就进度不涨、掉落为零、
            // 实体卡在死亡状态被别的模组收尸。
            //
            // 所以这里把两件事拆开：
            //   1. LivingDeathEvent 照常派发（FTB Quests 这类按事件计数的模组要它）；
            //   2. 「击杀的记账」不再受事件结论影响，一律由 KillSettlement 补全。
            // 只有「自己人（四件无尽甲）复活」这一条仍然真正放弃结算。

            boolean cancelled = ForgeHooks.onLivingDeath(victim, pDamageSource);

            if (cancelled && WardGuard.shouldResurrect(victim)) {
                // 自己人：事件被取消 + 佩戴完整防护 → 真的不让他死
                if (victim.getHealth() <= 0.0F) {
                    victim.setHealth(1.0F);
                }
                return;
            }
            if (victim.isRemoved() || victim.dead) {
                return;
            }

            victim.setHealth(0.0F);

            if (victim.isSleeping()) {
                victim.stopSleeping();
            }

            if (!victim.level().isClientSide && victim.hasCustomName()) {
                Const.LOGGER.info("Named entity {} died: {}", this, victim.getCombatTracker().getDeathMessage().getString());
            }

            victim.dead = true;
            victim.getCombatTracker().recheckStatus();
            Level level = victim.level();
            if (level instanceof ServerLevel serverlevel) {
                // 归属 + 掉落 + 经验，全部由我们自己发。
                // createWitherRose 保持原样（它跟战利品无关，是凋灵特有效果）。
                LivingEntity credit = resolveKillCredit(victim, pDamageSource);
                KillSettlement.settle(serverlevel, victim, credit, pDamageSource);
                victim.gameEvent(GameEvent.ENTITY_DIE);
                this.createWitherRose(victim, credit);

                victim.level().broadcastEntityEvent(victim, (byte) 3);
            }

            victim.setPose(Pose.DYING);
        }
    }

    /**
     * 解析这次击杀该记在谁头上。
     *
     * <h3>为什么不能直接用 {@code victim.getKillCredit()}</h3>
     * <p>{@code getKillCredit()} 读的是实体自己记的
     * {@code lastHurtByMob} / {@code lastHurtByPlayer} 两个字段。
     * 而这两个字段<b>只在本类的 {@link #hurt} 里写</b>——也就意味着
     * 必须真的走过一次伤害流程才会有值。</p>
     *
     * <p>问题是秒杀路径不满足这个前提：</p>
     * <pre>
     * SuperAttack.execute(victim);   // 血先归零
     * → hurt(victim, ...)            // 第一行 isDeadOrDying() 已为 true，直接 return
     *                                 // → 归属字段一次都没写
     * → getKillCredit() == null
     * → KillSettlement.credit() 第一行 player == null 就退出
     * → CriteriaTriggers.PLAYER_KILLED_ENTITY 从不派发
     * → 目标模组挂在 player_killed_entity 上的进度全部拿不到
     * </pre>
     *
     * <h3>兜底判据为什么可靠</h3>
     * <p>伤害源是我们自己构造的：{@code DamageSources.source(INFINITY, victim, player)}。
     * 原版参数位置是 {@code (key, directEntity, causingEntity)}，
     * 而 {@code DamageSource} 的构造函数里</p>
     * <pre>
     * this.f_268569_ = p_270459_;   // 第 3 参（causingEntity）→ getEntity()
     * this.f_268595_ = p_270796_;   // 第 2 参（directEntity） → getDirectEntity()
     * </pre>
     * <p>所以 {@code getEntity()} 拿到的就是挥剑的玩家本人。</p>
     *
     * <h3>优先级</h3>
     * <ol>
     *   <li>实体自己记的归属（走完整伤害流程时最准确，会带上抢夺附魔等信息）；</li>
     *   <li>伤害源里的 {@code causingEntity}（秒杀路径的兜底，通常就是玩家）；</li>
     *   <li>都没有 → {@code null}，交回原逻辑，不编造击杀者。</li>
     * </ol>
     */
    private static @Nullable LivingEntity resolveKillCredit(LivingEntity victim, DamageSource source) {
        LivingEntity credit = victim.getKillCredit();
        if (credit != null) {
            return credit;
        }
        if (source != null && source.getEntity() instanceof LivingEntity causing) {
            // 别把自己记成击杀自己
            return causing == victim ? null : causing;
        }
        return null;
    }

    protected void createWitherRose(LivingEntity victim, @Nullable LivingEntity pEntitySource) {
        if (!victim.level().isClientSide) {
            boolean flag = false;
            if (pEntitySource instanceof WitherBoss) {
                BlockPos blockpos = victim.blockPosition();
                BlockState blockstate = Blocks.WITHER_ROSE.defaultBlockState();
                if (victim.level().isEmptyBlock(blockpos) && blockstate.canSurvive(victim.level(), blockpos)) {
                    victim.level().setBlock(blockpos, blockstate, 3);
                    flag = true;
                }


                if (!flag) {
                    ItemEntity itementity = new ItemEntity(victim.level(), victim.getX(), victim.getY(), victim.getZ(), new ItemStack(Items.WITHER_ROSE));
                    victim.level().addFreshEntity(itementity);
                }
            }

        }
    }

    @Override
    public @NotNull InteractionResultHolder<ItemStack> use(@NotNull Level level, Player player, @NotNull InteractionHand hand) {
        var heldItem = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            switchMode(level, player, hand, "infinity_sword_kill");
            return InteractionResultHolder.success(heldItem);
        }
        if (!level.isClientSide) {
            // 杀戮模式：打所有生物（含动物）；普通模式：只打敌对生物。
            // 这个区别与下面的开关无关，始终保留。
            boolean killMode = isActive(heldItem, "infinity_sword_kill");

            if (ModConfig.swordRightClickKill.get()) {
                // ★ 右键共享左键攻击逻辑。
                //
                // 回调只对<b>非玩家生物</b>生效（这一点由 aoeAttack 保证：
                // 它在 instanceof LivingEntity 分支里再排掉 Player）。
                // 掉落物、弹射物、经验球仍然走 aoeAttack 自己的 discard / hurt 分支，
                // 与开关关闭时逐字相同。
                //
                // 回调里先写伤害再判死，与左键的顺序一致：
                // 左键是 hurt() → attackOne()，这里也是 hurt() → attackOne()。
                ToolUtils.aoeAttack(player, ModConfig.swordAttackRange.get(), ModConfig.swordRangeDamage.get(),
                        killMode, ModConfig.isSwordAttackLightning.get(),
                        (victim, source) -> {
                            this.hurt(victim, source, ModConfig.isSwordAttackEndless.get()
                                    ? Float.MAX_VALUE : this.getTier().getAttackDamageBonus());
                            this.attackOne(victim, source);
                        });
            } else {
                // 开关关闭：完全走原有逻辑，一行都不变。
                ToolUtils.aoeAttack(player, ModConfig.swordAttackRange.get(), ModConfig.swordRangeDamage.get(),
                        killMode, ModConfig.isSwordAttackLightning.get());
            }
            player.getCooldowns().addCooldown(heldItem.getItem(), 20);
        }
        level.playSound(player, player.getOnPos(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0f, 5.0f);
        return InteractionResultHolder.success(heldItem);
    }


    @Override
    public boolean isDamageable(ItemStack stack) {
        return false;
    }

    @Override
    public int getEnchantmentValue(ItemStack stack) {
        return 0;
    }

    @Override
    public boolean isFoil(@NotNull ItemStack pStack) {
        return false;
    }

    @Override
    public boolean hasCustomEntity(ItemStack stack) {
        return true;
    }

    @Nullable
    @Override
    public Entity createEntity(Level level, Entity location, ItemStack stack) {
        return ImmortalItemEntity.create(ModEntities.IMMORTAL.get(), level, location, stack);
    }

    @Override
    public int getInitEnchantLevel(ItemStack stack, Enchantment enchantment) {
        return enchantment == Enchantments.MOB_LOOTING ? 10 : 0;
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable Level level, List<Component> tooltipComponents,
                                @NotNull TooltipFlag isAdvanced) {
        tooltipComponents.add(ModTooltips.INIT_ENCHANT.args(Enchantments.MOB_LOOTING.getFullname(10)).build());

        if (isActive(stack, "infinity_sword_kill")) {
            tooltipComponents.add(Component.translatable("tooltip.avaritia.sword_kill_mode.active").withStyle(net.minecraft.ChatFormatting.RED));
        }
    }
}
