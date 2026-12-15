package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 寰宇剑的「一刀打死」血量手段集。
 *
 * <h3>为什么单独一个类</h3>
 * <p>无尽剑的 {@code hurt()} 是<b>完全自己实现</b>的——不走 {@code LivingEntity.hurt}，
 * 而是自己算伤害、自己 {@code setHealth}、自己 {@code die()}。这意味着：</p>
 * <ul>
 *   <li>原版伤害管线上的所有判定（抗性、护甲、附魔、护盾、无敌帧）<b>全部绕开</b>；</li>
 *   <li>但反过来，原版给的保护也不生效 —— 目标的金苹果护盾、抗性药水依然有效，
 *       因为那些只在"他自己掉血"时生效，而这把剑是直接改数值。</li>
 * </ul>
 * <p>所以必须在这里主动削掉目标的血量防护，一刀才会真的"死"。</p>
 *
 * <h3>五道手段（全部只碰血量语义，不碰实体存在性）</h3>
 * <table border="1">
 *   <caption>顺序有意义</caption>
 *   <tr><th>#</th><th>手段</th><th>为什么这个顺序</th></tr>
 *   <tr><td>A1</td><td>最大血量归零</td><td>放在当前血量之前：{@code setHealth} 内有
 *       {@code Mth.clamp(hp, 0, getMaxHealth())}，上限先归零，当前血量写 0 才自洽</td></tr>
 *   <tr><td>A2</td><td>清空伤害吸收</td><td>吸收值会优先抵扣伤害，不清就白打</td></tr>
 *   <tr><td>A3</td><td>清空无敌帧</td><td>上游原本设 {@code invulnerableTime = 20}，
 *       等于每次攻击后锁 1 秒，连击第二刀无效</td></tr>
 *   <tr><td>A4</td><td>清保命效果</td><td>抗性 V 可以把伤害压到 0，再生会把血补回来</td></tr>
 *   <tr><td>A5</td><td>治疗抑制</td><td>兜住"外部模组事后补血"，见 {@link #isHealingSuppressed}</td></tr>
 * </table>
 *
 * <h3>不管什么</h3>
 * <ul>
 *   <li>不做实体清除——那是 {@link ErasureWard} 的职责，方向相反；</li>
 *   <li>不越过 {@code LivingDeathEvent}——死亡仍由事件层决定是否取消，
 *       整合包里 37 个监听器（任务、掉落、复活）都要正常收到；</li>
 *   <li>不碰穿齐四件无尽甲的自己人——{@link HealthWard#guardMaxHealth} 会把上限拉回来。</li>
 * </ul>
 */
public final class InfinityStrike {

    /** 治疗抑制持续时间（tick）。3 秒足够覆盖任何"事后补救"。 */
    public static int HEAL_SUPPRESS_TICKS = 60;

    /** 被抑制治疗的实体 → 截止 gameTime。 */
    private static final Map<UUID, Long> HEAL_SUPPRESSED = new ConcurrentHashMap<>();

    /**
     * A4 要清掉的效果。
     *
     * <p>只清这几类，因为它们直接作用于血量：</p>
     * <ul>
     *   <li>抗性提升：伤害倍率直接变 0；</li>
     *   <li>生命恢复：把血补回来；</li>
     *   <li>伤害吸收：额外血条；</li>
     *   <li>抗火：免疫火焰与岩浆（无尽剑是直接改血，本身不受影响，但顺手清掉更彻底）；</li>
     *   <li>生命提升：提高上限，抵消 A1。</li>
     * </ul>
     *
     * <p><b>不清速度、跳跃、隐身等</b>——那些与"打死"无关，清了只是无谓削弱。</p>
     */
    private static final Set<net.minecraft.world.effect.MobEffect> PURGE_EFFECTS = Set.of(
            MobEffects.DAMAGE_RESISTANCE,
            MobEffects.REGENERATION,
            MobEffects.ABSORPTION,
            MobEffects.FIRE_RESISTANCE,
            MobEffects.HEALTH_BOOST
    );

    private InfinityStrike() {
    }

    /**
     * 攻击前削防护：清吸收 + 清保命效果 + 清无敌帧。
     *
     * <p>必须在伤害生效<b>之前</b>调用，否则这一刀会被吸收/抗性吃掉。</p>
     */
    public static void prepare(LivingEntity victim) {
        if (victim == null || victim.level().isClientSide()) {
            return;
        }
        // A2：伤害吸收清零
        if (victim.getAbsorptionAmount() > 0.0F) {
            victim.setAbsorptionAmount(0.0F);
        }
        // A4：清掉直接作用于血量的效果
        for (var effect : PURGE_EFFECTS) {
            if (victim.hasEffect(effect)) {
                victim.removeEffect(effect);
            }
        }
        // A3：清无敌帧与受击计时
        victim.invulnerableTime = 0;
        victim.hurtTime = 0;
    }

    /**
     * 致命一击：最大血量归零 + 当前血量归零 + 登记治疗抑制。
     *
     * <p>调用方随后自行调用 {@code die()}。这里不调 die，也不碰
     * {@code LivingDeathEvent}——死亡流程该由谁决定还是谁决定。</p>
     *
     * @return true = 已执行
     */
    public static boolean execute(LivingEntity victim) {
        if (victim == null || victim.level().isClientSide()) {
            return false;
        }
        if (victim.isRemoved()) {
            return false;
        }

        // A5：先登记抑制，防止后面任何一步触发的外来补血
        suppressHealing(victim);

        // ★ 血量已经归零时，不要再碰最大上限。
        //
        // 压上限是有代价的：有一类实现会把「累计受伤」这类累加器
        // 在反序列化时按 `clamp(value, 0, getMaxHealth())` 夹一遍。
        // 上限被压成 0 之后，存档里那个大数会被夹回 0 ——
        // 表现就是「死亡状态被保存、下次加载时血量回满、人卡在原地不消失」。
        // 既然当前血量已经是 0，归零的目的已经达到，压上限只会引入这个副作用。
        float current = victim.getHealth();
        if (Float.isFinite(current) && current <= 0.0F) {
            finish(victim);
            return true;
        }

        // A1：最大血量归零。
        // 必须是 baseValue —— getMaxHealth() 在 1.20.1 是 public final，没有 setMaxHealth。
        AttributeInstance maxHealth = victim.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(0.0D);
        }

        // 当前血量归零。此时上限已是 0，setHealth 的 clamp 不会把它夹回去。
        victim.setHealth(0.0F);

        finish(victim);
        return true;
    }

    /** 归零之后的收尾：清吸收、清无敌帧。不涉及最大上限。 */
    private static void finish(LivingEntity victim) {
        // 顺手清一次吸收与效果：防止在 setBaseValue → setHealth 之间
        // 有别的 tick 逻辑把血补回来
        victim.setAbsorptionAmount(0.0F);
        victim.invulnerableTime = 0;
    }

    // ------------------------------------------------------------ A5 治疗抑制

    /** 登记治疗抑制。 */
    public static void suppressHealing(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        long until = entity.level().getGameTime() + HEAL_SUPPRESS_TICKS;
        HEAL_SUPPRESSED.put(entity.getUUID(), until);
    }

    /**
     * 该实体的治疗是否被抑制。
     *
     * <p>由 {@link HealthWard} 的写入守卫调用：抑制期内<b>任何正向血量写入</b>都会被拒绝，
     * 负向（掉血）不拦。这样既能挡住"事后补血"，又不会让目标变成打不死的怪。</p>
     */
    public static boolean isHealingSuppressed(LivingEntity entity) {
        if (entity == null || entity.level() == null) {
            return false;
        }
        Long until = HEAL_SUPPRESSED.get(entity.getUUID());
        if (until == null) {
            return false;
        }
        if (entity.level().getGameTime() > until) {
            HEAL_SUPPRESSED.remove(entity.getUUID());
            return false;
        }
        return true;
    }

    public static void forget(UUID id) {
        HEAL_SUPPRESSED.remove(id);
    }
}
