package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 玩家存档卫生（移植自永恒之爱 PlayerDataStorageMixin）。
 *
 * <h2>拦什么</h2>
 * <p>「存盘时杀死」是一种隐蔽手法：把 0 血 / 非法坐标 / 死亡计时写进你的存档，
 * 下次进游戏直接死出生点。这里在 <b>读档返回时</b> 对数据做卫生检查：</p>
 * <ul>
 *   <li>坐标非法（非有限 / 出世界边界 / Y 越界）→ 重写为安全点（出生点 + 0.5），速度清零；</li>
 *   <li>血量 ≤ 0 或非有限 → 回 20，并清 DeathTime / HurtTime；</li>
 *   <li>FallDistance 清零、OnGround 置否、Air 补满。</li>
 * </ul>
 * <p>以及 <b>存档前</b>：玩家位置已非法时先拉回安全点再落盘，不让脏坐标进存档。</p>
 *
 * <p>仅对四件套受保护玩家生效；全部 vanilla 语义，无模组名。</p>
 */
@Mixin(PlayerDataStorage.class)
public abstract class InfinityPlayerDataStorageMixin {

    /** 世界边界（与原版反作弊一致的量级）。 */
    private static final double COORD_LIMIT = 3.0E7D;
    /** Y 合法性余量。 */
    private static final double Y_MARGIN = 64.0D;

    @Inject(method = "load", at = @At("RETURN"))
    private void avaritia$sanitizeLoadedData(Player player, CallbackInfoReturnable<CompoundTag> cir) {
        if (!InfinityWard.NBT_WARD) {
            return;
        }
        CompoundTag tag = cir.getReturnValue();
        if (tag == null || !committee.nova.mods.avaritia.ward.InfinityWard.hasFullSet(player)) {
            return;
        }
        sanitize(player, tag);
    }

    @Inject(method = "save", at = @At("HEAD"))
    private void avaritia$fixPositionBeforeSave(Player player, CallbackInfo ci) {
        if (!InfinityWard.NBT_WARD) {
            return;
        }
        if (player.level() == null || !InfinityWard.hasFullSet(player)) {
            return;
        }
        if (!isValid(player.level(), player.position())) {
            Vec3 safe = safePoint(player.level());
            player.moveTo(safe.x, safe.y, safe.z);
            player.setDeltaMovement(Vec3.ZERO);
            player.fallDistance = 0.0F;
        }
    }

    private static void sanitize(Player player, CompoundTag tag) {
        Level level = player.level();
        ListTag pos = tag.getList("Pos", Tag.TAG_DOUBLE);
        double x = pos.size() >= 3 ? pos.getDouble(0) : player.getX();
        double y = pos.size() >= 3 ? pos.getDouble(1) : player.getY();
        double z = pos.size() >= 3 ? pos.getDouble(2) : player.getZ();
        if (level == null || !isValid(level, new Vec3(x, y, z))) {
            Vec3 safe = safePoint(level);
            ListTag newPos = new ListTag();
            newPos.add(DoubleTag.valueOf(safe.x));
            newPos.add(DoubleTag.valueOf(safe.y));
            newPos.add(DoubleTag.valueOf(safe.z));
            tag.put("Pos", newPos);
            ListTag motion = new ListTag();
            motion.add(DoubleTag.valueOf(0.0D));
            motion.add(DoubleTag.valueOf(0.0D));
            motion.add(DoubleTag.valueOf(0.0D));
            tag.put("Motion", motion);
            tag.putFloat("FallDistance", 0.0F);
            tag.putBoolean("OnGround", false);
            tag.putShort("Air", (short) 300);
            tag.putShort("DeathTime", (short) 0);
            tag.putShort("HurtTime", (short) 0);
        }
        float health = tag.getFloat("Health");
        if (!Float.isFinite(health) || health <= 0.0F) {
            tag.putFloat("Health", 20.0F);
            tag.putShort("DeathTime", (short) 0);
            tag.putShort("HurtTime", (short) 0);
        }
    }

    private static boolean isValid(Level level, Vec3 pos) {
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

    private static Vec3 safePoint(Level level) {
        if (level != null) {
            BlockPos spawn = level.getSharedSpawnPos();
            return new Vec3(spawn.getX() + 0.5D,
                    Math.max(spawn.getY(), level.getMinBuildHeight() + 1),
                    spawn.getZ() + 0.5D);
        }
        return new Vec3(0.5D, 100.0D, 0.5D);
    }
}
