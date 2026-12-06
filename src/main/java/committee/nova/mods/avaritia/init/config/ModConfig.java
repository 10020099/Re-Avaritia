package committee.nova.mods.avaritia.init.config;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModLoadingContext;

import java.util.List;

/**
 * Description:
 * @author cnlimiter
 * Date: 2022/5/17 15:04
 * Version: 1.0
 */
public class ModConfig {

    public static final ForgeConfigSpec COMMON;
    public static final ForgeConfigSpec CLIENT;
    public static final ForgeConfigSpec.BooleanValue hidePlayerArmor;

    public static final ForgeConfigSpec.BooleanValue isMergeMatterCluster;
    public static final ForgeConfigSpec.IntValue swordRangeDamage;
    public static final ForgeConfigSpec.IntValue swordAttackRange;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> swordAttackEntityBlacklist;
    public static final ForgeConfigSpec.BooleanValue isSwordAttackItemEntity;
    public static final ForgeConfigSpec.BooleanValue isSwordAttackProjectile;
    public static final ForgeConfigSpec.BooleanValue isSwordAttackLightning;
    public static final ForgeConfigSpec.BooleanValue isSwordAttackEndless;
    /**
     * 右键是否共享左键的攻击逻辑。
     *
     * <p>关闭时右键完全走原有流程（范围普通伤害）。开启后，范围内每个<b>非玩家生物</b>
     * 都会走与左键相同的必杀判定（含超级攻击分层）。</p>
     *
     * <p><b>默认关闭。</b>右键是范围攻击，开启后等于半径内所有生物一起秒，
     * 站在村子里右键一次就是屠村。这个代价必须由使用者主动选择。</p>
     *
     * <p>玩家、掉落物、弹射物、经验球不受本开关影响，永远保持原有行为。</p>
     */
    public static final ForgeConfigSpec.BooleanValue swordRightClickKill;
    public static final ForgeConfigSpec.IntValue subArrowDamage;
    public static final ForgeConfigSpec.IntValue axeChainCount;
    public static final ForgeConfigSpec.IntValue pickAxeBreakRange;
    public static final ForgeConfigSpec.IntValue shovelBreakRange;
    public static final ForgeConfigSpec.IntValue singularityTimeRequired;
    public static final ForgeConfigSpec.DoubleValue growthSoulFarmland;
    public static final ForgeConfigSpec.IntValue bladeSlashDamage;
    public static final ForgeConfigSpec.IntValue bladeSlashRadius;
    public static final ForgeConfigSpec.DoubleValue immortalItemEntitySpeed;
    public static final ForgeConfigSpec.DoubleValue immortalItemEntityRange;
    public static final ForgeConfigSpec.DoubleValue infinityElytraFlyingSpeed;
    public static final ForgeConfigSpec.DoubleValue infinityElytraFlyingRangeDamage;
    public static final ForgeConfigSpec.BooleanValue InfinityArmorNightVision;
    /**
     * 满饱食度也允许进食（无尽四件套佩戴者）。
     *
     * <p>无尽套恒定锁满饱食度，原版 {@code Item.use} 里的 {@code canEat} 判定
     * （{@code abilities.invulnerable || canAlwaysEat || needsFood()}）对佩戴者
     * 永远不成立——食物根本咬不下去。这不只是"吃不下"：原版进食链上的
     * <b>统计计数（{@code Stats.ITEM_USED}）、{@code CONSUME_ITEM} 进度触发器、
     * 食物效果（{@code addEatEffect}）、扣物品</b>全部在 {@code canEat} 之后，
     * 按食物种类计数加血上限的模组、靠吃东西完成的整合包任务全部被卡住。</p>
     *
     * <p>开启后对四件套佩戴者放行 {@code canEat}，其余原版结算原样走：
     * 饱食度数值本身由 {@code FoodData.eat} 的 {@code min(..., 20)} 封顶、
     * 恒为 20 不受影响。默认开启。</p>
     */
    public static final ForgeConfigSpec.BooleanValue InfinityEatWhenFull;
    public static final ForgeConfigSpec.DoubleValue bootSpeedBase;
    public static final ForgeConfigSpec.DoubleValue bootSpeedFlyingMultiplier;
    public static final ForgeConfigSpec.DoubleValue bootSpeedSwimmingMultiplier;
    public static final ForgeConfigSpec.DoubleValue bootSpeedSneakingMultiplier;
    public static final ForgeConfigSpec.DoubleValue bootSpeedBackwardMultiplier;
    public static final ForgeConfigSpec.DoubleValue bootSpeedStrafingMultiplier;
    public static final ForgeConfigSpec.DoubleValue bootSpeedSprintingMultiplier;


