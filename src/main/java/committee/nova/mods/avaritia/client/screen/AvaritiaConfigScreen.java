package committee.nova.mods.avaritia.client.screen;

import committee.nova.mods.avaritia.api.client.screen.component.UiInspector;
import committee.nova.mods.avaritia.init.config.ModConfig;
import committee.nova.mods.avaritia.init.registry.ModItems;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.ForgeConfigSpec;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * 无尽配置终端：左侧分组索引、中间配置流、右侧装备检视与分类分布。
 * 所有 58 项配置的键、默认值、范围、即时生效与关闭落盘行为均与原面板一致。
 */
public class AvaritiaConfigScreen extends Screen {
    // --- palette ---
    private static final int C_BG = 0xFF05090D;
    private static final int C_TEXT = 0xFFE9F3F1;
    private static final int C_MUTED = 0xFF8AA0A4;
    private static final int C_FAINT = 0xFF586C72;
    private static final int C_CYAN = 0xFF63ECFF;
    private static final int C_AMBER = 0xFFF2C266;
    private static final int C_WHITE = 0xFFFFFFFF;
    private static final int L_LINE = 0x247CD6E0;
    private static final int L_LINE_HI = 0x4D7CD6E0;

    private static final int STRIP_H = 16;
    private static final int MAX_DESC_LINES = 3;
    private static final double FRICTION = 0.92;
    private static final double MIN_VELOCITY = 0.1;

    private static final String[][] GROUP_DEFS = {
            {"ward", "防护矩阵", "无尽套守护与生命回复"},
            {"armor", "装备与移动", "无尽装备外观、飞行与移动参数"},
            {"arsenal", "寰宇剑与武器", "剑击、剑气、箭雨与攻击范围"},
            {"tools", "工具与奇点", "连锁挖掘、奇点与灵魂耕地"},
            {"emc", "EMC 与能量", "等价交换转化与 EMC 数值"},
            {"channel", "频道网络", "超立方体频道数量与同步频率"},
            {"flux", "追踪与提示", "永恒物品追踪与高级提示"},
            {"kill", "击杀回退", "直写验证、超级攻击与回退管线"}
    };
    private static final Map<String, String> KEY_GROUPS = buildKeyGroups();
    private static final Map<String, String> KEY_UNITS = buildKeyUnits();
    private static final Set<String> CORE_KEYS = Set.of("ward.super_defense", "kill_super_attack");
    private static final Set<String> WARN_KEYS = Set.of("ward.occlusion", "ward.respawn_gate", "sword_right_click_kill", "kill_existence_severance");

    private static final String[] PIECE_CN = {"头盔", "胸甲", "护腿", "靴子"};
    private static final String[] PIECE_EN = {"INFINITY HELMET", "INFINITY CHESTPLATE", "INFINITY PANTS", "INFINITY BOOTS"};
    private static final String[] PIECE_TAG = {"HELM", "CHEST", "LEGS", "BOOTS"};

    // Remember the viewport position for this client session only.
    private static int lastScrollOffset;

    private final Screen parent;
    private final List<ConfigEntry> configEntries = new ArrayList<>();
    private final List<SettingGroup> groups = new ArrayList<>();
    private final List<RowView> rows = new ArrayList<>();
    private final ScreenRectangle[] pieceRects = {
            new ScreenRectangle(0, 0, 0, 0), new ScreenRectangle(0, 0, 0, 0),
            new ScreenRectangle(0, 0, 0, 0), new ScreenRectangle(0, 0, 0, 0)
    };

    private int scrollOffset;
    private int maxScrollOffset;
    private int contentHeight;
    private double scrollVelocity;
    private long lastScrollTime;
    private boolean isDraggingScrollbar;
    @Nullable
    private ConfigEntry draggingEntry;
    private int dragSliderLeft;
    private int dragSliderWidth;
    private String activeGroupId = "ward";
    private String rawQuery = "";
    private String query = "";
    @Nullable
    private EditBox searchBox;
    private long resetFlashUntil;
    private long piecePulseUntil;
    private int selectedPiece = 1;
    @Nullable
    private ItemStack[] pieceStacks;

    private ScreenRectangle frame = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle strip = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle rail = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle work = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle deck = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle header = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle listView = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle footer = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle scrollbar = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle scrollbarHandle = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle resetRect = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle backRect = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle searchRect = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle searchInnerRect = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle deckVisor = new ScreenRectangle(0, 0, 0, 0);
    private ScreenRectangle deckStats = new ScreenRectangle(0, 0, 0, 0);
    private boolean showDeck;
    private int navTop;
    private int navItemHeight = 20;
    private int deckHeadY;
    private int deckNameY;
    private int deckPiecesHeadY;
    private int deckDistHeadY;
    private int deckDistTop;
    private int deckDistRows;

    public AvaritiaConfigScreen(Screen parent) {
        super(Component.translatable("title.avaritia.config.title"));
        this.parent = parent;
        initConfigEntries();
        buildGroups();
    }

    @Override
    public void added() {
        super.added();
        scrollOffset = lastScrollOffset;
        scrollVelocity = 0.0;
        lastScrollTime = 0;
        if (listView != null && font != null) {
            scrollOffset = Mth.clamp(scrollOffset, 0, maxScrollOffset);
            updateScrollbarHandle();
            updateWidgetPositions();
        }
    }

    @Override
    public void removed() {
        lastScrollOffset = scrollOffset;
        super.removed();
    }

