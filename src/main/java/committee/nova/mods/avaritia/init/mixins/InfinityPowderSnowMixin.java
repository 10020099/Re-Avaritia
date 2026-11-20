package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.PowderSnowBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 细雪陷入豁免：无尽四件套佩戴者可以踩在细雪顶上不陷进去。
 *
 * <h2>为什么单靠 {@link InfinityTerrainWalkMixin} 不够</h2>
 * <p>原版 {@code PowderSnowBlock.getCollisionShape} 对「没有皮革靴且不在
 * {@code POWDER_SNOW_WALKABLE_MOBS} 标签里」的实体返回空碰撞箱——也就是说
 * 身体会陷进细雪方块内部。陷进去之后：</p>
 * <ul>
 *   <li>{@code entityInside} 每 tick 写入 {@code stuckSpeedMultiplier (0.9, 1.5, 0.9)}
 *       （这一半由 {@code InfinityTerrainWalkMixin} 取消）；</li>
 *   <li>更关键的：腿部被细雪的 {@code FALLING_COLLISION_SHAPE} 挡住，
 *       跳跃时碰撞箱先撞到上方细雪——表现为「跳不高、爬不出来」，
 *       这一半与减速系数无关，只有「不陷进去」才能根治。</li>
 * </ul>
 *
 * <h2>实现</h2>
 * <p>{@code PowderSnowBlock.canEntityWalkOnPowderSnow(Entity)} 是原版给皮革靴和
 * {@code POWDER_SNOW_WALKABLE_MOBS} 标签的唯一白名单入口，
 * {@code getCollisionShape} 用它决定返回完整碰撞箱（站在顶上）还是空（陷入）。
 * 佩戴者在这里返回 true，效果与穿皮革靴完全一致：踩在细雪表面正常行走与跳跃，
 * {@code entityInside} 也不会被触发（身体不在方块内部）。</p>
 *
 * <h2>边界</h2>
 * <ul>
 *   <li>只对四件套佩戴者生效，其它实体（含其它生物）原版判定不动；</li>
 *   <li>这是「额外放行」：原版两条白名单（标签/皮革靴）逻辑原样保留。</li>
 * </ul>
 */
@Mixin(PowderSnowBlock.class)
public abstract class InfinityPowderSnowMixin {

    @Inject(method = "canEntityWalkOnPowderSnow", at = @At("HEAD"), cancellable = true)
    private static void avaritia$powderSnowWalkable(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = entity instanceof LivingEntity living ? living : null;
        if (self != null && InfinityWard.hasFullSet(self)) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }
}