    public static final ForgeConfigSpec.BooleanValue enableProjectESingularityCountBoost;
    public static final ForgeConfigSpec.IntValue neutronPileEmc;
    public static final ForgeConfigSpec.IntValue blazeCubeEmc;
    public static final ForgeConfigSpec.IntValue vanillaTotemEmc;


    public static ForgeConfigSpec.IntValue MAX_CHANNELS_PRE_PLAYER;
    public static ForgeConfigSpec.IntValue MAX_PUBLIC_CHANNELS;
    public static ForgeConfigSpec.IntValue CHANNEL_FAST_UPDATE_RATE;
    public static ForgeConfigSpec.IntValue CHANNEL_FULL_UPDATE_RATE;

    public static final ForgeConfigSpec.BooleanValue isSwordAttackExplode;

    public static final ForgeConfigSpec.BooleanValue useAdvanceTooltips;

    // ---- 无尽套防护 / 回血 ----
    /** 回血总开关。 */
    public static final ForgeConfigSpec.BooleanValue wardRegenEnabled;
    /** 每次回血量（点）。配合间隔算速度。 */
    public static final ForgeConfigSpec.DoubleValue wardRegenAmount;
    /** 回血间隔（tick）。1 = 每 tick 都回。 */
    public static final ForgeConfigSpec.IntValue wardRegenInterval;
    /** 是否按最大血量百分比回血（开则每次回 maxHealth × percentage）。 */
    public static final ForgeConfigSpec.BooleanValue wardRegenUsePercent;
    /** 百分比模式下的每次回血比例。 */
    public static final ForgeConfigSpec.DoubleValue wardRegenPercent;

    // ---- 无尽套防护：机制开关 ----
    /**
     * <p>超级防御整合生命期防护；防位置锁定、防视角锁定、防视角锁定进阶、
     * 防遮挡及防复活闸分别提供独立开关。
     * 其余分层（血量 / 地板 / 清除 / 读数 / 领域 / 死亡态 / 掉落 / die 入口 / 上限 /
     * 权威 / 满血锁 / 身份 / 防踢 / 防缴械 / 客户端死亡界面 / 客户端修复 / 重生拦截 /
     * 效果 / 环境 / NBT / 能力 / kill 入口 / hurt 硬拦截 / 维度过渡 / 字节码守卫）
     * 全部跟随超级防御，配置文件里不再一一列出。</p>
     *
     * <p>优先级：JVM 参数 {@code -Davaritia.ward.<key>=false} &gt; 本配置文件 &gt; 默认值。
     * JVM 参数最高，是为了在不改配置文件的前提下做临时对照实验（每个分层仍可单独覆盖）。</p>
     */
    public static final ForgeConfigSpec.BooleanValue wardSuperDefense;
    /** 防位置锁定：防止外力把你固定在原地（位置回拉 / 速度清零 / 移速归零 / 非法位置 / 安全点回传）。默认关闭。 */
    public static final ForgeConfigSpec.BooleanValue wardMobility;
    /** 防视角锁定：外力不应替玩家转视角（客户端 + 服务端写守卫，含画面抖动/极端 FOV 抑制）。 */
    public static final ForgeConfigSpec.BooleanValue wardAim;
    /** 防视角锁定进阶：独立输入基准与镜头、插值和视野防护。 */
    public static final ForgeConfigSpec.BooleanValue wardAimCamera;
    /** Explicit capability:class#method compatibility exceptions; no default third-party entries. */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> wardAimAllow;
    /** 防遮挡：客户端过滤游戏中的大面积额外覆盖，独立于视角与超级防御。 */
    public static final ForgeConfigSpec.BooleanValue wardOcclusion;
    /** 可选放行规则：texture:资源、shader:资源、source:完整类名#方法，支持 *。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> wardOcclusionAllow;
    /** 补位复活截断闸：判死登记窗口期内，同类型同维度的替身实体进不了世界。默认关闭。 */
    public static final ForgeConfigSpec.BooleanValue wardRespawnGate;
    /** 补位复活闸的拦截窗口（秒）：登记时刻固化，中途改配置不影响已登记条目。1 ~ 86400（一天）。 */
    public static final ForgeConfigSpec.IntValue respawnGateWindowSeconds;
    /** 超级攻击：探测目标血量存储位置，直接写存储绕过它自己的伤害规则。 */
    public static final ForgeConfigSpec.BooleanValue killSuperAttack;
    /**
     * 实体清除：启用后接管寰宇剑左键命中与右键范围，清除所有非玩家实体。默认关闭。
     */
    public static final ForgeConfigSpec.BooleanValue killExistenceSeverance;