    private void initConfigEntries() {
        addCategoryHeader("config.avaritia.category.tools");

        addBooleanEntry("is_merge_matter_cluster", ModConfig.isMergeMatterCluster,
                Component.translatable("config.avaritia.is_merge_matter_cluster.tooltip"),
                ModConfig.isMergeMatterCluster::set, ModConfig.isMergeMatterCluster);

        addIntEntry("sword_range_damage", ModConfig.swordRangeDamage, 100, 100000,
                Component.translatable("config.avaritia.sword_range_damage.tooltip"),
                ModConfig.swordRangeDamage::set, ModConfig.swordRangeDamage);

        addIntEntry("sword_attack_range", ModConfig.swordAttackRange, 8, 64,
                Component.translatable("config.avaritia.sword_attack_range.tooltip"),
                ModConfig.swordAttackRange::set, ModConfig.swordAttackRange);

        addBooleanEntry("is_sword_attack_item_entity", ModConfig.isSwordAttackItemEntity,
                Component.translatable("config.avaritia.is_sword_attack_item_entity.tooltip"),
                ModConfig.isSwordAttackItemEntity::set, ModConfig.isSwordAttackItemEntity);

        addBooleanEntry("is_sword_attack_projectile", ModConfig.isSwordAttackProjectile,
                Component.translatable("config.avaritia.is_sword_attack_projectile.tooltip"),
                ModConfig.isSwordAttackProjectile::set, ModConfig.isSwordAttackProjectile);

        addBooleanEntry("is_sword_attack_lightning", ModConfig.isSwordAttackLightning,
                Component.translatable("config.avaritia.is_sword_attack_lightning.tooltip"),
                ModConfig.isSwordAttackLightning::set, ModConfig.isSwordAttackLightning);

        addBooleanEntry("is_sword_attack_endless", ModConfig.isSwordAttackEndless,
                Component.translatable("config.avaritia.is_sword_attack_endless.tooltip"),
                ModConfig.isSwordAttackEndless::set, ModConfig.isSwordAttackEndless);

        // 右键共享左键的攻击逻辑。默认关闭——右键是范围攻击，
        // 开启后半径内所有生物一起走必杀结算，误伤代价很大。
        addBooleanEntry("sword_right_click_kill", ModConfig.swordRightClickKill,
                Component.translatable("config.avaritia.sword_right_click_kill.tooltip"),
                ModConfig.swordRightClickKill::set, ModConfig.swordRightClickKill);

        addIntEntry("sub_arrow_damage", ModConfig.subArrowDamage, 100, 100000,
                Component.translatable("config.avaritia.sub_arrow_damage.tooltip"),
                ModConfig.subArrowDamage::set, ModConfig.subArrowDamage);

        addIntEntry("axe_chain_count", ModConfig.axeChainCount, 16, 128,
                Component.translatable("config.avaritia.axe_chain_count.tooltip"),
                ModConfig.axeChainCount::set, ModConfig.axeChainCount);

        addIntEntry("pickaxe_break_range", ModConfig.pickAxeBreakRange, 2, 32,
                Component.translatable("config.avaritia.pickaxe_break_range.tooltip"),
                ModConfig.pickAxeBreakRange::set, ModConfig.pickAxeBreakRange);

        addIntEntry("shovel_break_range", ModConfig.shovelBreakRange, 2, 32,
                Component.translatable("config.avaritia.shovel_break_range.tooltip"),
                ModConfig.shovelBreakRange::set, ModConfig.shovelBreakRange);

        addIntEntry("singularity_time_required", ModConfig.singularityTimeRequired, 0, Integer.MAX_VALUE,
                Component.translatable("config.avaritia.singularity_time_required.tooltip"),
                ModConfig.singularityTimeRequired::set, ModConfig.singularityTimeRequired);

        addDoubleEntry("growth_soul_farmland", ModConfig.growthSoulFarmland, 0.0, 1.0,
                Component.translatable("config.avaritia.growth_soul_farmland.tooltip"),
                ModConfig.growthSoulFarmland::set, ModConfig.growthSoulFarmland);

        addIntEntry("blade_slash_damage", ModConfig.bladeSlashDamage, 0, Integer.MAX_VALUE,
                Component.translatable("config.avaritia.blade_slash_damage.tooltip"),
                ModConfig.bladeSlashDamage::set, ModConfig.bladeSlashDamage);

        addIntEntry("blade_slash_radius", ModConfig.bladeSlashRadius, 5, 100,
                Component.translatable("config.avaritia.blade_slash_radius.tooltip"),
                ModConfig.bladeSlashRadius::set, ModConfig.bladeSlashRadius);


        addCategoryHeader("config.avaritia.category.emc");

        addBooleanEntry("enable_projecte_singularity_count_boost", ModConfig.enableProjectESingularityCountBoost,
                Component.translatable("config.avaritia.enable_projecte_singularity_count_boost.tooltip"),
                ModConfig.enableProjectESingularityCountBoost::set, ModConfig.enableProjectESingularityCountBoost);

        addIntEntry("neutron_pile_emc", ModConfig.neutronPileEmc, 0, Integer.MAX_VALUE,
                Component.translatable("config.avaritia.neutron_pile_emc.tooltip"),
                ModConfig.neutronPileEmc::set, ModConfig.neutronPileEmc);

        addIntEntry("blaze_cube_emc", ModConfig.blazeCubeEmc, 0, Integer.MAX_VALUE,
                Component.translatable("config.avaritia.blaze_cube_emc.tooltip"),
                ModConfig.blazeCubeEmc::set, ModConfig.blazeCubeEmc);

        addIntEntry("vanilla_totem_emc", ModConfig.vanillaTotemEmc, 0, Integer.MAX_VALUE,
                Component.translatable("config.avaritia.vanilla_totem_emc.tooltip"),
                ModConfig.vanillaTotemEmc::set, ModConfig.vanillaTotemEmc);

        addCategoryHeader("config.avaritia.category.channel");

        addIntEntry("max_channels_pre_player", ModConfig.MAX_CHANNELS_PRE_PLAYER, 4, 64,
                Component.translatable("config.avaritia.max_channels_pre_player.tooltip"),
                val -> ModConfig.MAX_CHANNELS_PRE_PLAYER.set(val), ModConfig.MAX_CHANNELS_PRE_PLAYER);

        addIntEntry("max_public_channels", ModConfig.MAX_PUBLIC_CHANNELS, 32, 1024,
                Component.translatable("config.avaritia.max_public_channels.tooltip"),
                val -> ModConfig.MAX_PUBLIC_CHANNELS.set(val), ModConfig.MAX_PUBLIC_CHANNELS);

        addIntEntry("channel_fast_update_rate", ModConfig.CHANNEL_FAST_UPDATE_RATE, 1, 40,
                Component.translatable("config.avaritia.channel_fast_update_rate.tooltip"),
                val -> ModConfig.CHANNEL_FAST_UPDATE_RATE.set(val), ModConfig.CHANNEL_FAST_UPDATE_RATE);

        addIntEntry("channel_full_update_rate", ModConfig.CHANNEL_FULL_UPDATE_RATE, 20, 1200,
                Component.translatable("config.avaritia.channel_full_update_rate.tooltip"),
                val -> ModConfig.CHANNEL_FULL_UPDATE_RATE.set(val), ModConfig.CHANNEL_FULL_UPDATE_RATE);

        addCategoryHeader("config.avaritia.category.misc");

        addBooleanEntry("use_advance_tooltips", ModConfig.useAdvanceTooltips,
                Component.translatable("config.avaritia.use_advance_tooltips.tooltip"),
                ModConfig.useAdvanceTooltips::set, ModConfig.useAdvanceTooltips);

        addDoubleEntry("endless_item_entity_speed", ModConfig.immortalItemEntitySpeed, 1.0, 50.0,
                Component.translatable("config.avaritia.endless_item_entity_speed.tooltip"),
                ModConfig.immortalItemEntitySpeed::set, ModConfig.immortalItemEntitySpeed);

        addDoubleEntry("endless_item_entity_range", ModConfig.immortalItemEntityRange, 1.0, 10000.0,
                Component.translatable("config.avaritia.endless_item_entity_range.tooltip"),
                ModConfig.immortalItemEntityRange::set, ModConfig.immortalItemEntityRange);

        addDoubleEntry("infinity_elytra_flying_speed", ModConfig.infinityElytraFlyingSpeed, 1.0, 10.0,
                Component.translatable("config.avaritia.infinity_elytra_flying_speed.tooltip"),
                ModConfig.infinityElytraFlyingSpeed::set, ModConfig.infinityElytraFlyingSpeed);

        addDoubleEntry("infinity_elytra_flying_damage_range", ModConfig.infinityElytraFlyingRangeDamage, 0.0, 10000.0,
                Component.translatable("config.avaritia.infinity_elytra_flying_damage_range.tooltip"),
                ModConfig.infinityElytraFlyingRangeDamage::set, ModConfig.infinityElytraFlyingRangeDamage);

        // Hide the player's visible armor without unequipping it or changing its attributes.
        addBooleanEntry("hide_player_armor", ModConfig.hidePlayerArmor,
                Component.translatable("config.avaritia.hide_player_armor.tooltip"),
                ModConfig.hidePlayerArmor::set, ModConfig.hidePlayerArmor);

        addBooleanEntry("infinity_helmet_night_vision", ModConfig.InfinityArmorNightVision,
                Component.translatable("config.avaritia.infinity_helmet_night_vision.tooltip"),
                ModConfig.InfinityArmorNightVision::set, ModConfig.InfinityArmorNightVision);

        // 满饱食度也允许进食：放行 canEat，让统计/进度/效果/扣物品的完整进食链走通。
        addBooleanEntry("infinity_eat_when_full", ModConfig.InfinityEatWhenFull,
                Component.translatable("config.avaritia.infinity_eat_when_full.tooltip"),
                ModConfig.InfinityEatWhenFull::set, ModConfig.InfinityEatWhenFull);

        addDoubleEntry("boot_speed_base", ModConfig.bootSpeedBase, 0.01, 1.0,
                Component.translatable("config.avaritia.boot_speed_base.tooltip"),
                ModConfig.bootSpeedBase::set, ModConfig.bootSpeedBase);

        addDoubleEntry("boot_speed_flying_multiplier", ModConfig.bootSpeedFlyingMultiplier, 0.1, 5.0,
                Component.translatable("config.avaritia.boot_speed_flying_multiplier.tooltip"),
                ModConfig.bootSpeedFlyingMultiplier::set, ModConfig.bootSpeedFlyingMultiplier);

        addDoubleEntry("boot_speed_swimming_multiplier", ModConfig.bootSpeedSwimmingMultiplier, 0.1, 5.0,
                Component.translatable("config.avaritia.boot_speed_swimming_multiplier.tooltip"),
                ModConfig.bootSpeedSwimmingMultiplier::set, ModConfig.bootSpeedSwimmingMultiplier);

        addDoubleEntry("boot_speed_sneaking_multiplier", ModConfig.bootSpeedSneakingMultiplier, 0.01, 1.0,
                Component.translatable("config.avaritia.boot_speed_sneaking_multiplier.tooltip"),
                ModConfig.bootSpeedSneakingMultiplier::set, ModConfig.bootSpeedSneakingMultiplier);

        addDoubleEntry("boot_speed_backward_multiplier", ModConfig.bootSpeedBackwardMultiplier, 0.01, 1.0,
                Component.translatable("config.avaritia.boot_speed_backward_multiplier.tooltip"),
                ModConfig.bootSpeedBackwardMultiplier::set, ModConfig.bootSpeedBackwardMultiplier);

        addDoubleEntry("boot_speed_strafing_multiplier", ModConfig.bootSpeedStrafingMultiplier, 0.01, 1.0,
                Component.translatable("config.avaritia.boot_speed_strafing_multiplier.tooltip"),
                ModConfig.bootSpeedStrafingMultiplier::set, ModConfig.bootSpeedStrafingMultiplier);

        addDoubleEntry("boot_speed_sprinting_multiplier", ModConfig.bootSpeedSprintingMultiplier, 0.01, 1.0,
                Component.translatable("config.avaritia.boot_speed_sprinting_multiplier.tooltip"),
                ModConfig.bootSpeedSprintingMultiplier::set, ModConfig.bootSpeedSprintingMultiplier);

        // ---- 无尽套防护 / 回血 ----
        addCategoryHeader("config.avaritia.category.ward");

        addBooleanEntry("ward_regen_enabled", ModConfig.wardRegenEnabled,
                Component.translatable("config.avaritia.ward_regen_enabled.tooltip"),
                ModConfig.wardRegenEnabled::set, ModConfig.wardRegenEnabled);

        addIntEntry("ward_regen_interval", ModConfig.wardRegenInterval, 1, 200,
                Component.translatable("config.avaritia.ward_regen_interval.tooltip"),
                ModConfig.wardRegenInterval::set, ModConfig.wardRegenInterval);

        addDoubleEntry("ward_regen_amount", ModConfig.wardRegenAmount, 0.1, 100.0,
                Component.translatable("config.avaritia.ward_regen_amount.tooltip"),
                ModConfig.wardRegenAmount::set, ModConfig.wardRegenAmount);

        addBooleanEntry("ward_regen_use_percent", ModConfig.wardRegenUsePercent,
                Component.translatable("config.avaritia.ward_regen_use_percent.tooltip"),
                ModConfig.wardRegenUsePercent::set, ModConfig.wardRegenUsePercent);

        addDoubleEntry("ward_regen_percent", ModConfig.wardRegenPercent, 0.1, 100.0,
                Component.translatable("config.avaritia.ward_regen_percent.tooltip"),
                ModConfig.wardRegenPercent::set, ModConfig.wardRegenPercent);

        // ---- 无尽套防护：机制开关 ----
        addCategoryHeader("config.avaritia.category.ward_switch");

        addBooleanEntry("ward.super_defense", ModConfig.wardSuperDefense,
                Component.translatable("config.avaritia.ward.super_defense.tooltip"),
                ModConfig.wardSuperDefense::set, ModConfig.wardSuperDefense);

        addBooleanEntry("ward.mobility", ModConfig.wardMobility,
                Component.translatable("config.avaritia.ward.mobility.tooltip"),
                ModConfig.wardMobility::set, ModConfig.wardMobility);

        addBooleanEntry("ward.aim", ModConfig.wardAim,
                Component.translatable("config.avaritia.ward.aim.tooltip"),
                ModConfig.wardAim::set, ModConfig.wardAim);

        addBooleanEntry("ward.aim_camera", ModConfig.wardAimCamera,
                Component.translatable("config.avaritia.ward.aim_camera.tooltip"),
                ModConfig.wardAimCamera::set, ModConfig.wardAimCamera);

        addBooleanEntry("ward.occlusion", ModConfig.wardOcclusion,
                Component.translatable("config.avaritia.ward.occlusion.tooltip"),
                ModConfig.wardOcclusion::set, ModConfig.wardOcclusion);

        addBooleanEntry("ward.respawn_gate", ModConfig.wardRespawnGate,
                Component.translatable("config.avaritia.ward.respawn_gate.tooltip"),
                ModConfig.wardRespawnGate::set, ModConfig.wardRespawnGate);

        addIntEntry("respawn_gate_window_seconds", ModConfig.respawnGateWindowSeconds, 1, 86400,
                Component.translatable("config.avaritia.respawn_gate_window_seconds.tooltip"),
                ModConfig.respawnGateWindowSeconds::set, ModConfig.respawnGateWindowSeconds);

        // ---- 击杀回退（直写血量不生效时的后续手段）----
        addCategoryHeader("config.avaritia.category.kill_fallback");

        addBooleanEntry("kill_verify", ModConfig.killVerify,
                Component.translatable("config.avaritia.kill_verify.tooltip"),
                ModConfig.killVerify::set, ModConfig.killVerify);

        addBooleanEntry("kill_super_attack", ModConfig.killSuperAttack,
                Component.translatable("config.avaritia.kill_super_attack.tooltip"),
                ModConfig.killSuperAttack::set, ModConfig.killSuperAttack);

        addBooleanEntry("kill_existence_severance", ModConfig.killExistenceSeverance,
                Component.translatable("config.avaritia.kill_existence_severance.tooltip"),
                ModConfig.killExistenceSeverance::set, ModConfig.killExistenceSeverance);

        addBooleanEntry("kill_hurt_fallback", ModConfig.killHurtFallback,
                Component.translatable("config.avaritia.kill_hurt_fallback.tooltip"),
                ModConfig.killHurtFallback::set, ModConfig.killHurtFallback);

        addBooleanEntry("kill_proxy", ModConfig.killProxy,
                Component.translatable("config.avaritia.kill_proxy.tooltip"),
                ModConfig.killProxy::set, ModConfig.killProxy);

        addIntEntry("kill_proxy_max_attempts", ModConfig.killProxyMaxAttempts, 0, 512,
                Component.translatable("config.avaritia.kill_proxy_max_attempts.tooltip"),
                ModConfig.killProxyMaxAttempts::set, ModConfig.killProxyMaxAttempts);

        addIntEntry("kill_fallback_timeout_seconds", ModConfig.killFallbackTimeoutSeconds, 5, 7200,
                Component.translatable("config.avaritia.kill_fallback_timeout_seconds.tooltip"),
                ModConfig.killFallbackTimeoutSeconds::set, ModConfig.killFallbackTimeoutSeconds);
    }

