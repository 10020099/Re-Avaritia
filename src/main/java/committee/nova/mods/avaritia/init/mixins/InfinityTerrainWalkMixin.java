package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 地形减速豁免（蛛网/细雪陷入）：无尽四件套佩戴者不再被写入减速系数。
 *
 * <h2>原版机制</h2>
 * <p>{@code Entity.makeStuckInBlock} 是「方块让你变慢」的公共入口，写入
 * {@code stuckSpeedMultiplier}，在 {@code move()} 里对位移向量做乘法：</p>
 * <ul>
 *   <li>{@code WebBlock.entityInside} → {@code (0.25, 0.05, 0.25)} —— 蛛网：移动慢 4 倍、
 *       几乎跳不起来、缓慢下沉；</li>
 *   <li>{@code PowderSnowBlock.entityInside} → {@code (0.9, 1.5, 0.9)} —— 细雪：陷入后
 *       下沉更快、横向走不动。</li>
 * </ul>
 *
 * <p>佩戴者直接取消：系数不会被写入，{@code move()} 里乘到的是零向量
 * （原版逻辑：系数平方 &le; 1e-7 就跳过乘法），蛛网里如常行走。</p>
 *
 * <h2>为什么这还不够细雪</h2>
 * <p>细雪的「陷进去跳不高」还有第二个来源：没穿皮革靴时 {@code getCollisionShape}
 * 对陷入者返回 {@code FALLING_COLLISION_SHAPE} 挡住腿部碰撞箱——那只由
 * {@link InfinityPowderSnowMixin}（{@code canEntityWalkOnPowderSnow} 返回 true）解决。
 * 两个 mixin 各管一段。</p>
 *
 * <h2>边界</h2>
 * <ul>
 *   <li>只对四件套佩戴者生效，其它实体原版判定不动；</li>
 *   <li>蜂蜜块不走这个入口（它有自己的滑落与跳跃处理），灵魂沙/泥巴走
 *       {@code getSpeedFactor}，都不受影响——本 mixin 只豁免蛛网与细雪；</li>
 *   <li>冰冻伤害已由 {@code FREEZE_IMMUNE_WEARABLES} 标签（物品数据生成阶段）防护，
 *       本 mixin 补的是移动侧。</li>
 * </ul>
 */
@Mixin(Entity.class)
public abstract class InfinityTerrainWalkMixin {

    @Inject(method = "makeStuckInBlock", at = @At("HEAD"), cancellable = true)
    private void avaritia$noStuckInBlock(net.minecraft.world.level.block.state.BlockState state,
                                         net.minecraft.world.phys.Vec3 multiplier, CallbackInfo ci) {
        // mixin 类不能 extends 目标类，用 instanceof 判「this 是否为 LivingEntity」
        if ((Object) this instanceof LivingEntity self && InfinityWard.hasFullSet(self)) {
            ci.cancel();
        }
    }
}