    /**
     * 供 {@code InfinityWard} 等读取某个开关。
     *
     * <p>分层的意义：{@code InfinityWard} 在类初始化时就会读开关，而那时本配置
     * <b>还没加载</b>。{@code ForgeConfigSpec} 的取值在未加载时会抛异常，
     * 所以这里统一 try-catch，拿不到就返回 {@code null} 表示「还不知道」，
     * 由调用方回落到默认值，等配置加载完成后再 {@code InfinityWard.refresh()} 一次。</p>
     *
     * @param key 开关 key（super_defense / mobility / aim / aim_camera / occlusion / respawn_gate）
     * @return 配置值；未加载或 key 未知时返回 {@code null}
     */
    public static Boolean wardSwitch(String key) {
        try {
            ForgeConfigSpec.BooleanValue value = switch (key) {
                case "super_defense" -> wardSuperDefense;
                case "mobility" -> wardMobility;
                case "aim" -> wardAim;
                case "aim_camera" -> wardAimCamera;
                case "occlusion" -> wardOcclusion;
                case "respawn_gate" -> wardRespawnGate;
                default -> null;
            };
            return value == null ? null : value.get();
        } catch (Throwable notLoaded) {
            return null;
        }
    }

    // ---- 击杀结算（左键秒杀的归属 / 掉落 / 经验） ----
    /** 强行归属：成就、进度、统计、计分板。 */
    public static final ForgeConfigSpec.BooleanValue swordForceCredit;
    /** 强行掉落：战利品表 + 装备掉落（抢夺附魔自动生效）。 */
    public static final ForgeConfigSpec.BooleanValue swordForceLoot;
    /** 强行补经验。 */
    public static final ForgeConfigSpec.BooleanValue swordForceXp;
    /** 补跑目标自己的 die() 覆写（授予进度、生成战利品箱等）。 */
    public static final ForgeConfigSpec.BooleanValue swordReplayDeathHook;

