package committee.nova.mods.avaritia.ward;

import net.minecraft.world.entity.LivingEntity;

/**
 * 给 {@code InfinitySwordItem.die()} 用的判定桥。
 *
 * <h3>为什么需要单独一个类</h3>
 * <p>{@code InfinitySwordItem} 在 {@code common.item.tools.infinity} 包里，
 * 直接依赖 {@code ward.InfinityWard} 会让两边耦合，而那个类还要被 Mixin 之外的
 * 很多地方引用。这里只暴露一个语义明确的静态方法，避免把整条防护链的 API 摊到剑上。</p>
 */
public final class WardGuard {

    private WardGuard() {
    }

    /**
     * 死亡事件被取消后，是否要把这个实体"救回来"（回 1 点血）。
     *
     * <p><b>只对自己人。</b>穿齐四件无尽甲的玩家 / 女仆。</p>
     *
     * <p>历史教训：早先这里无条件回血，结果是整合包里任何取消
     * {@code LivingDeathEvent} 的模组（死亡替代类、复活类）一拦，
     * 怪物就永远剩 1 滴血、杀不死。事件被取消 = 它不该死，
     * 普通生物不需要我们补血，交回给它原本的取消者即可。</p>
     */
    public static boolean shouldResurrect(LivingEntity victim) {
        if (victim == null) {
            return false;
        }
        return InfinityWard.hasFullSet(victim);
    }
}
