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
import committee.nova.mods.avaritia.ward.KillState;
import committee.nova.mods.avaritia.ward.StorageDrain;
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
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraftforge.common.ForgeMod;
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

import java.util.UUID;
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

    /**
     * 攻击距离加成。原版 {@code entity_reach} 基础约 3，加 520 后约 523 格，
     * 与永爱之刃主手持有时的攻击距离一致。只加攻击距离，不加挖掘距离。
     */
    private static final UUID ENTITY_REACH_UUID = UUID.fromString("91aeea56-376b-4498-935b-2f7f68070635");
    private static final double ENTITY_REACH_BONUS = 520.0D;

    public InfinitySwordItem() {
        super(ModToolTiers.INFINITY, 900, 0F, (new Properties())
                .rarity(ModRarities.COSMIC)
                .stacksTo(1)
                .fireResistant());
    }

    @Override
    public Multimap<Attribute, AttributeModifier> getAttributeModifiers(EquipmentSlot slot, ItemStack stack) {
        Multimap<Attribute, AttributeModifier> base = super.getAttributeModifiers(slot, stack);
        if (slot != EquipmentSlot.MAINHAND) {
            return base;
        }
        ImmutableMultimap.Builder<Attribute, AttributeModifier> builder = ImmutableMultimap.builder();
        builder.putAll(base);
        builder.put(ForgeMod.ENTITY_REACH.get(), new AttributeModifier(ENTITY_REACH_UUID,
                "Infinity sword entity reach", ENTITY_REACH_BONUS, AttributeModifier.Operation.ADDITION));
        return builder.build();
    }

    @Override
    public boolean onLeftClickEntity(ItemStack stack, Player player, Entity entity) {
        var level = player.level();
        var endlessDamage = ModConfig.isSwordAttackEndless.get();
        LivingEntity victim = this.resolveVictim(entity);
        if (!level.isClientSide && level instanceof ServerLevel serverLevel && victim != null) {
            if (committee.nova.mods.avaritia.ward.ExistenceSeverance.clearTarget(
                    serverLevel, player, victim, player.damageSources().source(ModDamageTypes.INFINITY, victim, player), this::die)) {
                return true;
            }
            var damageSource = player.damageSources().source(ModDamageTypes.INFINITY, victim, player);
            // 自家女仆是明确豁免对象，必须在横扫、普通伤害和必杀之前拦截。
            if (WardGuard.isOwnedMaid(player, victim)) {
                return true;
            }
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

            // 外置血池分支必须早于旧伤害/强制收尾：一旦旧链先登记了强制移除，
            // 这条路径的“只调用目标自身 die”就不再成立。
            if (committee.nova.mods.avaritia.ward.ExternalHealthDrain.tryAttack(victim, damageSource)) {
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
     * <h3>判据（统一走 {@link KillState}）</h3>
     * <ul>
     *   <li>{@code isRemoved()} —— 已经离场；</li>
     *   <li>{@code dead} / {@code isDeadOrDying()} / {@code deathTime > 0} —— 目标承认自己在死亡流程
     *       （<b>死亡动画与 Boss 尾杀演出都在此列</b>）；</li>
     *   <li>以及<b>死亡锁存</b>：一旦判定过"已解决"，短时间内不再被血量回填骗回"没干掉"。</li>
     * </ul>
     * <p>以上都不成立才说明遇到了硬骨头：它要么把血量藏在别处、要么把死亡判定接管了。
     * 此时才轮到超级攻击（严格分层、每层自证，见 {@link #superAttack}）。</p>
     */
    public void attackOne(LivingEntity victim, DamageSource source) {
        if (!ModConfig.isSwordAttackEndless.get()) {
            return;
        }

        Entity attacker = source.getEntity();
        if (attacker instanceof Player player && WardGuard.isOwnedMaid(player, victim)) {
            return;
        }

        // External health stores take ownership before the legacy force-death path.
        // True means handled or safely declined; never fall through to forced removal.
        if (committee.nova.mods.avaritia.ward.ExternalHealthDrain.tryAttack(victim, source)) {
            return;
        }

        // ★ 自己人豁免：无尽四件套佩戴者绝不参与必杀。
        //
        // A 方案放行后，hasFullSet 不再识别 MaidSpell 女仆；这里保留“穿套自己人”豁免，
        // 并由前面的 owner 检查独立保证自家 TLM 女仆不会被杀。
        // 玩家专属分支仍在 onLeftClickEntity 处理。
        //
        // 2026-11-20 事故：MaidSpell TLM 女仆在 1 点地板被退场、与本模组血量防护冲突。
        // A 方案已在 InfinityWard.hasFullSet 放行这些女仆；这里仍由前面的 owner 检查单独豁免自家女仆。
        try {
            if (committee.nova.mods.avaritia.ward.InfinityWard.hasFullSet(victim)) {
                return;
            }
        } catch (Throwable ignored) {
            // 判定失败不拦攻击
        }

        // 统一判定：是否已经在死亡流程（含死亡演出/锁存）
        boolean resolved = KillState.of(victim) == KillState.RESOLVED;

        if (!resolved && ModConfig.killSuperAttack.get()) {
            // ★ 超级攻击：严格分层，每层自证，成功即停
            resolved = this.superAttack(victim, source);
        }

        if (resolved) {
            // 只记账，不补移除：死亡流程（含 Boss 的尾杀演出）由目标自己走。
            // 需要强制移除的只有「血空了却完全不认死」的目标，那条路径由
            // superAttack 的 finishNaturally 内部处理。
            KillState.latch(victim);
        } else if (ModConfig.killVerify.get()) {
            // 超级攻击没解决 → 回落跨 tick 回退管线（L2 走它自己的 hurt 入口、
            // L3 借它自己的读写函数把血写成 0，具体策略见 KillFallback）。
            KillFallback.begin(victim, source, this::die);
        }
    }



    /**
     * 超级攻击：一般攻击判定无效时的逐层加码。
     *
     * <h3>严格分层：每层自证，成功即停</h3>
     * <p>每层执行后都要回答「<b>我这一层到底做成没有</b>」——判据是<b>本地读写闭环</b>
     * （写前读一次、写后再读一次），不是去猜目标的状态：</p>
     *
     * <table border="1">
     *   <tr><th>层</th><th>手段</th><th>自证（做成没有）</th><th>成功之后</th></tr>
     *   <tr>
     *     <td>L1</td>
     *     <td>{@link SuperAttack#execute}：归零配额闸门 + 反复写 0</td>
     *     <td>{@code before > 0 && after <= 0}（血是我们推空的）</td>
     *     <td><b>停</b>：不碰存储层、不动上限</td>
     *   </tr>
     *   <tr>
     *     <td>L2</td>
     *     <td>{@link StorageDrain#apply}：把「以目标为键的容器数值」清零<br>
     *         （真实血量存在 {@code Map<Entity, Float>} 这类容器里的目标）</td>
     *     <td>容器值确实从 {@code > 0} 变成 {@code 0}</td>
     *     <td><b>停</b>：不动上限</td>
     *   </tr>
     *   <tr>
     *     <td>L3</td>
     *     <td>{@link InfinityStrike#execute}：压上限 + 治疗抑制</td>
     *     <td>只算"辅助成功"，<b>不产生"解决"</b></td>
     *     <td>继续 L4</td>
     *   </tr>
     *   <tr>
     *     <td>L4</td>
     *     <td>{@link #die}：判死 + 结算</td>
     *     <td>{@link KillState#of} == RESOLVED</td>
     *     <td>返回真实结果</td>
     *   </tr>
     * </table>
     *
     * <h3>为什么每层前后都要判一次</h3>
     * <p>目标可能<b>自己</b>在死亡流程里（例如死亡演出/尾杀阶段），此时任何后续层都可能打断它。
     * 所以每层之前先查 {@link KillState#of}，一旦 {@code RESOLVED} 立即停手；
     * 判过一次解决就 {@link KillState#latch 锁存}，避免演出期间血量回填被误判成"没干掉"。</p>
     *
     * <h3>为什么 L3（压上限）不产生"解决"</h3>
     * <p>压上限是有真实代价的：有一类实现会把「累计受伤」这类累加器在反序列化时按
     * {@code clamp(value, 0, getMaxHealth())} 夹一遍；上限被压成 0 之后，存档里那个大数会被夹回 0，
     * 表现是「死亡状态被保存、下次加载时血量回满、人卡在原地不消失」。
     * 所以它只做辅助，真正的"解决"只认 L1/L2 的血量自证与 L4 的判死结果。</p>
     *
     * @return 真实结果：{@code true} 表示已经解决（调用方据此进入移除流程），
     *         {@code false} 表示各层都没做成（调用方会回落到跨 tick 的 {@link KillFallback}）
     */
    private boolean superAttack(LivingEntity victim, DamageSource source) {
        // PreCheck：目标已经进了死亡流程（含死亡演出/锁存）→ 一层都不执行
        if (KillState.of(victim) == KillState.RESOLVED) {
            KillState.latch(victim);
            return true;
        }

        // ---- L0：削防护（清伤害吸收 / 保命效果 / 无敌帧 / 受击计时）----
        // 直写血量不需要它，但「借目标自己的伤害入口」(L2.5) 必须先把这些清掉，
        // 否则那一刀会被吸收或抗性吃掉。对 L1/L2 无副作用。
        try {
            InfinityStrike.prepare(victim);
        } catch (Throwable t) {
            Const.LOGGER.warn("超级攻击 L0: {} 削防护异常 —— {}: {}",
                    victim.getName().getString(),
                    t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
        }

        // ---- L0.5：血条推空（写它自己的累积伤害值）----
        // 血条进度 = (上限 − 累积值)/上限，与 health 无关；只写它自己的那个值，
        // 让它自己进入「血空了」的判定，不越权碰移除。
        try {
            committee.nova.mods.avaritia.ward.ExistenceDrain.drain(victim);
        } catch (Throwable t) {
            Const.LOGGER.warn("超级攻击 L0.5: {} 执行异常 —— {}: {}",
                    victim.getName().getString(),
                    t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
        }

        // ---- L1：表面血量（最轻的一层；自证 = 血是我们推空的）----
        float before = victim.getHealth();
        try {
            committee.nova.mods.avaritia.ward.SuperAttack.execute(victim);
        } catch (Throwable t) {
            Const.LOGGER.warn("超级攻击 L1: {} 执行异常 —— {}: {}",
                    victim.getName().getString(),
                    t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
        }
        if (KillState.of(victim) == KillState.RESOLVED) {
            KillState.latch(victim);
            return true;
        }
        if (before > 0.0F && victim.getHealth() <= 0.0F) {
            // L1 自证成功：写前有血、写后无血 —— 停，不碰存储层与上限
            Const.LOGGER.info("超级攻击: {} 命中 L1（表面血量）", victim.getName().getString());
            KillState.latch(victim);
            suppressHealingQuietly(victim);
            finishNaturally(victim, source);
            return true;
        }

        // ---- L2：存储层 / 访问器代理（自证 = 容器值被清零 / 代理调用后血量归零）----
        boolean cleared = false;
        try {
            // 两条分支：① 以目标为键的容器数值清零；② 借目标自己的 Operator/访问器写 0
            cleared = StorageDrain.apply(victim) || StorageDrain.applyProxy(victim);
        } catch (Throwable t) {
            Const.LOGGER.warn("超级攻击 L2: {} 执行异常 —— {}: {}",
                    victim.getName().getString(),
                    t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
        }
        if (cleared) {
            Const.LOGGER.info("超级攻击: {} 命中 L2（存储容器/访问器代理）", victim.getName().getString());
            KillState.latch(victim);
            suppressHealingQuietly(victim);
            finishNaturally(victim, source);
            return true;
        }
        if (KillState.of(victim) == KillState.RESOLVED) {
            KillState.latch(victim);
            return true;
        }

        // ---- L2.5：借目标自己的伤害入口（有的目标只认自己的 hurt 流程）----
        // 与 KillFallback 的 L2 同手段：prepare 已在 L0 做过，这一刀不会被吸收/无敌帧吃掉。
        try {
            victim.hurt(source, Float.MAX_VALUE);
        } catch (Throwable t) {
            Const.LOGGER.warn("超级攻击 L2.5: {} 执行异常 —— {}: {}",
                    victim.getName().getString(),
                    t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
        }
        if (victim.getHealth() <= 0.0F || KillState.of(victim) == KillState.RESOLVED) {
            Const.LOGGER.info("超级攻击: {} 命中 L2.5（借目标 hurt 入口）", victim.getName().getString());
            KillState.latch(victim);
            suppressHealingQuietly(victim);
            finishNaturally(victim, source);
            return true;
        }

        // ---- L3：压上限（辅助层；压上限本身不算"干掉"，不产生解决）----
        try {
            InfinityStrike.execute(victim);
        } catch (Throwable t) {
            Const.LOGGER.warn("超级攻击 L3: {} 执行异常 —— {}: {}",
                    victim.getName().getString(),
                    t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
        }
        if (KillState.of(victim) == KillState.RESOLVED) {
            KillState.latch(victim);
            return true;
        }

        // ---- L4：兜底判死 + 结算（最后手段：前面都没解决才走到这里）----
        Const.LOGGER.info("超级攻击: {} 走到 L4（兜底判死，前四层都没解决）", victim.getName().getString());
        this.die(victim, source);
        try {
            VanillaKill.awaitRemoval(victim);
        } catch (Throwable ignored) {
            // 补移除安排失败不影响本次击杀
        }
        boolean resolved = KillState.of(victim) == KillState.RESOLVED;
        if (resolved) {
            KillState.latch(victim);
        }
        return resolved;
    }

    /**
     * 血量已经打空之后的收尾 —— <b>优先让原版判死，不抢它的死亡流程</b>。
     *
     * <p>为什么不是直接 {@link #die}：{@code die()} 是我们自己的"判死 + 结算"，
     * 会绕过目标原版的死亡管线；对带死亡演出（尾杀）的 Boss，那等于抢在演出前面
     * 把死亡结算掉。这里改成先给它一次极小的 {@code hurt}——血量已经是 0，
     * 原版 {@code hurt} 内部就会走到它自己的 {@code die}，演出该播就播。</p>
     *
     * <p>只有一种情况才用 {@code die()} 兜底：<b>血确实空了，但它既不进死亡流程、
     * 也不认血量</b>（血量存在自定义容器里、原版判定完全不接管的目标）。
     * 这类目标不强制判死就永远不死，而"纯打血量"的承诺要求它必须死。</p>
     */
    private void finishNaturally(LivingEntity victim, DamageSource source) {
        try {
            // 血量已 0，这一次微伤只是把原版判死流程推一下
            victim.hurt(source, Float.MIN_VALUE);
        } catch (Throwable ignored) {
            // 目标拦截 hurt：交给下面的兜底判断
        }
        // 判据必须是「真的走了死亡流程」：die() 才会置 dead、移除才会置 removed。
        // 不能用 isDeadOrDying / KillState——health 已经是 0，它们恒为真，会把
        // 「根本没进死亡流程」误判成「已解决」，兜底判死就永远不会执行。
        if (victim.dead || victim.isRemoved()) {
            return;
        }
        // 血空但没走死亡流程 → 强制判死兜底；补移除一并安排
        this.die(victim, source);
        try {
            VanillaKill.awaitRemoval(victim);
        } catch (Throwable ignored) {
            // 移除安排失败不影响本次击杀
        }
    }

    /** 登记治疗抑制（防打空后回血）；失败不影响主流程。 */
    private static void suppressHealingQuietly(LivingEntity victim) {
        try {
            InfinityStrike.suppressHealing(victim);
        } catch (Throwable ignored) {
            // 抑制登记失败不影响击杀
        }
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
        if (pSource.getEntity() instanceof Player player && WardGuard.isOwnedMaid(player, victim)) {
            return false;
        }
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
            // 判死之后先把外部复活登记摘掉：这类「不死保险」用独立线程硬塞实体回世界，
            // 不走加入事件，事件闸门看不到它。表空后线程自动空转。
            try {
                committee.nova.mods.avaritia.ward.ResurrectTablePurge.purge(victim);
            } catch (Throwable ignored) {
                // 摘表失败不影响本次结算
            }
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

            // 登记死亡演出观测：不按固定 tick 数收尾，而是看目标自己的进度。
            // 只要 deathTime 还在推进就一直等；脚本式死亡给固定长窗口；
            // 只有演出停滞/拒绝死亡/超过绝对上限才补完移除（见 DeathWatchPolicy）。
            //
            // ★ 开闸为什么不在 die() 里做（2026-11-20 事故复盘）：
            //   这里曾经无条件调 DeathGateOpener.open(victim)，而 open() 的验证方式是
            //   「写开关 → 真调一次 remove(KILLED) → 看实体有没有被移走」。对普通生物
            //   （僵尸/女仆妖精），终焉图书馆注入的 setSkipDropExperience 被误认成死亡闸，
            //   验证性 remove 直接把实体删了——判死广播（byte 3）刚发出去，动画 20 tick
            //   还没走，客户端只收到删实体包：没有冒红、没有倒地、没有消失动画。
            //
            //   开闸的正确时机是「它自己确实不推进了」之后，也就是 VanillaKill.tick
            //   的 FINISH 分支。那里会在补完前先开闸；正常演出永远走不到那一步。
            try {
                committee.nova.mods.avaritia.ward.VanillaKill.awaitRemoval(victim);
            } catch (Throwable ignored) {
                // 登记失败不影响结算
            }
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
            // 仅在实体清除关闭时，普通/杀戮模式决定原AoE的目标筛选。
            boolean killMode = isActive(heldItem, "infinity_sword_kill");

            // 实体清除开关开启时，整条右键范围路径由清除逻辑接管；不再继续执行 AoE。
            // 关闭时才走原有右键共享/普通范围攻击及其普通/杀戮模式筛选。
            if (ModConfig.killExistenceSeverance.get()) {
                clearRightClickRange((ServerLevel) level, player);
            } else if (ModConfig.swordRightClickKill.get()) {
                // ★ 右键共享左键攻击逻辑。
                //
                // 回调只对<b>非玩家生物</b>生效（这一点由 aoeAttack 保证：
                // 它在 instanceof LivingEntity 分支里再排掉 Player）。
                // 掉落物、弹射物、经验球仍然走 aoeAttack 自己的 discard / hurt 分支，
                // 与开关关闭时逐字相同。
                //
                // 登记主体直达已由上方开关分支处理；此处仅执行原有 AoE。
                // 回调里先写伤害再判死，与左键的顺序一致。
                ToolUtils.aoeAttack(player, ModConfig.swordAttackRange.get(), ModConfig.swordRangeDamage.get(),
                        killMode, ModConfig.isSwordAttackLightning.get(), InfinitySwordItem::canHitInRange,
                        (victim, source) -> {
                            if (committee.nova.mods.avaritia.ward.ExternalHealthDrain.tryAttack(victim, source)) {
                                return;
                            }
                            this.hurt(victim, source, ModConfig.isSwordAttackEndless.get()
                                    ? Float.MAX_VALUE : this.getTier().getAttackDamageBonus());
                            this.attackOne(victim, source);
                        }, true);
            } else {
                // 开关关闭：完全走原有逻辑，一行都不变。
                ToolUtils.aoeAttack(player, ModConfig.swordAttackRange.get(), ModConfig.swordRangeDamage.get(),
                        killMode, ModConfig.isSwordAttackLightning.get(), InfinitySwordItem::canHitInRange,
                        null, true);
            }
            player.getCooldowns().addCooldown(heldItem.getItem(), 20);
        }
        level.playSound(player, player.getOnPos(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0f, 5.0f);
        return InteractionResultHolder.success(heldItem);
    }

    /** 实体清除模式接管右键范围：所有非玩家实体，不使用普通/杀戮模式筛选。 */
    private void clearRightClickRange(ServerLevel level, Player player) {
        committee.nova.mods.avaritia.ward.ExistenceSeverance.clearNearby(
                level, player, Math.max(1.0D, ModConfig.swordAttackRange.get()),
                InfinitySwordItem::canHitInRange, target -> {
                    var source = player.damageSources().source(ModDamageTypes.INFINITY, target, player);
                    this.die(target, source);
                });
    }

    /**
     * 剑右键范围（AoE 与实体清除）共用的目标筛选。
     *
     * <p>只排除配置里明确列出的实体类型，默认名单为空；不内置任何"安全类型"。
     * 左键直接攻击不走这里——黑名单只影响范围攻击。</p>
     */
    private static boolean canHitInRange(Entity entity) {
        return !ToolUtils.isSwordAoeExcluded(entity);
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