    // ---- 击杀回退（直写血量不生效时的后续手段） ----
    /**
     * L1：直写后验证。
     *
     * <p>开启后，一刀砍完会读一次 {@code getHealth()}。若目标血量没归零，判定它
     * 「血量不在原版槽里」，转入回退管线；关闭则退回旧行为（只对能被写死的目标生效）。</p>
     */
    public static final ForgeConfigSpec.BooleanValue killVerify;
    /** L2：走目标自己的 {@code hurt()} 入口，每 tick 一次，由它自己的冷却限速。 */
    public static final ForgeConfigSpec.BooleanValue killHurtFallback;
    /** L3：功能字段代理——借目标自己的读写函数把血量写成 0。真正的一击必杀。 */
    public static final ForgeConfigSpec.BooleanValue killProxy;
    /** L3 每个目标最多尝试多少个候选（字段 × key）。0 = 完全禁用 L3 的候选枚举。 */
    public static final ForgeConfigSpec.IntValue killProxyMaxAttempts;
    /** 整条回退管线的超时（秒）。到点仍未掉血就放弃并记日志。 */
    public static final ForgeConfigSpec.IntValue killFallbackTimeoutSeconds;

    static {
        final var client = new ForgeConfigSpec.Builder();
        client.comment("Avaritia Client Config");
        hidePlayerArmor = client.define("config.avaritia.hide_player_armor", false);

        final var common = new ForgeConfigSpec.Builder();
        common.comment("Avaritia Common Config");
        common.push("tools");
        isMergeMatterCluster = buildBoolean(common, "config.avaritia.is_merge_matter_cluster", true, "config.avaritia.is_merge_matter_cluster.tooltip");
        swordRangeDamage = buildInt(common, "config.avaritia.sword_range_damage", 10000, 100, 100000, "config.avaritia.sword_range_damage.tooltip");
        swordAttackRange = buildInt(common, "config.avaritia.sword_attack_range", 32, 8, 64, "config.avaritia.sword_attack_range.tooltip");
        swordAttackEntityBlacklist = common
                .comment("Entity type IDs excluded from sword right-click range attacks (both normal AoE and entity clearing), e.g. minecraft:zombie. Empty by default; nothing is excluded automatically. Does not affect direct attacks or the Infinity Totem.")
                .translation("config.avaritia.sword_attack_entity_blacklist")
                .defineListAllowEmpty("config.avaritia.sword_attack_entity_blacklist", List.<String>of(),
                        value -> value instanceof String id && id.contains(":") && ResourceLocation.tryParse(id) != null);
        isSwordAttackItemEntity = buildBoolean(common, "config.avaritia.is_sword_attack_item_entity", false, "config.avaritia.is_sword_attack_item_entity.tooltip");
        isSwordAttackProjectile = buildBoolean(common, "config.avaritia.is_sword_attack_projectile", false, "config.avaritia.is_sword_attack_projectile.tooltip");
        isSwordAttackLightning = buildBoolean(common, "config.avaritia.is_sword_attack_lightning", false, "config.avaritia.is_sword_attack_lightning.tooltip");
        isSwordAttackEndless = buildBoolean(common, "config.avaritia.is_sword_attack_endless", true, "config.avaritia.is_sword_attack_endless.tooltip");
        swordRightClickKill = buildBoolean(common, "config.avaritia.sword_right_click_kill", false, "config.avaritia.sword_right_click_kill.tooltip");
        subArrowDamage = buildInt(common, "config.avaritia.sub_arrow_damage", 10000, 100, 100000, "config.avaritia.sub_arrow_damage.tooltip");
        axeChainCount = buildInt(common, "Axe Chain Count", 64, 16, 128, "Chain number of endless axe cutting trees");
        pickAxeBreakRange = buildInt(common, "config.avaritia.pickaxe_break_range", 8, 2, 32, "config.avaritia.pickaxe_break_range.tooltip");
        shovelBreakRange = buildInt(common, "config.avaritia.shovel_break_range", 8, 2, 32, "config.avaritia.shovel_break_range.tooltip");
        singularityTimeRequired = buildInt(common, "config.avaritia.singularity_time_required", 240, 1, Integer.MAX_VALUE, "config.avaritia.singularity_time_required.tooltip");
        growthSoulFarmland = buildDouble(common, "config.avaritia.growth_soul_farmland", 0.8, 0.0, 1.0, "config.avaritia.growth_soul_farmland.tooltip");
        bladeSlashDamage = buildInt(common, "config.avaritia.blade_slash_damage", 200, 0, Integer.MAX_VALUE, "config.avaritia.blade_slash_damage.tooltip");
        bladeSlashRadius = buildInt(common, "config.avaritia.blade_slash_radius", 10, 5, 100, "config.avaritia.blade_slash_radius.tooltip");
        isSwordAttackExplode = buildBoolean(common,"config.avaritia.is_sword_attack_explode",true,"config.avaritia.is_sword_attack_explode.tooltip");
        common.pop();
        common.push("emc");
        enableProjectESingularityCountBoost = buildBoolean(common, "config.avaritia.enable_projecte_singularity_count_boost", true, "config.avaritia.enable_projecte_singularity_count_boost.tooltip");
        neutronPileEmc = buildInt(common, "config.avaritia.neutron_pile_emc", 512, 0, Integer.MAX_VALUE, "config.avaritia.neutron_pile_emc.tooltip");
        blazeCubeEmc = buildInt(common, "config.avaritia.blaze_cube_emc", 30568, 0, Integer.MAX_VALUE, "config.avaritia.blaze_cube_emc.tooltip");
        vanillaTotemEmc = buildInt(common, "config.avaritia.vanilla_totem_emc", 1000, 0, Integer.MAX_VALUE, "config.avaritia.vanilla_totem_emc.tooltip");
        common.pop();
        common.push("channel");
        MAX_CHANNELS_PRE_PLAYER = buildInt(common, "config.avaritia.max_channels_pre_player", 16, 4, 64, "config.avaritia.max_channels_pre_player.tooltip");
        MAX_PUBLIC_CHANNELS = buildInt(common, "config.avaritia.max_public_channels", 128, 32, 1024, "config.avaritia.max_public_channels.tooltip");
        CHANNEL_FAST_UPDATE_RATE = buildInt(common, "config.avaritia.channel_fast_update_rate", 1, 1, 40, "config.avaritia.channel_fast_update_rate.tooltip");
        CHANNEL_FULL_UPDATE_RATE = buildInt(common, "config.avaritia.channel_full_update_rate", 40, 20, 1200, "config.avaritia.channel_full_update_rate.tooltip");
        common.pop();
        common.push("misc");
        common.push("immortal item entity");
        immortalItemEntitySpeed = buildDouble(common, "config.avaritia.endless_item_entity_speed", 3, 1, 50, "config.avaritia.endless_item_entity_speed.tooltip");
        immortalItemEntityRange = buildDouble(common, "config.avaritia.endless_item_entity_range", 1000, 1, 10000, "config.avaritia.endless_item_entity_range.tooltip");
        common.pop();
        useAdvanceTooltips = buildBoolean(common, "config.avaritia.use_advance_tooltips", false, "config.avaritia.use_advance_tooltips.tooltip");
        infinityElytraFlyingSpeed = buildDouble(common, "config.avaritia.infinity_elytra_flying_speed", 1.5, 1, 10, "config.avaritia.infinity_elytra_flying_speed.tooltip");
        infinityElytraFlyingRangeDamage = buildDouble(common, "Infinity Elytra Flying Range Damage", 100, 0, 10000, "Infinity Elytra Flying Range Damage");
        InfinityArmorNightVision = buildBoolean(common, "Infinity Open or Off Night Vision", true, "Infinity Armor Night Vision");
        InfinityEatWhenFull = buildBoolean(common, "config.avaritia.infinity_eat_when_full", true, "config.avaritia.infinity_eat_when_full.tooltip");
        bootSpeedBase = buildDouble(common, "config.avaritia.boot_speed_base", 0.1, 0.01, 1.0, "config.avaritia.boot_speed_base.tooltip");
        bootSpeedFlyingMultiplier = buildDouble(common, "config.avaritia.boot_speed_flying_multiplier", 1.1, 0.1, 5.0, "config.avaritia.boot_speed_flying_multiplier.tooltip");
        bootSpeedSwimmingMultiplier = buildDouble(common, "config.avaritia.boot_speed_swimming_multiplier", 1.2, 0.1, 5.0, "config.avaritia.boot_speed_swimming_multiplier.tooltip");
        bootSpeedSneakingMultiplier = buildDouble(common, "config.avaritia.boot_speed_sneaking_multiplier", 0.1, 0.01, 1.0, "config.avaritia.boot_speed_sneaking_multiplier");
        bootSpeedBackwardMultiplier = buildDouble(common, "config.avaritia.boot_speed_backward_multiplier", 0.25, 0.01, 1.0, "config.avaritia.boot_speed_backward_multiplier.tooltip");
        bootSpeedStrafingMultiplier = buildDouble(common, "config.avaritia.boot_speed_strafing_multiplier", 0.45, 0.01, 1.0, "config.avaritia.boot_speed_strafing_multiplier");
        bootSpeedSprintingMultiplier = buildDouble(common, "config.avaritia.boot_speed_sprinting_multiplier", 0.2, 0.01, 1.0, "config.avaritia.boot_speed_sprinting_multiplier");
        common.pop();
        // 无尽套防护 / 回血：单独一节，方便在界面里成组显示
        common.push("ward");
        wardRegenEnabled = buildBoolean(common, "config.avaritia.ward_regen_enabled", true,
                "config.avaritia.ward_regen_enabled.tooltip");
        wardRegenInterval = buildInt(common, "config.avaritia.ward_regen_interval", 20, 1, 200,
                "config.avaritia.ward_regen_interval.tooltip");
        wardRegenAmount = buildDouble(common, "config.avaritia.ward_regen_amount", 1.0, 0.1, 100.0,
                "config.avaritia.ward_regen_amount.tooltip");
        wardRegenUsePercent = buildBoolean(common, "config.avaritia.ward_regen_use_percent", false,
                "config.avaritia.ward_regen_use_percent.tooltip");
        wardRegenPercent = buildDouble(common, "config.avaritia.ward_regen_percent", 5.0, 0.1, 100.0,
                "config.avaritia.ward_regen_percent.tooltip");
        common.pop();
        // 机制开关：生命期总闸与位置、视角、遮挡、复活闸分别配置。
        common.push("ward_switch");
        wardSuperDefense = buildBoolean(common, "config.avaritia.ward.super_defense", true,
                "config.avaritia.ward.super_defense.tooltip");
        wardMobility = buildBoolean(common, "config.avaritia.ward.mobility", false,
                "config.avaritia.ward.mobility.tooltip");
        wardAim = buildBoolean(common, "config.avaritia.ward.aim", true,
                "config.avaritia.ward.aim.tooltip");
        wardAimCamera = buildBoolean(common, "config.avaritia.ward.aim_camera", false,
                "config.avaritia.ward.aim_camera.tooltip");
        wardAimAllow = common.comment("Optional aim exceptions: rotation:class#method, camera:class#method, fov:class#method, observer:class#method. Supports *. camera:* disables advanced camera enforcement; empty by default.")
                .defineListAllowEmpty("aim_allow", List.<String>of(), value -> value instanceof String rule
                        && (rule.startsWith("rotation:") || rule.startsWith("camera:") || rule.startsWith("fov:") || rule.startsWith("observer:")));
        wardOcclusion = buildBoolean(common, "config.avaritia.ward.occlusion", false,
                "config.avaritia.ward.occlusion.tooltip");
        wardOcclusionAllow = common
                .comment("Optional anti-obstruction allow rules: texture:namespace:path, shader:namespace:path or source:fully.qualified.Class#method. Wildcard * is supported. Empty by default.")
                .defineListAllowEmpty("occlusion_allow", List.<String>of(),
                        value -> value instanceof String rule && !rule.isBlank()
                                && (rule.startsWith("texture:") || rule.startsWith("shader:") || rule.startsWith("source:")));
        wardRespawnGate = buildBoolean(common, "config.avaritia.ward.respawn_gate", false,
                "config.avaritia.ward.respawn_gate.tooltip");
        respawnGateWindowSeconds = buildInt(common, "config.avaritia.respawn_gate_window_seconds", 60, 1, 86400,
                "config.avaritia.respawn_gate_window_seconds.tooltip");
        killSuperAttack = buildBoolean(common, "config.avaritia.kill_super_attack", true,
                "config.avaritia.kill_super_attack.tooltip");
        killExistenceSeverance = buildBoolean(common, "config.avaritia.kill_existence_severance", false,
                "config.avaritia.kill_existence_severance.tooltip");
        common.pop();
        // 击杀结算：左键秒杀不走原版攻击管线，这三条决定要不要替它补齐原版结算
        common.push("kill_settlement");
        swordForceCredit = buildBoolean(common, "config.avaritia.sword_force_credit", true,
                "config.avaritia.sword_force_credit.tooltip");
        swordForceLoot = buildBoolean(common, "config.avaritia.sword_force_loot", true,
                "config.avaritia.sword_force_loot.tooltip");
        swordForceXp = buildBoolean(common, "config.avaritia.sword_force_xp", true,
                "config.avaritia.sword_force_xp.tooltip");
        swordReplayDeathHook = buildBoolean(common, "config.avaritia.sword_replay_death_hook", true,
                "config.avaritia.sword_replay_death_hook.tooltip");
        common.pop();
        // 击杀回退：直写血量对「自定义血量存储」的目标无效时的后续手段
        common.push("kill_fallback");
        killVerify = buildBoolean(common, "config.avaritia.kill_verify", true,
                "config.avaritia.kill_verify.tooltip");
        killHurtFallback = buildBoolean(common, "config.avaritia.kill_hurt_fallback", true,
                "config.avaritia.kill_hurt_fallback.tooltip");
        killProxy = buildBoolean(common, "config.avaritia.kill_proxy", true,
                "config.avaritia.kill_proxy.tooltip");
        killProxyMaxAttempts = buildInt(common, "config.avaritia.kill_proxy_max_attempts", 64, 0, 512,
                "config.avaritia.kill_proxy_max_attempts.tooltip");
        killFallbackTimeoutSeconds = buildInt(common, "config.avaritia.kill_fallback_timeout_seconds", 600, 5, 7200,
                "config.avaritia.kill_fallback_timeout_seconds.tooltip");
        common.pop();
        CLIENT = client.build();
        COMMON = common.build();
    }

