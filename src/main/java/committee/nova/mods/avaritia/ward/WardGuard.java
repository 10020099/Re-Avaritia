package committee.nova.mods.avaritia.ward;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;

/** Shared ownership and resurrection guards used by InfinitySwordItem. */
public final class WardGuard {

    private WardGuard() {
    }

    /** True for the attacker's own tamed pet maid, independently of armor protection. */
    public static boolean isOwnedMaid(Player attacker, LivingEntity victim) {
        if (attacker == null || victim == null || !MaidCompat.isMaid(victim)
                || !(victim instanceof TamableAnimal pet) || !pet.isTame()) {
            return false;
        }
        return attacker.getUUID().equals(pet.getOwnerUUID());
    }

    /**
     * Death was cancelled: should the Infinity set resurrect this victim to 1 HP?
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
