package committee.nova.mods.avaritia.ward.client;

import committee.nova.mods.avaritia.ward.ErasureWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端防护（自永恒之爱移植）—— 死亡界面拦截 + 每 tick 状态修复。
 *
 * <h2>为什么客户端要单独一层</h2>
 * <p>服务端能拦住一切「直接致死」的步骤（血量写 0 / die / 清除），但对手可以在
 * <b>客户端</b>篡改 {@code getHealth / isDeadOrDying / isAlive / isRemoved / getRemovalReason}
 * 的语义（PostMixin 阶段改写），让客户端以为自己死了：</p>
 * <ul>
 *   <li>弹出死亡界面（被迫点重生，重生流程会把玩家真正换掉）；</li>
 *   <li>播死亡动画、屏幕变红、输入被死亡界面接管。</li>
 * </ul>
 * <p>本服的做法是「死亡界面根本不出现」：{@code Minecraft.setScreen} 头取消 +
 * {@code Screen.render} 头关闭 + 每 tick 巡检三重拦截，识别规则照抄永恒之爱：
 * {@code instanceof DeathScreen}、类名含 {@code death}/{@code dead}、标题含「死」或 {@code dead}
 * （覆盖第三方自定义死亡界面）。</p>
 *
 * <h2>每 tick 修复</h2>
 * <p>客户端持续把被写脏的状态压回健康值：{@code dead=false}、清 {@code removalReason}、
 * 受伤/死亡计时清零、强制血量同步槽、姿势 DYING→STANDING、塞回 {@code ClientLevel}
 * 实体表与 tick 列表、位置非法时回传安全点。与死亡界面拦截形成双保险。</p>
 *
 * <p>全部为通用行为判定，不出现任何第三方模组名。</p>
 */
public final class ClientWard {

    /** 安全点记忆：UUID → 最近一次合法位置。跨维度 / 登出时清除。 */
    private static final Map<UUID, Vec3> SAFE_POSITIONS = new ConcurrentHashMap<>();

    /** 世界边界（与原版传送门/反作弊一致的量级）。 */
    private static final double COORD_LIMIT = 3.0E7D;
    /** Y 合法性余量。 */
    private static final double Y_MARGIN = 64.0D;

    private ClientWard() {
    }

    // ---------------------------------------------------------------- 判定