    private void resetToDefaults() {
        // Tools 配置项
        ModConfig.isMergeMatterCluster.set(ModConfig.isMergeMatterCluster.getDefault());
        ModConfig.swordRangeDamage.set(ModConfig.swordRangeDamage.getDefault());
        ModConfig.swordAttackRange.set(ModConfig.swordAttackRange.getDefault());
        ModConfig.isSwordAttackItemEntity.set(ModConfig.isSwordAttackItemEntity.getDefault());
        ModConfig.isSwordAttackProjectile.set(ModConfig.isSwordAttackProjectile.getDefault());
        ModConfig.isSwordAttackLightning.set(ModConfig.isSwordAttackLightning.getDefault());
        ModConfig.isSwordAttackEndless.set(ModConfig.isSwordAttackEndless.getDefault());
        ModConfig.subArrowDamage.set(ModConfig.subArrowDamage.getDefault());
        ModConfig.swordRightClickKill.set(ModConfig.swordRightClickKill.getDefault());
        ModConfig.axeChainCount.set(ModConfig.axeChainCount.getDefault());
        ModConfig.pickAxeBreakRange.set(ModConfig.pickAxeBreakRange.getDefault());
        ModConfig.shovelBreakRange.set(ModConfig.shovelBreakRange.getDefault());
        ModConfig.singularityTimeRequired.set(ModConfig.singularityTimeRequired.getDefault());
        ModConfig.growthSoulFarmland.set(ModConfig.growthSoulFarmland.getDefault());
        ModConfig.bladeSlashDamage.set(ModConfig.bladeSlashDamage.getDefault());
        ModConfig.bladeSlashRadius.set(ModConfig.bladeSlashRadius.getDefault());

        // EMC 配置项
        ModConfig.enableProjectESingularityCountBoost.set(ModConfig.enableProjectESingularityCountBoost.getDefault());
        ModConfig.neutronPileEmc.set(ModConfig.neutronPileEmc.getDefault());
        ModConfig.blazeCubeEmc.set(ModConfig.blazeCubeEmc.getDefault());
        ModConfig.vanillaTotemEmc.set(ModConfig.vanillaTotemEmc.getDefault());

        // Channel 配置项
        ModConfig.MAX_CHANNELS_PRE_PLAYER.set(ModConfig.MAX_CHANNELS_PRE_PLAYER.getDefault());
        ModConfig.MAX_PUBLIC_CHANNELS.set(ModConfig.MAX_PUBLIC_CHANNELS.getDefault());
        ModConfig.CHANNEL_FAST_UPDATE_RATE.set(ModConfig.CHANNEL_FAST_UPDATE_RATE.getDefault());
        ModConfig.CHANNEL_FULL_UPDATE_RATE.set(ModConfig.CHANNEL_FULL_UPDATE_RATE.getDefault());

        // Misc 配置项
        ModConfig.useAdvanceTooltips.set(ModConfig.useAdvanceTooltips.getDefault());
        ModConfig.immortalItemEntitySpeed.set(ModConfig.immortalItemEntitySpeed.getDefault());
        ModConfig.immortalItemEntityRange.set(ModConfig.immortalItemEntityRange.getDefault());
        ModConfig.infinityElytraFlyingSpeed.set(ModConfig.infinityElytraFlyingSpeed.getDefault());
        ModConfig.infinityElytraFlyingRangeDamage.set(ModConfig.infinityElytraFlyingRangeDamage.getDefault());
        ModConfig.InfinityArmorNightVision.set(ModConfig.InfinityArmorNightVision.getDefault());
        ModConfig.hidePlayerArmor.set(ModConfig.hidePlayerArmor.getDefault());
        ModConfig.InfinityEatWhenFull.set(ModConfig.InfinityEatWhenFull.getDefault());
        ModConfig.bootSpeedSwimmingMultiplier.set(ModConfig.bootSpeedSwimmingMultiplier.getDefault());
        ModConfig.bootSpeedBackwardMultiplier.set(ModConfig.bootSpeedBackwardMultiplier.getDefault());
        ModConfig.bootSpeedSprintingMultiplier.set(ModConfig.bootSpeedSprintingMultiplier.getDefault());
        ModConfig.bootSpeedSneakingMultiplier.set(ModConfig.bootSpeedSneakingMultiplier.getDefault());
        ModConfig.bootSpeedStrafingMultiplier.set(ModConfig.bootSpeedStrafingMultiplier.getDefault());
        ModConfig.bootSpeedBase.set(ModConfig.bootSpeedBase.getDefault());
        ModConfig.bootSpeedFlyingMultiplier.set(ModConfig.bootSpeedFlyingMultiplier.getDefault());

        // 无尽套防护 / 回血
        ModConfig.wardRegenEnabled.set(ModConfig.wardRegenEnabled.getDefault());
        ModConfig.wardRegenInterval.set(ModConfig.wardRegenInterval.getDefault());
        ModConfig.wardRegenAmount.set(ModConfig.wardRegenAmount.getDefault());
        ModConfig.wardRegenUsePercent.set(ModConfig.wardRegenUsePercent.getDefault());
        ModConfig.wardRegenPercent.set(ModConfig.wardRegenPercent.getDefault());

        // 无尽套防护：恢复全部机制开关及放行规则。
        ModConfig.wardSuperDefense.set(ModConfig.wardSuperDefense.getDefault());
        ModConfig.wardMobility.set(ModConfig.wardMobility.getDefault());
        ModConfig.wardAim.set(ModConfig.wardAim.getDefault());
        ModConfig.wardAimCamera.set(ModConfig.wardAimCamera.getDefault());
        ModConfig.wardAimAllow.set(ModConfig.wardAimAllow.getDefault());
        ModConfig.wardOcclusion.set(ModConfig.wardOcclusion.getDefault());
        ModConfig.wardOcclusionAllow.set(ModConfig.wardOcclusionAllow.getDefault());
        ModConfig.wardRespawnGate.set(ModConfig.wardRespawnGate.getDefault());
        ModConfig.respawnGateWindowSeconds.set(ModConfig.respawnGateWindowSeconds.getDefault());

        // 恢复默认也是一次改动，同样要立刻刷新，否则要重启才生效
        refreshWards();

        // 击杀回退
        ModConfig.killVerify.set(ModConfig.killVerify.getDefault());
        ModConfig.killSuperAttack.set(ModConfig.killSuperAttack.getDefault());
        ModConfig.killExistenceSeverance.set(ModConfig.killExistenceSeverance.getDefault());
        ModConfig.killHurtFallback.set(ModConfig.killHurtFallback.getDefault());
        ModConfig.killProxy.set(ModConfig.killProxy.getDefault());
        ModConfig.killProxyMaxAttempts.set(ModConfig.killProxyMaxAttempts.getDefault());
        ModConfig.killFallbackTimeoutSeconds.set(ModConfig.killFallbackTimeoutSeconds.getDefault());
    }

    private void addBooleanEntry(String titleKey, ForgeConfigSpec.BooleanValue configValue,
                                 Component description, Consumer<Boolean> onValueChange, Supplier<Boolean> valueSupplier) {
        configEntries.add(new BooleanEntry(
                titleKey,
                Component.translatable("config.avaritia." + titleKey),
                description,
                Boolean.TRUE.equals(configValue.get()),
                Boolean.TRUE.equals(configValue.getDefault()),
                v -> {
                    onValueChange.accept(v);
                    refreshWards();
                },
                valueSupplier
        ));
    }

    private void addIntEntry(String titleKey, ForgeConfigSpec.IntValue configValue, int min, int max,
                             Component description, Consumer<Integer> onValueChange, Supplier<Integer> valueSupplier) {
        configEntries.add(new NumberEntry(
                titleKey,
                Component.translatable("config.avaritia." + titleKey),
                description,
                NumberEntry.Kind.INT,
                configValue.get(),
                min,
                max,
                configValue.getDefault(),
                KEY_UNITS.getOrDefault(titleKey, ""),
                v -> onValueChange.accept((int) Math.round(v)),
                () -> valueSupplier.get().doubleValue()
        ));
    }

    private void addDoubleEntry(String titleKey, ForgeConfigSpec.DoubleValue configValue, double min, double max,
                                Component description, Consumer<Double> onValueChange, Supplier<Double> valueSupplier) {
        configEntries.add(new NumberEntry(
                titleKey,
                Component.translatable("config.avaritia." + titleKey),
                description,
                NumberEntry.Kind.DOUBLE,
                configValue.get(),
                min,
                max,
                configValue.getDefault(),
                KEY_UNITS.getOrDefault(titleKey, ""),
                onValueChange::accept,
                () -> valueSupplier.get().doubleValue()
        ));
    }

    private void addLongEntry(String titleKey, ForgeConfigSpec.LongValue configValue, long min, long max,
                              Component description, Consumer<Long> onValueChange, Supplier<Long> valueSupplier) {
        configEntries.add(new NumberEntry(
                titleKey,
                Component.translatable("config.avaritia." + titleKey),
                description,
                NumberEntry.Kind.LONG,
                configValue.get(),
                min,
                max,
                configValue.getDefault(),
                KEY_UNITS.getOrDefault(titleKey, ""),
                v -> onValueChange.accept(Math.round(v)),
                () -> valueSupplier.get().doubleValue()
        ));
    }

    /** 新界面按分组标题统一组织分类，旧的分隔标题条目不再进入列表。 */
    private void addCategoryHeader(String translationKey) {
    }

    // ---------------------------------------------------------------------
    // group model
    // ---------------------------------------------------------------------

    private static Map<String, String> buildKeyGroups() {
        Map<String, String> map = new LinkedHashMap<>();
        putKeys(map, "ward", "ward_regen_enabled", "ward_regen_interval", "ward_regen_amount",
                "ward_regen_use_percent", "ward_regen_percent", "ward.super_defense", "ward.mobility",
                "ward.aim", "ward.aim_camera", "ward.occlusion", "ward.respawn_gate", "respawn_gate_window_seconds");
        putKeys(map, "armor", "hide_player_armor", "infinity_helmet_night_vision", "infinity_eat_when_full",
                "infinity_elytra_flying_speed", "infinity_elytra_flying_damage_range", "boot_speed_base",
                "boot_speed_flying_multiplier", "boot_speed_swimming_multiplier", "boot_speed_sneaking_multiplier",
                "boot_speed_backward_multiplier", "boot_speed_strafing_multiplier", "boot_speed_sprinting_multiplier");
        putKeys(map, "arsenal", "sword_range_damage", "sword_attack_range", "sword_right_click_kill",
                "is_sword_attack_item_entity", "is_sword_attack_projectile", "is_sword_attack_lightning",
                "is_sword_attack_endless", "sub_arrow_damage", "blade_slash_damage", "blade_slash_radius");
        putKeys(map, "tools", "is_merge_matter_cluster", "axe_chain_count", "pickaxe_break_range",
                "shovel_break_range", "singularity_time_required", "growth_soul_farmland");
        putKeys(map, "emc", "enable_projecte_singularity_count_boost", "neutron_pile_emc", "blaze_cube_emc", "vanilla_totem_emc");
        putKeys(map, "channel", "max_channels_pre_player", "max_public_channels", "channel_fast_update_rate", "channel_full_update_rate");
        putKeys(map, "flux", "use_advance_tooltips", "endless_item_entity_speed", "endless_item_entity_range");
        putKeys(map, "kill", "kill_verify", "kill_super_attack", "kill_existence_severance", "kill_hurt_fallback",
                "kill_proxy", "kill_proxy_max_attempts", "kill_fallback_timeout_seconds");
        return map;
    }

    private static void putKeys(Map<String, String> map, String group, String... keys) {
        for (String key : keys) {
            map.put(key, group);
        }
    }