    @SuppressWarnings("removal")
    public static void register() {
        ModLoadingContext.get().registerConfig(net.minecraftforge.fml.config.ModConfig.Type.COMMON, COMMON);
        ModLoadingContext.get().registerConfig(net.minecraftforge.fml.config.ModConfig.Type.CLIENT, CLIENT);
    }


    private static ForgeConfigSpec.BooleanValue buildBoolean(ForgeConfigSpec.Builder builder, String name, boolean defaultValue, String comment) {
        return builder.comment(comment).translation(name).define(name, defaultValue);
    }

    private static ForgeConfigSpec.IntValue buildInt(ForgeConfigSpec.Builder builder, String name, int defaultValue, int min, int max, String comment) {
        return builder.comment(comment).translation(name).defineInRange(name, defaultValue, min, max);
    }

    private static ForgeConfigSpec.DoubleValue buildDouble(ForgeConfigSpec.Builder builder, String name, double defaultValue, double min, double max, String comment) {
        return builder.comment(comment).translation(name).defineInRange(name, defaultValue, min, max);
    }

    private static ForgeConfigSpec.LongValue buildLong(ForgeConfigSpec.Builder builder, String name, long defaultValue, long min, long max, String comment) {
        return builder.comment(comment).translation(name).defineInRange(name, defaultValue, min, max);
    }

}