    /** 客户端判定对象：本地玩家且四件套穿齐（不区分端，客户端专用入口）。 */
    public static boolean isProtectedClient() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && InfinityWard.hasFullSet(player);
    }

    /**
     * 死亡界面识别（移植自永恒之爱 ClientProtection）：
     * <ol>
     *   <li>{@code instanceof DeathScreen}；</li>
     *   <li>类简单名含 {@code death} / {@code dead}（第三方自定义死亡界面）；</li>
     *   <li>标题文本含「死」或 {@code dead}。</li>
     * </ol>
     */
    public static boolean isDeathScreen(Screen screen) {
        if (screen == null) {
            return false;
        }
        if (screen instanceof DeathScreen) {
            return true;
        }
        String simpleName = screen.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        if (simpleName.contains("death") || simpleName.contains("dead")) {
            return true;
        }
        var title = screen.getTitle();
        if (title == null) {
            return false;
        }
        String text = title.getString();
        return text.contains("死") || text.toLowerCase(Locale.ROOT).contains("dead");
    }

    /** 当前屏幕是死亡界面且佩戴者受保护时，直接关掉。 */
    public static void closeDeathScreen(Minecraft minecraft) {
        if (minecraft == null) {
            return;
        }
        if (!isProtectedClient()) {
            return;
        }
        if (isDeathScreen(minecraft.screen)) {
            minecraft.setScreen(null);
        }
    }

    // ---------------------------------------------------------------- 位置

    /** 位置合法性：有限性 + 世界边界 + Y 范围（移植自永恒之爱）。 */
    public static boolean isValidPosition(Vec3 pos, ClientLevel level) {
        if (pos == null || level == null) {
            return false;
        }
        if (!Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)) {
            return false;
        }
        if (Math.abs(pos.x) >= COORD_LIMIT || Math.abs(pos.z) >= COORD_LIMIT) {
            return false;
        }
        return pos.y >= level.getMinBuildHeight() - Y_MARGIN
                && pos.y <= level.getMaxBuildHeight() + Y_MARGIN;
    }

    /** 维度切换 / 登出时丢掉安全点。 */
    public static void forget(UUID id) {
        SAFE_POSITIONS.remove(id);
    }

    // ---------------------------------------------------------------- 每 tick 修复

    /**
     * 客户端每 tick 状态修复。
     *
     * @param recordOnly true = 只记录安全点（tick 起始阶段）；false = 全量修复
     */
    public static void repair(Minecraft minecraft, boolean recordOnly) {
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || level == null) {
            return;
        }
        if (!InfinityWard.hasFullSet(player)) {
            SAFE_POSITIONS.remove(player.getUUID());
            return;
        }
        closeDeathScreen(minecraft);
        if (recordOnly) {
            if (isValidPosition(player.position(), level)) {
                SAFE_POSITIONS.put(player.getUUID(), player.position());
            }
            return;
        }
        try {
            repairState(player);
            repairMembership(player, level);
            repairPosition(player, level);
        } catch (Throwable ignored) {
            // 修复逻辑任何一步失败都不能炸进 tick 循环
        }
    }

    /** 清被写脏的生命期/表现状态（死亡计时、隐身、冻结、窒息、无重力、摩擦丢弃、姿势、血槽）。 */
    private static void repairState(LocalPlayer player) {
        player.dead = false;
        ErasureWard.clearVolatileState(player);
        player.hurtTime = 0;
        player.hurtDuration = 0;
        player.deathTime = 0;
        player.setNoGravity(false);
        player.setDiscardFriction(false);
        player.setTicksFrozen(0);
        player.setAirSupply(player.getMaxAirSupply());
        // 把血量同步槽强制回健康值：客户端渲染/判定读的就是这个槽
        float protectedHealth = Math.max(1.0F, player.getMaxHealth());
        try {
            if (player.getEntityData().get(LivingEntity.DATA_HEALTH_ID) < protectedHealth) {
                player.getEntityData().set(LivingEntity.DATA_HEALTH_ID, protectedHealth);
            }
        } catch (Throwable ignored) {
            // 数据对象未就绪时忽略
        }
        if (player.getPose() == Pose.DYING) {
            player.setPose(Pose.STANDING);
        }
    }

    /** 确保本地玩家仍在 ClientLevel 的实体表与 tick 列表里（被摘除时塞回）。 */
    private static void repairMembership(LocalPlayer player, ClientLevel level) {
        try {
            var accessor = (committee.nova.mods.avaritia.init.mixins.InfinityClientLevelAccessor) level;
            if (level.getEntity(player.getId()) != player) {
                accessor.avaritia$addEntity(player.getId(), player);
            }
            var tickList = accessor.avaritia$tickingEntities();
            if (!tickList.contains(player)) {
                tickList.add(player);
            }
        } catch (Throwable ignored) {
            // accessor 注入失败时忽略（理论不该发生）
        }
    }

    /** 位置非法时回传安全点（上一合法位置，没有则出生点），并清零速度。 */
    private static void repairPosition(LocalPlayer player, ClientLevel level) {
        if (isValidPosition(player.position(), level)) {
            return;
        }
        Vec3 safe = SAFE_POSITIONS.get(player.getUUID());
        if (safe == null) {
            BlockPos spawn = level.getSharedSpawnPos();
            safe = new Vec3(spawn.getX() + 0.5D,
                    Math.max(spawn.getY(), level.getMinBuildHeight() + 1),
                    spawn.getZ() + 0.5D);
        }
        player.setPosRaw(safe.x, safe.y, safe.z);
        player.setDeltaMovement(Vec3.ZERO);
        SAFE_POSITIONS.put(player.getUUID(), safe);
    }
}