    private static Map<String, String> buildKeyUnits() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("ward_regen_interval", "tick");
        map.put("ward_regen_amount", "HP");
        map.put("ward_regen_percent", "%");
        map.put("respawn_gate_window_seconds", "s");
        map.put("kill_fallback_timeout_seconds", "s");
        return map;
    }

    private void buildGroups() {
        Map<String, SettingGroup> byId = new LinkedHashMap<>();
        for (String[] def : GROUP_DEFS) {
            SettingGroup g = new SettingGroup(def[0], Component.literal(def[1]), Component.literal(def[2]));
            groups.add(g);
            byId.put(g.id, g);
        }
        for (ConfigEntry entry : configEntries) {
            SettingGroup g = byId.get(KEY_GROUPS.get(entry.key));
            if (g == null) {
                g = groups.get(groups.size() - 1);
            }
            g.entries.add(entry);
        }
    }

    @Nullable
    private SettingGroup activeGroup() {
        for (SettingGroup g : groups) {
            if (g.id.equals(activeGroupId)) {
                return g;
            }
        }
        return groups.isEmpty() ? null : groups.get(0);
    }

    private List<ConfigEntry> visibleEntries() {
        if (!rawQuery.isEmpty()) {
            List<ConfigEntry> result = new ArrayList<>();
            for (ConfigEntry entry : configEntries) {
                if (matchesQuery(entry)) {
                    result.add(entry);
                }
            }
            return result;
        }
        SettingGroup g = activeGroup();
        return g == null ? List.of() : g.entries;
    }

    private boolean matchesQuery(ConfigEntry entry) {
        return entry.title.getString().toLowerCase(Locale.ROOT).contains(query)
                || entry.description.getString().toLowerCase(Locale.ROOT).contains(query)
                || entry.key.toLowerCase(Locale.ROOT).contains(query);
    }

    private String groupNameOf(ConfigEntry entry) {
        String id = KEY_GROUPS.get(entry.key);
        for (SettingGroup g : groups) {
            if (g.id.equals(id)) {
                return g.name.getString();
            }
        }
        return "";
    }

    // ---------------------------------------------------------------------
    // layout & widgets
    // ---------------------------------------------------------------------

    @Override
    protected void init() {
        super.init();
        updateLayout();
        ensureSearchBox();
        EditBox sb = searchBox;
        if (sb != null && !children().contains(sb)) {
            addRenderableWidget(sb);
        }
        for (ConfigEntry entry : configEntries) {
            if (entry instanceof NumberEntry number) {
                number.initEditBox(font);
                AbstractWidget box = number.editBox;
                if (box != null && !children().contains(box)) {
                    addRenderableWidget(box);
                }
            }
        }
        updateLayout();
    }

    private void ensureSearchBox() {
        if (searchBox != null) {
            return;
        }
        EditBox box = new EditBox(font, 0, 0, 80, 10, Component.empty());
        box.setBordered(false);
        box.setMaxLength(40);
        box.setTextColor(C_TEXT);
        box.setSuggestion("搜索配置");
        box.setResponder(this::onSearchChanged);
        searchBox = box;
    }

    private void onSearchChanged(String text) {
        rawQuery = text == null ? "" : text.trim();
        query = rawQuery.toLowerCase(Locale.ROOT);
        if (searchBox != null) {
            searchBox.setSuggestion(text == null || text.isEmpty() ? "搜索配置" : "");
        }
        scrollOffset = 0;
        scrollVelocity = 0;
        rebuildRows();
    }

    @Override
    protected void repositionElements() {
        updateLayout();
    }

    private void updateLayout() {
        if (font == null || width <= 0 || height <= 0) {
            return;
        }
        int margin = width >= 500 ? 6 : 2;
        frame = new ScreenRectangle(margin, margin, Math.max(0, width - 2 * margin), Math.max(0, height - 2 * margin));
        strip = new ScreenRectangle(frame.left(), frame.top(), frame.width(), STRIP_H);
        int bodyTop = strip.bottom();
        int bodyH = Math.max(0, frame.bottom() - bodyTop);
        int fw = frame.width();
        showDeck = width >= 520 && bodyH >= 180;
        int railW = showDeck ? Mth.clamp(fw / 6, 96, 132) : Mth.clamp(fw * 22 / 100, 78, 106);
        rail = new ScreenRectangle(frame.left(), bodyTop, Math.min(railW, fw), bodyH);
        if (showDeck) {
            int deckW = Mth.clamp(fw / 5, 118, 156);
            deck = new ScreenRectangle(frame.right() - deckW, bodyTop, deckW, bodyH);
        } else {
            deck = new ScreenRectangle(0, 0, 0, 0);
        }
        int workW = Math.max(0, fw - rail.width() - (showDeck ? deck.width() : 0));
        work = new ScreenRectangle(rail.right(), bodyTop, workW, bodyH);
        int padX = work.width() >= 330 ? 10 : 6;
        int hx = work.left() + padX;
        int hw = Math.max(0, work.width() - 2 * padX);
        header = new ScreenRectangle(hx, work.top() + 3, hw, 42);
        int footerTop = Math.max(header.bottom() + 22, work.bottom() - 16);
        if (footerTop + 15 > work.bottom()) {
            footerTop = Math.max(header.bottom() + 18, work.bottom() - 15);
        }
        footer = new ScreenRectangle(hx, footerTop, hw, 15);
        int listTop = header.bottom() + 14;
        int listH = Math.max(0, footer.top() - 1 - listTop);
        listView = new ScreenRectangle(hx, listTop, Math.max(0, hw - 6), listH);
        scrollbar = new ScreenRectangle(listView.right() + 2, listView.top() + 1, 3, Math.max(0, listView.height() - 2));

        int searchW = Mth.clamp(hw / 4, 88, 136);
        searchRect = new ScreenRectangle(header.right() - searchW, header.top() + 13, searchW, 12);
        searchInnerRect = new ScreenRectangle(searchRect.left() + 12, searchRect.top() + 1,
                Math.max(1, searchRect.width() - 18), 10);

        backRect = new ScreenRectangle(footer.right() - 32, footer.top() + 2, 32, 11);
        resetRect = new ScreenRectangle(backRect.left() - 4 - 36, footer.top() + 2, 36, 11);

        navTop = rail.top() + 19;
        int navBottom = rail.bottom() - 42;
        int available = Math.max(8 * 12, navBottom - navTop);
        navItemHeight = Mth.clamp(available / 8, 12, 26);

        layoutDeck();
        rebuildRows();
    }

    private void layoutDeck() {
        if (!showDeck) {
            deckDistRows = 0;
            return;
        }
        int dx = deck.left() + 8;
        int dw = Math.max(0, deck.width() - 16);
        int y = deck.top() + 7;
        deckHeadY = y;
        y += 15;
        int remaining = deck.bottom() - 8 - y;
        int other = 178; // name + stats + pieces + distribution + gaps
        int visorH = Mth.clamp(remaining - other, 36, 88);
        deckVisor = new ScreenRectangle(dx, y, dw, Math.max(24, visorH));
        y = deckVisor.bottom() + 4;
        deckNameY = y;
        y += 14;
        deckStats = new ScreenRectangle(dx, y, dw, 24);
        y += 28;
        deckPiecesHeadY = y;
        y += 11;
        int bw = Math.max(12, (dw - 9) / 4);
        for (int i = 0; i < 4; i++) {
            pieceRects[i] = new ScreenRectangle(dx + i * (bw + 3), y, bw, 30);
        }
        y += 34;
        deckDistHeadY = y;
        y += 11;
        deckDistTop = y;
        deckDistRows = Mth.clamp((deck.bottom() - 6 - y) / 9, 0, 8);
    }

    private int sliderWidth(int listW) {
        return Math.max(42, Math.min(82, listW / 5));
    }

    private int controlWidth(ConfigEntry entry, int listW) {
        return entry.isToggle() ? 64 : sliderWidth(listW) + 5 + 46;
    }

    private void rebuildRows() {
        rows.clear();
        if (font == null || listView.width() <= 0 || listView.height() <= 0) {
            contentHeight = 0;
            maxScrollOffset = 0;
            updateScrollbarHandle();
            updateWidgetPositions();
            return;
        }
        List<ConfigEntry> visible = visibleEntries();
        int listW = listView.width();
        int sw = sliderWidth(listW);
        int y = 0;
        int order = 1;
        for (ConfigEntry entry : visible) {
            int ctrlW = controlWidth(entry, sw);
            int descW = Math.max(48, listW - 24 - ctrlW - 12);
            List<FormattedCharSequence> wrapped = font.split(entry.description, descW);
            boolean truncated = wrapped.size() > MAX_DESC_LINES;
            List<FormattedCharSequence> shown = new ArrayList<>(wrapped.subList(0, Math.min(MAX_DESC_LINES, wrapped.size())));
            int rowH = 25 + shown.size() * 9;
            rows.add(new RowView(entry, order++, y, rowH, shown, truncated));
            y += rowH;
        }
        contentHeight = y;
        maxScrollOffset = Math.max(0, contentHeight - listView.height());
        scrollOffset = Mth.clamp(scrollOffset, 0, maxScrollOffset);
        updateScrollbarHandle();
        updateWidgetPositions();
    }

    private void updateScrollbarHandle() {
        int trackH = Math.max(0, scrollbar.height());
        int handleH = contentHeight <= 0 || trackH <= 0 ? trackH
                : Math.min(trackH, Math.max(16, listView.height() * listView.height() / Math.max(1, contentHeight)));
        int offset = maxScrollOffset <= 0 ? 0
                : (int) ((double) scrollOffset / maxScrollOffset * Math.max(0, trackH - handleH));
        scrollbarHandle = new ScreenRectangle(scrollbar.left(), scrollbar.top() + offset, scrollbar.width(), handleH);
    }

    private void updateWidgetPositions() {
        if (searchBox != null) {
            searchBox.setX(searchInnerRect.left());
            searchBox.setY(searchInnerRect.top());
            searchBox.setWidth(Math.max(1, searchInnerRect.width()));
            searchBox.setHeight(searchInnerRect.height());
            searchBox.visible = listView.width() > 0;
        }
        int listW = listView.width();
        int sw = sliderWidth(listW);
        Set<ConfigEntry> visible = new HashSet<>();
        for (RowView rv : rows) {
            AbstractWidget widget = rv.entry.widget();
            if (widget == null) {
                continue;
            }
            visible.add(rv.entry);
            int sy = listView.top() + rv.y - scrollOffset;
            boolean vis = sy >= listView.top() && sy + rv.h <= listView.bottom() && listW > 0;
            int ctrlX = listView.right() - 8 - controlWidth(rv.entry, sw);
            int boxX = ctrlX + sw + 5;
            int boxY = sy + rv.h / 2 - 7;
            widget.setX(boxX + 4);
            widget.setY(boxY + 1);
            widget.setWidth(38);
            widget.setHeight(12);
            if (!vis && widget.isFocused()) {
                widget.setFocused(false);
                if (getFocused() == widget) {
                    setFocused(null);
                }
            }
            widget.visible = vis;
        }
        for (ConfigEntry entry : configEntries) {
            AbstractWidget widget = entry.widget();
            if (widget != null && !visible.contains(entry)) {
                if (widget.isFocused()) {
                    widget.setFocused(false);
                    if (getFocused() == widget) {
                        setFocused(null);
                    }
                }
                widget.visible = false;
            }
        }
    }

    private void setScrollOffset(int offset) {
        scrollOffset = Mth.clamp(offset, 0, maxScrollOffset);
        updateScrollbarHandle();
        updateWidgetPositions();
    }

    private void syncEntriesFromConfig() {
        for (ConfigEntry entry : configEntries) {
            entry.syncFromConfig();
        }
    }

    private void clearEditFocus() {
        if (searchBox != null && searchBox.isFocused()) {
            searchBox.setFocused(false);
        }
        for (ConfigEntry entry : configEntries) {
            AbstractWidget widget = entry.widget();
            if (widget != null && widget.isFocused()) {
                widget.setFocused(false);
            }
        }
        setFocused(null);
    }

    private int enabledCount() {
        int count = 0;
        for (ConfigEntry entry : configEntries) {
            if (entry.isToggle() && entry.isEnabled()) {
                count++;
            }
        }
        return count;
    }

    private void ensurePieceStacks() {
        if (pieceStacks != null) {
            return;
        }
        pieceStacks = new ItemStack[]{
                new ItemStack(ModItems.infinity_helmet.get()),
                new ItemStack(ModItems.infinity_chestplate.get()),
                new ItemStack(ModItems.infinity_pants.get()),
                new ItemStack(ModItems.infinity_boots.get())
        };
    }

    // ---------------------------------------------------------------------
    // rendering
    // ---------------------------------------------------------------------

    @Override
    public void render(@NotNull GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (frame.width() <= 0 || frame.height() <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        if (Math.abs(scrollVelocity) > MIN_VELOCITY) {
            setScrollOffset((int) (scrollOffset + scrollVelocity));
            scrollVelocity *= FRICTION;
            if (Math.abs(scrollVelocity) < MIN_VELOCITY) {
                scrollVelocity = 0;
            }
        }
        guiGraphics.fillGradient(0, 0, width, height, 0xFF0E1A22, C_BG);
        renderFrame(guiGraphics);
        renderStrip(guiGraphics, now);
        renderRail(guiGraphics, mouseX, mouseY, now);
        renderHeader(guiGraphics, now);
        renderToolbar(guiGraphics);
        renderList(guiGraphics, mouseX, mouseY, now);
        renderScrollbar(guiGraphics);
        renderFooter(guiGraphics, mouseX, mouseY, now);
        if (showDeck) {
            renderDeck(guiGraphics, mouseX, mouseY, now);
        }
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        RowView hover = rowAt(mouseX, mouseY);
        if (hover != null && hover.truncated) {
            setTooltipForNextRenderPass(hover.entry.description);
        }
        UiInspector.region("config.panel", frame, null, false);
        UiInspector.region("config.viewport", listView, listView, true);
    }

    private void renderFrame(GuiGraphics g) {
        g.fillGradient(frame.left(), frame.top(), frame.right(), frame.bottom(), 0xFF0A121A, 0xFF060A0E);
        for (int y = frame.top() + 2; y < frame.bottom(); y += 4) {
            g.fill(frame.left() + 1, y, frame.right() - 1, y + 1, 0x08FFFFFF);
        }
        g.renderOutline(frame.left(), frame.top(), frame.width(), frame.height(), 0x397CD6E0);
        int ax = frame.right() - 2;
        g.fill(ax, frame.top(), ax + 2, frame.top() + 42, 0x9963ECFF);
        g.fill(ax - 7, frame.top() + 50, ax - 5, frame.top() + 62, 0x55FFFFFF);
    }

    private void renderStrip(GuiGraphics g, long now) {
        g.fillGradient(strip.left(), strip.top(), strip.right(), strip.bottom(), 0xFF101A23, 0xFF0A1017);
        g.fill(strip.left(), strip.bottom() - 1, strip.right(), strip.bottom(), L_LINE);
        drawSweepLine(g, strip.left() + 1, strip.right() - 1, strip.bottom() - 1, now, 6800, 0x4063ECFF, 0x99C8F8FF, 0xD0FFFFFF);
        int ty = strip.top() + 4;

        String status = "LOCAL PREVIEW";
        String chip = "1.20.1 / FORGE";
        String key = "O";
        int statusW = font.width(status) + 8;
        int chipW = font.width(chip) + 8;
        int keyW = 11;
        int rightTotal = statusW + 8 + chipW + 6 + keyW;
        int rx = strip.right() - 6 - rightTotal;

        int x = strip.left() + 7;
        x += drawStr(g, "◆", x, ty, C_CYAN) + 5;
        x += drawStr(g, "AVARITIA", x, ty, C_TEXT) + 5;
        x += drawStr(g, "/ CONFIG TERMINAL", x, ty, C_FAINT) + 10;
        SettingGroup group = activeGroup();
        String crumb = rawQuery.isEmpty() ? "配置终端 > " + (group == null ? "" : group.name.getString()) : "配置终端 > 搜索结果";
        if (x + font.width(crumb) + 8 < rx) {
            drawStr(g, crumb, x, ty, C_FAINT);
        }

        g.fill(rx + 1, strip.top() + 6, rx + 3, strip.top() + 8, C_CYAN);
        drawStr(g, status, rx + 7, ty, 0xFF9BD2D0);
        rx += statusW + 8;
        g.fill(rx, strip.top() + 3, rx + chipW, strip.top() + 13, 0xFF0C141B);
        g.renderOutline(rx, strip.top() + 3, chipW, 10, L_LINE);
        drawStr(g, chip, rx + 4, ty, C_MUTED);
        rx += chipW + 6;
        g.fill(rx, strip.top() + 3, rx + keyW, strip.top() + 13, 0xFF1B222A);
        g.renderOutline(rx, strip.top() + 3, keyW, 10, L_LINE_HI);
        drawStr(g, key, rx + (keyW - font.width(key)) / 2, ty, C_CYAN);
    }

    private void renderRail(GuiGraphics g, int mouseX, int mouseY, long now) {
        g.fillGradient(rail.left(), rail.top(), rail.right(), rail.bottom(), 0xE60B131A, 0xF2080D12);
        g.fill(rail.right() - 1, rail.top(), rail.right(), rail.bottom(), L_LINE);
        int tx = rail.left() + 7;
        drawStr(g, "系统索引", tx, rail.top() + 5, C_FAINT);
        drawRight(g, "08 MODULES", rail.right() - 7, rail.top() + 5, C_FAINT);

        for (int i = 0; i < groups.size(); i++) {
            SettingGroup group = groups.get(i);
            int iy = navTop + i * navItemHeight;
            int ix = rail.left() + 4;
            int iw = Math.max(0, rail.width() - 8);
            int ih = Math.max(4, navItemHeight - 1);
            boolean active = rawQuery.isEmpty() && group.id.equals(activeGroupId);
            boolean hovered = contains(ix, iy, iw, ih, mouseX, mouseY);
            if (active) {
                g.fillGradient(ix, iy, ix + iw, iy + ih, 0xFF173A3D, 0xFF102327);
            } else if (hovered) {
                g.fill(ix, iy, ix + iw, iy + ih, 0xFF121E26);
            }
            if (active) {
                g.fill(ix, iy + 2, ix + 2, iy + ih - 2, C_CYAN);
                int glint = iy + 2 + (int) ((now / 8) % Math.max(1, ih - 6));
                g.fill(ix, glint, ix + 2, Math.min(iy + ih - 2, glint + 4), 0xCCFFFFFF);
            }
            int textY = iy + Math.max(0, (ih - 9) / 2);
            drawStr(g, String.format("%02d", i + 1), ix + 5, textY, active ? C_CYAN : C_FAINT);
            int nameMax = iw - 21 - 18;
            drawStr(g, fit(group.name.getString(), Math.max(12, nameMax)), ix + 21, textY,
                    active ? C_TEXT : (hovered ? C_WHITE : C_MUTED));
            drawRight(g, String.valueOf(group.entries.size()), ix + iw - 5, textY, active ? C_CYAN : C_FAINT);
        }

        int fy = rail.bottom() - 40;
        g.fill(rail.left() + 7, fy, rail.right() - 7, fy + 1, L_LINE);
        int total = configEntries.size();
        int enabled = enabledCount();
        int ly = fy + 5;
        drawStr(g, "配置条目", rail.left() + 7, ly, C_FAINT);
        drawRight(g, String.valueOf(total), rail.right() - 7, ly, C_TEXT);
        ly += 11;
        drawStr(g, "已启用开关", rail.left() + 7, ly, C_FAINT);
        drawRight(g, String.valueOf(enabled), rail.right() - 7, ly, C_CYAN);
        int barX = rail.left() + 7;
        int barW = Math.max(0, rail.width() - 14);
        int barY = ly + 12;
        g.fill(barX, barY, barX + barW, barY + 2, 0xFF1B2A33);
        int fillW = (int) Math.round(barW * (enabled / (double) Math.max(1, total)));
        if (fillW > 0) {
            g.fill(barX, barY, barX + fillW, barY + 2, C_CYAN);
            if (fillW > 6) {
                int glint = barX + (int) ((now / 9) % fillW);
                g.fill(glint, barY, Math.min(barX + fillW, glint + 4), barY + 2, 0xCCFFFFFF);
            }
        }
    }

    private void renderHeader(GuiGraphics g, long now) {
        SettingGroup group = activeGroup();
        boolean searching = !rawQuery.isEmpty();
        int order = group == null ? 1 : groups.indexOf(group) + 1;
        String eyebrow = searching ? "SEARCH / ALL MODULES" : String.format("MODULE %02d / CONFIGURATION", order);
        int ex = header.left() + 8;
        int ey = header.top() + 1;
        g.fill(ex - 7, ey + 4, ex - 1, ey + 5, C_CYAN);
        drawStr(g, eyebrow, ex, ey, 0xFF9AB4B8);

        if (!searching && header.width() >= 280) {
            drawScaledString(g, String.format("%02d", order), header.right() - searchRect.width() - 68,
                    header.top() + 4, 3.1f, 0xFF12303A);
        }
        Component title = searching ? Component.literal("搜索结果") : (group == null ? Component.empty() : group.name);
        drawScaledComponent(g, title, header.left(), header.top() + 11, 1.72f, C_TEXT);

        int subMax = Math.max(20, searchRect.left() - header.left() - 8);
        String sub = searching ? fit("全部分类中匹配「" + rawQuery + "」", subMax)
                : fit(group == null ? "" : group.sub.getString(), subMax);
        drawStr(g, sub, header.left(), header.top() + 30, C_MUTED);

        g.fill(header.left(), header.bottom(), header.right(), header.bottom() + 1, L_LINE);
        drawSweepLine(g, header.left() + 1, header.right() - 1, header.bottom(), now, 5600, 0x4063ECFF, 0x99C8F8FF, 0xD0FFFFFF);
        renderSearchBox(g);
    }

    private void renderSearchBox(GuiGraphics g) {
        int sx = searchRect.left();
        int sy = searchRect.top();
        int sw = searchRect.width();
        int sh = searchRect.height();
        if (sw <= 0) {
            return;
        }
        boolean focused = searchBox != null && searchBox.isFocused();
        g.fill(sx, sy, sx + sw, sy + sh, 0xFF060C12);
        g.renderOutline(sx, sy, sw, sh, focused ? C_CYAN : L_LINE_HI);
        int cx = sx + 4;
        int cy = sy + 3;
        g.renderOutline(cx, cy, 4, 4, C_MUTED);
        g.fill(cx + 4, cy + 4, cx + 6, cy + 6, C_MUTED);
    }

    private void renderToolbar(GuiGraphics g) {
        SettingGroup group = activeGroup();
        boolean searching = !rawQuery.isEmpty();
        int ty = header.bottom() + 3;
        int cy = ty + 4;
        g.fill(header.left() + 1, cy, header.left() + 3, cy + 2, C_CYAN);
        String title = searching ? "搜索结果" : (group == null ? "" : group.name.getString());
        String meta = String.format("%02d PARAMETERS", rows.size());
        String right = rows.isEmpty() ? "-" : String.format("01 - %02d", rows.size());
        int x = header.left() + 7;
        x += drawStr(g, title, x, ty, 0xFF9FB0B4) + 6;
        drawStr(g, "/ " + meta, x, ty, C_FAINT);
        drawRight(g, right, header.right(), ty, C_FAINT);
    }

    private void renderList(GuiGraphics g, int mouseX, int mouseY, long now) {
        if (listView.width() <= 0 || listView.height() <= 0) {
            return;
        }
        g.fillGradient(listView.left(), listView.top(), listView.right(), listView.bottom(), 0xFF0B131A, 0xFF090F15);
        RowView hover = rowAt(mouseX, mouseY);
        g.enableScissor(listView.left(), listView.top(), listView.right(), listView.bottom());
        for (RowView rv : rows) {
            int sy = listView.top() + rv.y - scrollOffset;
            if (sy + rv.h < listView.top() || sy > listView.bottom()) {
                continue;
            }
            renderRow(g, rv, sy, rv == hover, now);
        }
        g.disableScissor();
        if (rows.isEmpty()) {
            String a = "没有匹配的配置项";
            String b = "NO MATCHING PARAMETERS";
            int cx = listView.left() + listView.width() / 2;
            int cy = listView.top() + listView.height() / 2;
            drawStr(g, a, cx - font.width(a) / 2, cy - 10, C_MUTED);
            drawStr(g, b, cx - font.width(b) / 2, cy + 2, C_FAINT);
        }
    }

    private void renderRow(GuiGraphics g, RowView rv, int top, boolean hover, long now) {
        ConfigEntry entry = rv.entry;
        int left = listView.left();
        int right = listView.right();
        int w = listView.width();
        int rt = Math.max(listView.top(), top + (hover ? -2 : 0));
        int rb = rt + rv.h;
        if (hover) {
            g.fillGradient(left + 1, rt, right - 1, rb, 0xFF18313B, 0xFF0C1A22);
            g.renderOutline(left, rt, w - 1, rv.h, 0xB063ECFF);
            g.renderOutline(left - 1, rt - 1, w + 1, rv.h + 2, 0x2063ECFF);
            drawRowSweep(g, left + 1, right - 1, rt + 1, rb - 1, now);
            g.fill(left, rt + 4, left + 2, rb - 4, C_CYAN);
            int glint = rt + 4 + (int) ((now / 7) % Math.max(1, rv.h - 12));
            g.fill(left, glint, left + 2, Math.min(rb - 4, glint + 5), 0xCCFFFFFF);
            int shadowBottom = Math.min(listView.bottom(), rb + 2);
            if (shadowBottom > rb) {
                g.fill(left + 2, rb, right - 2, shadowBottom, 0x55000000);
            }
        } else {
            g.fill(left, top + rv.h - 1, right, top + rv.h, L_LINE);
        }
        int contentX = left + 24;
        int y0 = rt + 6;
        if (entry.isModified()) {
            g.fill(contentX - 7, y0 + 3, contentX - 4, y0 + 6, C_AMBER);
        }
        int idxColor = hover ? C_CYAN : (entry.isModified() ? C_AMBER : C_FAINT);
        drawStr(g, String.format("%02d", rv.order), left + 5, y0, idxColor);
        drawStr(g, entry.title.getString(), contentX, y0, hover ? C_WHITE : C_TEXT);
        int tx = contentX + font.width(entry.title) + 5;
        int sw = sliderWidth(w);
        drawTags(g, entry, tx, y0, right - 8 - controlWidth(entry, sw));
        int ly = y0 + 11;
        for (FormattedCharSequence line : rv.lines) {
            g.drawString(font, line, contentX, ly, hover ? 0xFFBCCBCE : C_MUTED, false);
            ly += 9;
        }
        int centerY = rt + rv.h / 2;
        if (entry.isToggle()) {
            drawToggle(g, entry, right - 8, centerY, now);
        } else {
            drawNumeric(g, entry, right - 8, centerY, w);
        }
    }

    private void drawTags(GuiGraphics g, ConfigEntry entry, int x, int y, int maxX) {
        if (CORE_KEYS.contains(entry.key)) {
            x = drawTag(g, x, y, "核心", C_CYAN, 0x2063ECFF, maxX);
        }
        if (WARN_KEYS.contains(entry.key)) {
            x = drawTag(g, x, y, "注意", C_AMBER, 0x20F2C266, maxX);
        }
        if (!rawQuery.isEmpty()) {
            String groupName = groupNameOf(entry);
            if (!groupName.isEmpty()) {
                drawTag(g, x, y, groupName, C_MUTED, 0x157CD6E0, maxX);
            }
        }
    }

    private int drawTag(GuiGraphics g, int x, int y, String text, int color, int border, int maxX) {
        int tw = font.width(text) + 6;
        if (x + tw > maxX) {
            return x;
        }
        g.fill(x, y - 1, x + tw, y + 9, 0x330B1218);
        g.renderOutline(x, y - 1, tw, 10, border);
        drawStr(g, text, x + 3, y, color);
        return x + tw + 3;
    }

    private void drawToggle(GuiGraphics g, ConfigEntry entry, int rightEdge, int centerY, long now) {
        boolean on = entry.isEnabled();
        int sw = 24;
        int sx = rightEdge - sw;
        int sy = centerY - 5;
        String state = on ? "已开启" : "已关闭";
        drawRight(g, state, sx - 4, centerY - 4, on ? C_CYAN : C_FAINT);
        if (on) {
            int alpha = 26 + (int) (34.0 * (0.5 + 0.5 * Math.sin(now / 300.0)));
            g.renderOutline(sx - 1, sy - 1, sw + 2, 12, (alpha << 24) | 0x0063ECFF);
        }
        g.fill(sx, sy, sx + sw, sy + 10, on ? 0x3363ECFF : 0xFF0B141B);
        g.renderOutline(sx, sy, sw, 10, on ? C_CYAN : L_LINE_HI);
        int kx = on ? sx + sw - 2 - 8 : sx + 2;
        g.fill(kx, sy + 1, kx + 8, sy + 9, on ? C_CYAN : 0xFF4A6066);
        if (on) {
            g.renderOutline(kx - 1, sy, 10, 10, 0x8063ECFF);
        }
    }

    private void drawNumeric(GuiGraphics g, ConfigEntry entry, int rightEdge, int centerY, int listW) {
        NumberEntry number = (NumberEntry) entry;
        int sw = sliderWidth(listW);
        int ctrlX = rightEdge - controlWidth(entry, sw);
        double span = Math.max(1e-9, number.sliderMax() - number.sliderMin());
        double ratio = Mth.clamp((number.sliderValue() - number.sliderMin()) / span, 0.0, 1.0);
        int trackY = centerY - 1;
        g.fill(ctrlX, trackY, ctrlX + sw, trackY + 2, 0xFF263640);
        int fillW = (int) Math.round(sw * ratio);
        if (fillW > 0) {
            g.fill(ctrlX, trackY, ctrlX + fillW, trackY + 2, C_CYAN);
        }
        int kx = ctrlX + (int) Math.round(ratio * Math.max(0, sw - 6));
        int ky = centerY - 5;
        if (draggingEntry == entry) {
            g.renderOutline(kx - 1, ky - 1, 8, 12, 0xCC63ECFF);
        }
        g.fill(kx, ky, kx + 6, ky + 10, 0xFF081116);
        g.renderOutline(kx, ky, 6, 10, C_CYAN);
        String lo = number.format(number.sliderMin());
        String hi = number.format(number.sliderMax()) + (number.unit.isEmpty() ? "" : " " + number.unit);
        drawTiny(g, lo, ctrlX + 1, centerY + 3, C_FAINT);
        drawTinyRight(g, hi, ctrlX + sw, centerY + 3, C_FAINT);

        int boxX = ctrlX + sw + 5;
        int boxY = centerY - 7;
        boolean focused = number.editBox != null && number.editBox.isFocused();
        g.fill(boxX, boxY, boxX + 46, boxY + 14, 0xFF061016);
        g.renderOutline(boxX, boxY, 46, 14, focused ? C_CYAN : L_LINE_HI);
    }

    private void renderScrollbar(GuiGraphics g) {
        if (maxScrollOffset <= 0 || scrollbar.height() <= 0) {
            return;
        }
        g.fill(scrollbar.left(), scrollbar.top(), scrollbar.right(), scrollbar.bottom(), 0x1A7CD6E0);
        if (scrollbarHandle.height() > 0) {
            g.fill(scrollbarHandle.left(), scrollbarHandle.top(), scrollbarHandle.right(), scrollbarHandle.bottom(),
                    isDraggingScrollbar ? 0xFFE8FFFF : 0xCC63ECFF);
        }
    }

    private void renderFooter(GuiGraphics g, int mouseX, int mouseY, long now) {
        g.fill(footer.left(), footer.top(), footer.right(), footer.top() + 1, L_LINE);
        int ty = footer.top() + 4;
        int x = footer.left();
        x += drawStr(g, "UI CONCEPT", x, ty, 0xFF9AB4B8) + 7;
        int avail = resetRect.left() - x - 8;
        if (avail > 40) {
            drawStr(g, fit("改动即时生效，关闭界面时写入配置文件", avail), x, ty, C_FAINT);
        }
        boolean flash = now < resetFlashUntil;
        drawFooterButton(g, resetRect, flash ? "已重置" : "重置", mouseX, mouseY, flash);
        drawFooterButton(g, backRect, "返回", mouseX, mouseY, false);
    }

    private void drawFooterButton(GuiGraphics g, ScreenRectangle r, String label, int mouseX, int mouseY, boolean highlight) {
        if (r.width() <= 0) {
            return;
        }
        boolean hovered = contains(r, mouseX, mouseY);
        g.fill(r.left(), r.top(), r.right(), r.bottom(), hovered ? 0xFF15333C : 0xFF0C161D);
        g.renderOutline(r.left(), r.top(), r.width(), r.height(), hovered || highlight ? C_CYAN : L_LINE_HI);
        int tx = r.left() + (r.width() - font.width(label)) / 2;
        drawStr(g, label, tx, r.top() + 2, hovered || highlight ? C_WHITE : C_MUTED);
    }

    private void renderDeck(GuiGraphics g, int mouseX, int mouseY, long now) {
        ensurePieceStacks();
        if (pieceStacks == null) {
            return;
        }
        int px = deck.left() + 8;
        int pw = Math.max(0, deck.width() - 16);
        g.fillGradient(deck.left(), deck.top(), deck.right(), deck.bottom(), 0xF2101A23, 0xF8090D12);
        g.fill(deck.left(), deck.top(), deck.left() + 1, deck.bottom(), L_LINE);
        drawStr(g, "装备检视", px, deckHeadY, C_MUTED);
        drawRight(g, String.format("PIECE %02d / 04", selectedPiece + 1), px + pw, deckHeadY, C_FAINT);

        int vx = deckVisor.left();
        int vy = deckVisor.top();
        int vw = deckVisor.width();
        int vh = deckVisor.height();
        if (vw > 6 && vh > 6) {
            g.fillGradient(vx, vy, vx + vw, vy + vh, 0xFF071018, 0xFF04090D);
            g.enableScissor(vx, vy, vx + vw, vy + vh);
            for (int gx = vx + 6; gx < vx + vw; gx += 12) {
                g.fill(gx, vy, gx + 1, vy + vh, 0x0C63ECFF);
            }
            for (int gy = vy + 6; gy < vy + vh; gy += 12) {
                g.fill(vx, gy, vx + vw, gy + 1, 0x0C63ECFF);
            }
            int cx = vx + vw / 2;
            int cy = vy + vh / 2;
            int minDim = Math.min(vw, vh);
            int r1 = Math.max(14, Math.min(38, minDim / 2 - 3));
            int r2 = Math.max(10, r1 * 7 / 10);
            g.fill(cx, vy + 3, cx + 1, vy + vh - 3, 0x1463ECFF);
            g.fill(vx + 3, cy, vx + vw - 3, cy + 1, 0x1463ECFF);
            drawDottedCircle(g, cx, cy, r1, 0x5563ECFF, 2, now / 140.0);
            drawDottedCircle(g, cx, cy, r2, 0x2E63ECFF, 2, 0.0);
            double arcStart = (now % 6000) / 6000.0 * Math.PI * 2.0;
            int arcR = Math.max(8, r1 - 6);
            drawArc(g, cx, cy, arcR, arcStart, 0.85, 2, 0x4063ECFF);
            drawArc(g, cx, cy, arcR, arcStart + 0.06, 0.73, 1, 0xFFE8FFFF);

            float scale = 3.0f;
            if (now < piecePulseUntil) {
                float p = 1.0f - Math.max(0.0f, (piecePulseUntil - now) / 420.0f);
                scale += 0.24f * (float) Math.sin(p * Math.PI);
            }
            var pose = g.pose();
            pose.pushPose();
            pose.translate((double) cx, (double) cy, 0.0);
            pose.scale(scale, scale, 1.0f);
            g.renderItem(pieceStacks[selectedPiece], -8, -8);
            pose.popPose();

            float scanFrac = (now % 5600) / 5600.0f;
            int bandY = vy - 10 + (int) (scanFrac * (vh + 20));
            g.fillGradient(vx, bandY - 7, vx + vw, bandY + 7, 0x0063ECFF, 0x5163ECFF);
            g.fill(vx, bandY + 6, vx + vw, bandY + 8, 0x9963ECFF);
            g.disableScissor();
            g.renderOutline(vx, vy, vw, vh, now < piecePulseUntil ? 0xAA63ECFF : 0x4D7CD6E0);
            drawBrackets(g, vx, vy, vw, vh);
            String tag = "TEX 16×16 / " + PIECE_TAG[selectedPiece];
            if (font.width(tag) <= vw - 8) {
                drawStr(g, tag, vx + 5, vy + 3, 0xFF9FB0B4);
            }
            String en = "INFINITY ARMOR";
            if (font.width(en) <= vw - 10) {
                drawRight(g, en, vx + vw - 5, vy + vh - 11, C_FAINT);
            }
        }

        ItemStack stack = pieceStacks[selectedPiece];
        drawStr(g, stack.getHoverName().getString(), px, deckNameY, C_TEXT);
        drawTinyRight(g, PIECE_EN[selectedPiece], px + pw, deckNameY + 4, C_FAINT);

        int sy = deckStats.top();
        int colW = Math.max(1, pw / 3);
        int currentCount = rawQuery.isEmpty() ? (activeGroup() == null ? 0 : activeGroup().entries.size()) : rows.size();
        drawDeckStat(g, px, sy, "配置总数", String.valueOf(configEntries.size()), C_TEXT);
        drawDeckStat(g, px + colW, sy, "已启用", String.valueOf(enabledCount()), C_CYAN);
        drawDeckStat(g, px + colW * 2, sy, "当前分类", String.valueOf(currentCount), C_TEXT);
        for (int i = 1; i < 3; i++) {
            int lx = px + colW * i - 4;
            g.fill(lx, sy + 2, lx + 1, sy + 22, L_LINE);
        }

        drawStr(g, "无尽四件套", px, deckPiecesHeadY, C_MUTED);
        drawRight(g, "4 / 4 PIECES", px + pw, deckPiecesHeadY, C_FAINT);
        for (int i = 0; i < 4; i++) {
            ScreenRectangle r = pieceRects[i];
            if (r.width() <= 0) {
                continue;
            }
            boolean active = i == selectedPiece;
            boolean hov = contains(r, mouseX, mouseY);
            g.fill(r.left(), r.top(), r.right(), r.bottom(), active ? 0xFF102930 : (hov ? 0xFF0E1C24 : 0xFF091219));
            g.renderOutline(r.left(), r.top(), r.width(), r.height(), active ? C_CYAN : (hov ? L_LINE_HI : L_LINE));
            if (active) {
                g.fill(r.left() + 3, r.bottom() - 1, r.right() - 3, r.bottom(), C_CYAN);
            }
            g.renderItem(pieceStacks[i], r.left() + (r.width() - 16) / 2, r.top() + 3);
            String label = PIECE_CN[i];
            drawStr(g, label, r.left() + (r.width() - font.width(label)) / 2, r.top() + 21, active ? C_CYAN : C_FAINT);
        }

        drawStr(g, "分类分布", px, deckDistHeadY, C_MUTED);
        drawRight(g, "ITEMS / GROUP", px + pw, deckDistHeadY, C_FAINT);
        int maxCount = 1;
        for (SettingGroup group : groups) {
            maxCount = Math.max(maxCount, group.entries.size());
        }
        for (int i = 0; i < deckDistRows && i < groups.size(); i++) {
            SettingGroup group = groups.get(i);
            int ry = deckDistTop + i * 9;
            boolean active = rawQuery.isEmpty() && group.id.equals(activeGroupId);
            int labelW = Math.min(54, Math.max(24, pw - 34));
            drawStr(g, fit(group.name.getString(), labelW), px, ry, active ? C_TEXT : C_FAINT);
            int bx0 = px + labelW + 3;
            int bx1 = px + pw - 13;
            if (bx1 > bx0) {
                g.fill(bx0, ry + 3, bx1, ry + 5, 0xFF15252E);
                int fw = (int) Math.round((bx1 - bx0) * (group.entries.size() / (double) maxCount));
                if (fw > 0) {
                    g.fill(bx0, ry + 3, bx0 + fw, ry + 5, active ? C_CYAN : 0xFF3D5C68);
                }
            }
            drawRight(g, String.valueOf(group.entries.size()), px + pw, ry, active ? C_CYAN : C_FAINT);
        }
    }

    private void drawDeckStat(GuiGraphics g, int x, int y, String label, String value, int valueColor) {
        drawTiny(g, label, x, y + 1, C_FAINT);
        drawScaledString(g, value, x, y + 8, 1.45f, valueColor);
    }

    private void drawBrackets(GuiGraphics g, int x, int y, int w, int h) {
        int len = 6;
        int color = 0x9963ECFF;
        g.fill(x + 1, y + 1, x + 1 + len, y + 2, color);
        g.fill(x + 1, y + 1, x + 2, y + 1 + len, color);
        g.fill(x + w - 1 - len, y + 1, x + w - 1, y + 2, color);
        g.fill(x + w - 2, y + 1, x + w - 1, y + 1 + len, color);
        g.fill(x + 1, y + h - 2, x + 1 + len, y + h - 1, color);
        g.fill(x + 1, y + h - 1 - len, x + 2, y + h - 1, color);
        g.fill(x + w - 1 - len, y + h - 2, x + w - 1, y + h - 1, color);
        g.fill(x + w - 2, y + h - 1 - len, x + w - 1, y + h - 1, color);
    }

    private void drawDottedCircle(GuiGraphics g, int cx, int cy, int radius, int color, int step, double phase) {
        int n = Math.max(36, radius * 6);
        for (int i = 0; i < n; i += step) {
            double a = (i + phase) * (Math.PI * 2.0 / n);
            int x = cx + (int) Math.round(Math.cos(a) * radius);
            int y = cy + (int) Math.round(Math.sin(a) * radius);
            g.fill(x, y, x + 1, y + 1, color);
        }
    }

    private void drawArc(GuiGraphics g, int cx, int cy, int radius, double start, double sweep, int thickness, int color) {
        int steps = Math.max(8, (int) (radius * Math.abs(sweep) * 1.4));
        for (int i = 0; i <= steps; i++) {
            double a = start + sweep * i / steps;
            int x = cx + (int) Math.round(Math.cos(a) * radius);
            int y = cy + (int) Math.round(Math.sin(a) * radius);
            g.fill(x, y, x + thickness, y + thickness, color);
        }
    }

    private void drawRowSweep(GuiGraphics g, int x0, int x1, int y0, int y1, long now) {
        int w = x1 - x0;
        if (w <= 0 || y1 <= y0) {
            return;
        }
        float frac = (now % 2700) / 2700.0f;
        int band = Math.max(28, (int) (w * 0.36f));
        int start = x0 - band + (int) (frac * (w + band));
        int[] widths = {band, Math.max(8, (int) (band * 0.56f)), Math.max(4, (int) (band * 0.2f))};
        int[] offsets = {0, (int) (band * 0.22f), (int) (band * 0.4f)};
        int[] colors = {0x1463ECFF, 0x24BFF8FF, 0x32FFFFFF};
        for (int i = 0; i < 3; i++) {
            int a = Math.max(x0, start + offsets[i]);
            int b = Math.min(x1, start + offsets[i] + widths[i]);
            if (b > a) {
                g.fill(a, y0, b, y1, colors[i]);
            }
        }
    }

    private void drawSweepLine(GuiGraphics g, int x0, int x1, int y, long now, long period,
                               int outer, int mid, int core) {
        int w = x1 - x0;
        if (w <= 0) {
            return;
        }
        float frac = (now % period) / (float) period;
        int band = Math.max(16, (int) (w * 0.24f));
        int start = x0 - band + (int) (frac * (w + band));
        int[] widths = {band, Math.max(4, band * 3 / 5), Math.max(2, band / 5)};
        int[] offsets = {0, band / 5, band * 2 / 5};
        int[] colors = {outer, mid, core};
        for (int i = 0; i < 3; i++) {
            int a = Math.max(x0, start + offsets[i]);
            int b = Math.min(x1, start + offsets[i] + widths[i]);
            if (b > a) {
                g.fill(a, y, b, y + 1, colors[i]);
            }
        }
    }

    private int drawStr(GuiGraphics g, String text, int x, int y, int color) {
        g.drawString(font, text, x, y, color, false);
        return font.width(text);
    }

    private void drawRight(GuiGraphics g, String text, int rightX, int y, int color) {
        g.drawString(font, text, rightX - font.width(text), y, color, false);
    }

    private void drawTiny(GuiGraphics g, String text, int x, int y, int color) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate((double) x, (double) y, 0.0);
        pose.scale(0.5f, 0.5f, 1.0f);
        g.drawString(font, text, 0, 0, color, false);
        pose.popPose();
    }

    private void drawTinyRight(GuiGraphics g, String text, int rightX, int y, int color) {
        drawTiny(g, text, rightX - (int) (font.width(text) * 0.5f), y, color);
    }

    private int drawScaledString(GuiGraphics g, String text, float x, float y, float scale, int color) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate((double) x, (double) y, 0.0);
        pose.scale(scale, scale, 1.0f);
        g.drawString(font, text, 0, 0, color, false);
        pose.popPose();
        return (int) (font.width(text) * scale);
    }

    private void drawScaledComponent(GuiGraphics g, Component text, float x, float y, float scale, int color) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate((double) x, (double) y, 0.0);
        pose.scale(scale, scale, 1.0f);
        g.drawString(font, text, 0, 0, color, false);
        pose.popPose();
    }

    private String fit(String text, int maxWidth) {
        if (maxWidth <= 0) {
            return "";
        }
        if (font.width(text) <= maxWidth) {
            return text;
        }
        return font.plainSubstrByWidth(text, Math.max(0, maxWidth - font.width("…"))) + "…";
    }

    private static boolean contains(int x, int y, int w, int h, double mx, double my) {
        return w > 0 && h > 0 && mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static boolean contains(ScreenRectangle r, double mx, double my) {
        return r != null && contains(r.left(), r.top(), r.width(), r.height(), mx, my);
    }

    @Nullable
    private RowView rowAt(double mouseX, double mouseY) {
        if (listView.width() <= 0 || listView.height() <= 0 || !contains(listView, mouseX, mouseY)) {
            return null;
        }
        int local = (int) Math.floor(mouseY - listView.top()) + scrollOffset;
        for (RowView rv : rows) {
            if (local >= rv.y && local < rv.y + rv.h) {
                return rv;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------------
    // input
    // ---------------------------------------------------------------------

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (maxScrollOffset <= 0) {
            return true;
        }
        long now = System.currentTimeMillis();
        double scrollDelta = -delta * 18.0;
        if (now - lastScrollTime < 200) {
            scrollVelocity += scrollDelta * 0.5;
        } else {
            scrollVelocity = scrollDelta;
        }
        lastScrollTime = now;
        setScrollOffset((int) (scrollOffset + scrollDelta));
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (searchBox != null && searchBox.visible
                && contains(searchBox.getX(), searchBox.getY(), searchBox.getWidth(), searchBox.getHeight(), mouseX, mouseY)) {
            clearEditFocus();
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (contains(searchRect, mouseX, mouseY)) {
            clearEditFocus();
            if (searchBox != null) {
                setFocused(searchBox);
                searchBox.setFocused(true);
            }
            return true;
        }
        for (ConfigEntry entry : configEntries) {
            AbstractWidget widget = entry.widget();
            if (widget != null && widget.visible
                    && contains(widget.getX() - 3, widget.getY() - 2, widget.getWidth() + 6, widget.getHeight() + 4, mouseX, mouseY)) {
                clearEditFocus();
                return super.mouseClicked(mouseX, mouseY, button);
            }
        }
        clearEditFocus();

        long now = System.currentTimeMillis();
        if (contains(resetRect, mouseX, mouseY)) {
            doReset();
            return true;
        }
        if (contains(backRect, mouseX, mouseY)) {
            onClose();
            return true;
        }
        for (int i = 0; i < groups.size(); i++) {
            int iy = navTop + i * navItemHeight;
            if (contains(rail.left() + 4, iy, Math.max(0, rail.width() - 8), Math.max(4, navItemHeight - 1), mouseX, mouseY)) {
                SettingGroup group = groups.get(i);
                if (!group.id.equals(activeGroupId) || !rawQuery.isEmpty()) {
                    activeGroupId = group.id;
                    rawQuery = "";
                    query = "";
                    if (searchBox != null) {
                        searchBox.setValue("");
                        searchBox.setSuggestion("搜索配置");
                    }
                    scrollOffset = 0;
                    scrollVelocity = 0;
                    rebuildRows();
                }
                return true;
            }
        }
        if (showDeck) {
            for (int i = 0; i < 4; i++) {
                if (contains(pieceRects[i], mouseX, mouseY)) {
                    selectedPiece = i;
                    piecePulseUntil = now + 420;
                    return true;
                }
            }
        }
        RowView rv = rowAt(mouseX, mouseY);
        if (rv != null) {
            ConfigEntry entry = rv.entry;
            int top = listView.top() + rv.y - scrollOffset;
            int centerY = top + rv.h / 2;
            int listW = listView.width();
            int sw = sliderWidth(listW);
            if (entry.isToggle()) {
                int ctrlX = listView.right() - 8 - controlWidth(entry, sw);
                if (contains(ctrlX - 2, centerY - 9, controlWidth(entry, sw) + 4, 18, mouseX, mouseY)) {
                    entry.toggle();
                    return true;
                }
            } else {
                int ctrlX = listView.right() - 8 - controlWidth(entry, sw);
                if (contains(ctrlX - 2, centerY - 7, sw + 4, 14, mouseX, mouseY)) {
                    draggingEntry = entry;
                    dragSliderLeft = ctrlX;
                    dragSliderWidth = sw;
                    updateSliderFromMouse(entry, mouseX);
                    return true;
                }
            }
        }
        if (maxScrollOffset > 0 && contains(scrollbar.left() - 2, scrollbar.top(), scrollbar.width() + 4, scrollbar.height(), mouseX, mouseY)) {
            if (contains(scrollbarHandle, mouseX, mouseY)) {
                isDraggingScrollbar = true;
                return true;
            }
            double clickPosition = (mouseY - scrollbar.top()) / Math.max(1.0, scrollbar.height());
            setScrollOffset((int) (clickPosition * maxScrollOffset));
            isDraggingScrollbar = true;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0 && draggingEntry != null) {
            updateSliderFromMouse(draggingEntry, mouseX);
            return true;
        }
        if (isDraggingScrollbar && maxScrollOffset > 0) {
            scrollVelocity = 0;
            double ratio = (mouseY - scrollbar.top() - scrollbarHandle.height() / 2.0)
                    / Math.max(1.0, scrollbar.height() - scrollbarHandle.height());
            setScrollOffset((int) (ratio * maxScrollOffset));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    private void updateSliderFromMouse(ConfigEntry entry, double mouseX) {
        double ratio = Mth.clamp((mouseX - dragSliderLeft) / Math.max(1.0, dragSliderWidth), 0.0, 1.0);
        entry.setSliderValue(entry.sliderMin() + ratio * (entry.sliderMax() - entry.sliderMin()));
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            draggingEntry = null;
            isDraggingScrollbar = false;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && !rawQuery.isEmpty()) {
            rawQuery = "";
            query = "";
            if (searchBox != null) {
                searchBox.setValue("");
                searchBox.setSuggestion("搜索配置");
            }
            rebuildRows();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_SLASH && !(getFocused() instanceof EditBox)) {
            clearEditFocus();
            if (searchBox != null) {
                setFocused(searchBox);
                searchBox.setFocused(true);
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void doReset() {
        resetToDefaults();
        syncEntriesFromConfig();
        rawQuery = "";
        query = "";
        if (searchBox != null) {
            searchBox.setValue("");
            searchBox.setSuggestion("搜索配置");
        }
        activeGroupId = groups.isEmpty() ? activeGroupId : groups.get(0).id;
        scrollOffset = 0;
        scrollVelocity = 0;
        draggingEntry = null;
        isDraggingScrollbar = false;
        rebuildRows();
        resetFlashUntil = System.currentTimeMillis() + 1100;
    }

    /** 刷新全部防护层的开关（界面改值后立刻生效，不依赖配置重载事件）。 */
    private static void refreshWards() {
        committee.nova.mods.avaritia.ward.InfinityWard.refresh();
        committee.nova.mods.avaritia.ward.hold.HoldWard.refresh();
        committee.nova.mods.avaritia.ward.mobility.MobilityWard.refresh();
        committee.nova.mods.avaritia.ward.aim.AimWard.refresh();
    }

    @Override
    public void onClose() {
        // ★ 把界面里改过的值落盘：ForgeConfigSpec 的 set() 只改内存，
        // 不 save 的话重启就回退（此前本项目一直缺这一步）。
        try {
            ModConfig.COMMON.save();
            ModConfig.CLIENT.save();
        } catch (Throwable ignored) {
            // Config may not be loaded yet.
        }
        minecraft.setScreen(parent);
    }

    // ---------------------------------------------------------------------
    // entries
    // ---------------------------------------------------------------------

    private static final class SettingGroup {
        final String id;
        final Component name;
        final Component sub;
        final List<ConfigEntry> entries = new ArrayList<>();

        SettingGroup(String id, Component name, Component sub) {
            this.id = id;
            this.name = name;
            this.sub = sub;
        }
    }

    private static final class RowView {
        final ConfigEntry entry;
        final int order;
        final int y;
        final int h;
        final List<FormattedCharSequence> lines;
        final boolean truncated;

        RowView(ConfigEntry entry, int order, int y, int h, List<FormattedCharSequence> lines, boolean truncated) {
            this.entry = entry;
            this.order = order;
            this.y = y;
            this.h = h;
            this.lines = lines;
            this.truncated = truncated;
        }
    }

    private abstract static class ConfigEntry {
        final String key;
        final Component title;
        final Component description;

        ConfigEntry(String key, Component title, Component description) {
            this.key = key;
            this.title = title;
            this.description = description;
        }

        abstract boolean isToggle();

        abstract boolean isEnabled();

        abstract boolean isModified();

        abstract void toggle();

        abstract void syncFromConfig();

        @Nullable
        AbstractWidget widget() {
            return null;
        }

        boolean hasSlider() {
            return false;
        }

        double sliderValue() {
            return 0.0;
        }

        double sliderMin() {
            return 0.0;
        }

        double sliderMax() {
            return 1.0;
        }

        void setSliderValue(double value) {
        }
    }

    private static final class BooleanEntry extends ConfigEntry {
        private boolean value;
        private final boolean defaultValue;
        private final Consumer<Boolean> onValueChange;
        private final Supplier<Boolean> valueSupplier;

        BooleanEntry(String key, Component title, Component description, boolean initialValue, boolean defaultValue,
                     Consumer<Boolean> onValueChange, Supplier<Boolean> valueSupplier) {
            super(key, title, description);
            this.value = initialValue;
            this.defaultValue = defaultValue;
            this.onValueChange = onValueChange;
            this.valueSupplier = valueSupplier;
        }

        @Override
        boolean isToggle() {
            return true;
        }

        @Override
        boolean isEnabled() {
            return value;
        }

        @Override
        boolean isModified() {
            return value != defaultValue;
        }

        @Override
        void toggle() {
            boolean next = !value;
            value = next;
            onValueChange.accept(next);
        }

        @Override
        void syncFromConfig() {
            value = Boolean.TRUE.equals(valueSupplier.get());
        }
    }

    private static final class NumberEntry extends ConfigEntry {
        enum Kind {INT, LONG, DOUBLE}

        final Kind kind;
        final double min;
        final double max;
        final double defaultValue;
        final String unit;
        final DoubleConsumer onValueChange;
        final DoubleSupplier valueSupplier;
        @Nullable
        RangedEditBox editBox;
        private double value;

        NumberEntry(String key, Component title, Component description, Kind kind, double initialValue,
                    double min, double max, double defaultValue, String unit,
                    DoubleConsumer onValueChange, DoubleSupplier valueSupplier) {
            super(key, title, description);
            this.kind = kind;
            this.value = initialValue;
            this.min = min;
            this.max = max;
            this.defaultValue = defaultValue;
            this.unit = unit;
            this.onValueChange = onValueChange;
            this.valueSupplier = valueSupplier;
        }

        @Override
        boolean isToggle() {
            return false;
        }

        @Override
        boolean isEnabled() {
            return false;
        }

        @Override
        boolean isModified() {
            return Math.abs(value - defaultValue) > (kind == Kind.DOUBLE ? 1e-6 : 0.0);
        }

        @Override
        void toggle() {
        }

        @Override
        void syncFromConfig() {
            value = valueSupplier.getAsDouble();
            if (editBox != null) {
                editBox.setValue(format(value));
            }
        }

        @Override
        @Nullable
        AbstractWidget widget() {
            return editBox;
        }

        @Override
        boolean hasSlider() {
            return true;
        }

        @Override
        double sliderValue() {
            return value;
        }

        @Override
        double sliderMin() {
            return min;
        }

        @Override
        double sliderMax() {
            return max;
        }

        @Override
        void setSliderValue(double raw) {
            double clamped = Mth.clamp(raw, min, max);
            double next = switch (kind) {
                case INT, LONG -> Math.rint(clamped);
                case DOUBLE -> Math.round(clamped * 100.0) / 100.0;
            };
            next = Math.max(min, Math.min(max, next));
            value = next;
            onValueChange.accept(next);
            if (editBox != null) {
                editBox.setValue(format(next));
            }
        }

        void initEditBox(Font font) {
            if (editBox != null) {
                return;
            }
            RangedEditBox box = new RangedEditBox(font, 0, 0, 38, 12, Component.empty(), min, max, kind != Kind.DOUBLE);
            box.setBordered(false);
            box.setTextColor(C_TEXT);
            box.setMaxLength(kind == Kind.LONG ? 15 : 10);
            box.setFilter(text -> {
                if (text.isEmpty() || text.equals("-") || (kind == Kind.DOUBLE && text.equals("."))) {
                    return true;
                }
                return switch (kind) {
                    case INT -> text.matches("-?\\d{0,10}");
                    case LONG -> text.matches("-?\\d{0,15}");
                    case DOUBLE -> text.matches("-?\\d{0,10}(\\.\\d{0,4})?");
                };
            });
            box.setResponder(text -> {
                if (text == null || text.isEmpty() || text.equals("-") || text.equals(".")) {
                    return;
                }
                try {
                    double parsed = switch (kind) {
                        case INT -> Integer.parseInt(text);
                        case LONG -> Long.parseLong(text);
                        case DOUBLE -> Double.parseDouble(text);
                    };
                    value = parsed;
                    onValueChange.accept(parsed);
                } catch (NumberFormatException ignored) {
                }
            });
            editBox = box;
        }

        String format(double raw) {
            if (kind != Kind.DOUBLE) {
                return String.valueOf((long) Math.rint(raw));
            }
            if (Math.abs(raw - Math.rint(raw)) < 1e-9) {
                return String.valueOf((long) Math.rint(raw));
            }
            String s = String.format(Locale.ROOT, "%.2f", raw);
            while (s.endsWith("0")) {
                s = s.substring(0, s.length() - 1);
            }
            if (s.endsWith(".")) {
                s = s.substring(0, s.length() - 1);
            }
            return s;
        }
    }

    private static class RangedEditBox extends EditBox {
        private final double min;
        private final double max;
        private final boolean isInteger;

        public RangedEditBox(Font font, int x, int y, int width, int height, Component component,
                             double min, double max, boolean isInteger) {
            super(font, x, y, width, height, component);
            this.min = min;
            this.max = max;
            this.isInteger = isInteger;
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            boolean result = super.keyPressed(keyCode, scanCode, modifiers);
            if (keyCode == 257 || keyCode == 335) {
                validateAndCorrectValue();
            }
            return result;
        }

        @Override
        public void setFocused(boolean focused) {
            if (!focused && this.isFocused()) {
                validateAndCorrectValue();
            }
            super.setFocused(focused);
        }

        private void validateAndCorrectValue() {
            String text = getValue();
            if (text.isEmpty()) {
                return;
            }
            try {
                if (isInteger) {
                    long val = Long.parseLong(text);
                    if (val > max) {
                        setValue(String.valueOf((long) max));
                        moveCursorTo(0);
                    } else if (val < min) {
                        setValue(String.valueOf((long) min));
                        moveCursorTo(0);
                    }
                } else {
                    double val = Double.parseDouble(text);
                    if (val > max) {
                        setValue(String.valueOf(max));
                        moveCursorTo(0);
                    } else if (val < min) {
                        setValue(String.valueOf(min));
                        moveCursorTo(0);
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }
}
