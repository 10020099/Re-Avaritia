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

            // ★ 超级攻击：一次命中把血量彻底打空。
            //
            // 有一类实现对单次伤害设了硬上限并被命中冷却锁住，直接写 setHealth 只会
            // 掉一点点。但对它来说「配额闸门」是必需的——闸门归零时配额也会清零，
            // 于是「归零 + 写入」循环就能在同一 tick 内把血量推到底。
            //
            // 全程只用公开方法，不读私有字段、不改字节码、不认任何类名。
            // 关掉开关则整段不执行，攻击完全回到原来的流程。
            boolean drained = false;
            if (ModConfig.killSuperAttack.get()) {
                try {
                    drained = committee.nova.mods.avaritia.ward.SuperAttack.execute(victim);
                } catch (Throwable t) {
                    Const.LOGGER.warn("超级攻击: {} 执行异常 —— {}: {}",
                            victim.getName().getString(),
                            t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
                }
            }

            if (victim instanceof EnderDragon dragon) {
                dragon.hurt(dragon.head, damageSource, endlessDamage ? Float.MAX_VALUE : this.getTier().getAttackDamageBonus());
            } else if (victim instanceof Player pvp) {
                if (ToolUtils.isInfinite(pvp)) {
                     if(ModConfig.isSwordAttackExplode.get()) {
                         // 玩家身着无尽甲则只造成爆炸伤害
                         serverLevel.explode(player, pvp.getBlockX(), pvp.getBlockY(), pvp.getBlockZ(), 25.0F, Level.ExplosionInteraction.MOB);
                     }
                    return true;//直接返回
                } else {
                    this.hurt(victim, damageSource, endlessDamage ? Float.MAX_VALUE : this.getTier().getAttackDamageBonus());
                }

            } else {
                this.hurt(victim, damageSource, endlessDamage ? Float.MAX_VALUE : this.getTier().getAttackDamageBonus());
            }

            if (endlessDamage) {
                // ★ L1 验证：直写之后，目标的「真实血量」归零了吗？
                //
                // 不能只信 isDeadOrDying()。它是 `getHealth() <= 0 || dead`，
                // 而一个把 setHealth 覆写成空实现、把 getHealth 指向自己私有存储的目标，
                // getHealth() 永远是满的 → isDeadOrDying() 恒 false → 下面整个分支被跳过。
                // 表现就是「砍上去毫无反应，也砍不死」，而且不会有任何报错。
                //
                // 超级攻击已经把血量推到底的情况下，getHealth() 一定是 0，
                // 这里两个判据都会成立，不需要额外分支。
                boolean dead = drained
                        || victim.getHealth() <= 0.0F
                        || victim.isDeadOrDying();
                if (dead) {
                    // A 类五道手段：上限归零 + 当前归零 + 清吸收 + 清保命效果 + 治疗抑制。
                    // 顺序在 InfinityStrike 里定死了，不要在这里拆开调用。
                    InfinityStrike.execute(victim);
                    this.die(victim, damageSource);//修正设置死亡
                } else if (ModConfig.killVerify.get()) {
                    // 直写对这个目标无效 → 登记回退管线。
                    // L2（走它自己的 hurt 入口）与 L3（借它自己的读写函数把血写成 0）
                    // 在接下来的 tick 里接手，具体策略见 KillFallback。
                    KillFallback.begin(victim, damageSource, this::die);
                }
            }
            return true;
        }
        return false;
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
            if (isActive(heldItem, "infinity_sword_kill")) {
                ToolUtils.aoeAttack(player, ModConfig.swordAttackRange.get(), ModConfig.swordRangeDamage.get(), true, ModConfig.isSwordAttackLightning.get());
            } else {
                ToolUtils.aoeAttack(player, ModConfig.swordAttackRange.get(), ModConfig.swordRangeDamage.get(), false, ModConfig.isSwordAttackLightning.get());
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
