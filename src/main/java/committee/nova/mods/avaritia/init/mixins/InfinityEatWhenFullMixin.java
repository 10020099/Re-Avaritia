package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 满饱食度也允许进食（无尽四件套佩戴者）。
 *
 * <h2>为什么挂 {@code canEat}</h2>
 * <p>无尽套恒定锁满饱食度（{@code AbilityHandler} 每 tick {@code setFoodLevel(20)}），
 * 原版 {@code Item.use} 的进食入口判定：</p>
 * <pre>
 * if (p_41433_.canEat(itemstack.getFoodProperties(...).canAlwaysEat()))
 *     p_41433_.startUsingItem(...)   // 才开始吃
 * else return fail;
 * </pre>
 * <p>佩戴者 {@code needsFood()} 恒 false、又不是创造模式，食物永远走 {@code fail}——
 * 连"开始吃"都进不去。而 {@code canEat} 之后的整条结算链一并被卡死：</p>
 * <ul>
 *   <li>{@code Player.eat} → {@code awardStat(Stats.ITEM_USED)} ——
 *       <b>按食物种类/数量计数加血上限的模组统计不到</b>；</li>
 *   <li>{@code CriteriaTriggers.CONSUME_ITEM.trigger} ——
 *       <b>靠吃东西完成的整合包任务进度不触发</b>；</li>
 *   <li>{@code addEatEffect} —— 食物附带的增益/特殊效果拿不到；</li>
 *   <li>{@code itemstack.shrink(1)} —— 物品不会被消耗。</li>
 * </ul>
 *
 * <h2>实现</h2>
 * <p>对四件套佩戴者在 HEAD 强制放行（{@code cir.setReturnValue(true)}）。
 * 饱食度数值本身不受影响：{@code FoodData.eat} 里
 * {@code min(nutrition + foodLevel, 20)} 恒为 20，吃什么都不动；
 * {@code AbilityHandler} 的每 tick 锁也会把任何波动立刻抹平。
 * 完整进食动作（嚼动画、打嗝音效、扣物品、计数、进度、效果）原样发生——
 * vc 的需求就是"真的能吃"，而不是只借效果。</p>
 *
 * <h2>边界</h2>
 * <ul>
 *   <li>只对四件套佩戴者生效，其他玩家原版判定不动；</li>
 *   <li>配置键 {@code config.avaritia.infinity_eat_when_full}（默认开），
 *       GUI「杂项」分组可关；</li>
 *   <li>腐肉/毒土豆这类有害食物同样能吃——它们的效果照常上，
 *       但有害效果会被超级防御的效果拦截层（{@code EFFECT_WARD}）拦下，
 *       佩戴者实际免疫。想吃出负面状态得先关超级防御，不在本功能范围内。</li>
 * </ul>
 */
@Mixin(Player.class)
public abstract class InfinityEatWhenFullMixin {

    @Inject(method = "canEat", at = @At("HEAD"), cancellable = true)
    private void avaritia$eatWhenFull(boolean ignoreHunger, CallbackInfoReturnable<Boolean> cir) {
        if (!ModConfig.InfinityEatWhenFull.get()) {
            return;
        }
        Player self = (Player) (Object) this;
        // 复用读侧守卫同一套四件套判定（玩家走 ToolUtils.isInfinite），
        // 不新写判定，避免两处口径漂移。
        if (committee.nova.mods.avaritia.ward.InfinityWard.hasFullSet(self)) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }
}
