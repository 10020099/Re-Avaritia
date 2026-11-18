package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.HealthConsistency;
import committee.nova.mods.avaritia.ward.HealthWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 读侧权威：受保护实体的 {@code getHealth()} 返回<b>本模组自己的值</b>，双端一致。
 *
 * <h2>为什么必须覆盖服务端（这里曾经只覆盖了客户端）</h2>
 * <p>原版里，「血量」不是一个数字，而是一条判定链：</p>
 * <pre>
 * getHealth() &lt;= 0
 *   → isDeadOrDying()  → true
 *     → LivingEntity.tick() 里 if (isDeadOrDying()) tickDeath()
 *       → tickDeath(): ++deathTime; if (deathTime == 20) remove(KILLED)
 * </pre>
 *
 * <p>整条链的<b>唯一入口</b>是 {@code getHealth()}。谁控制了它的返回值，
 * 谁就控制了「这个实体是否还活着」。</p>
 *
 * <p>之前的实现只在客户端覆盖，理由是「服务端若永远返回 1，血量地板看到 1 就以为没事」。
 * 那个顾虑现在不成立了：地板层已经改为读同步槽的存储值（{@code HealthWard#rawHealth}），
 * 不再依赖 {@code getHealth()}。所以服务端可以放心接管。</p>
 *
 * <h2>为什么读自己的影子值，而不是同步槽</h2>
 * <p>同步槽同样会被外部直写——有一条常见路径是「用被夹过的 {@code getHealth()} 回写槽」，
 * 于是槽和读数一起变成 0。**两者都是对方能改的量，都不能当真值。**</p>
 *
 * <p>{@link HealthWard} 里的影子值是本模组的私有状态，任何外部手法都碰不到它。
 * 它才是唯一可信的来源。</p>
 *
 * <h2>覆盖之后会发生什么</h2>
 * <ul>
 *   <li>{@code isDeadOrDying()} → 走的是 {@code getHealth() <= 0}，于是恒为 false；</li>
 *   <li>{@code tickDeath()} 永不被调用 → 实体永不被移除 → <b>死亡与重生循环彻底断开</b>；</li>
 *   <li>怪物 AI 的目标筛选读到「活着」→ 继续正常攻击你；</li>
 *   <li>{@code hurt()} 内部读 {@code getHealth()} 算扣血 → 扣不动 → 等效满血锁。</li>
 * </ul>
 *
 * <h2>安全边界</h2>
 * <ul>
 *   <li>只对四件套佩戴者生效（{@link InfinityWard#hasFullSet}），普通生物完全不受影响；</li>
 *   <li>影子值尚未建立（返回 {@code < 0}）时<b>不覆盖</b>，交回原实现；</li>
 *   <li>只在值确实更低时才改，避免无意义的返回值替换；</li>
 *   <li>注入点在 {@code RETURN}，不改变任何前置逻辑。</li>
 * </ul>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityHealthReadMixin {

    /**
     * Authority at the method entry. Return-value transformers run before the original
     * return instruction, so a RETURN-only guard can still be lowered afterwards.
     * Returning the authority here prevents those later transformer branches from
     * observing or rewriting the health value at all.
     */
    @Inject(method = "getHealth", at = @At("HEAD"), cancellable = true)
    private void avaritia$readAuthorityAtHead(CallbackInfoReturnable<Float> cir) {
        if (!InfinityWard.HEALTH_READ_WARD || !InfinityWard.HEALTH_AUTHORITY) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        if (!InfinityWard.hasFullSet(self)) {
            return;
        }
        float authority = HealthWard.shadowOf(self);
        if (!(authority > 0.0F)) {
            // On the client the shadow may not exist yet when the first SetHealth packet
            // arrives. Full-lock authority is the maximum health, so use it as the
            // entry fallback instead of exposing the packet's zero to input handling.
            authority = self.getMaxHealth();
        }
        if (authority > 0.0F && Float.isFinite(authority)) {
            cir.setReturnValue(authority);
        }
    }

    @Inject(method = "getHealth", at = @At("RETURN"), cancellable = true)
    private void avaritia$readAuthority(CallbackInfoReturnable<Float> cir) {
        if (!InfinityWard.HEALTH_READ_WARD) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;

        // 影子值是本模组维护的权威值；还没建立时（-1）不接管
        float authority = HealthWard.shadowOf(self);
        if (authority < 0.0F) {
            return;
        }
        if (!InfinityWard.hasFullSet(self)) {
            return;
        }
        // 原值已经不低于权威值：没有撒谎，原样返回（最常见的情况）
        if (cir.getReturnValue() >= authority) {
            return;
        }
        cir.setReturnValue(authority);
    }

    /**
     * 顺手把同步槽也拉回权威值。
     *
     * <p>为什么读侧还要管写侧：客户端显示的血量来自同步槽，不是 {@code getHealth()}。
     * 槽被直写成 0 时，服务端判定虽然被上面救住了，客户端仍会播死亡动画。
     * 这里每次读数时顺手校正一次，成本极低（一次字段写），但能把画面一起修好。</p>
     */
    @Inject(method = "getHealth", at = @At("RETURN"))
    private void avaritia$repairSlot(CallbackInfoReturnable<Float> cir) {
        if (!InfinityWard.HEALTH_READ_WARD || !InfinityWard.HEALTH_AUTHORITY) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        if (self.level() == null || self.level().isClientSide()) {
            return;
        }
        float authority = HealthWard.shadowOf(self);
        if (authority <= 0.0F) {
            return;
        }
        if (!InfinityWard.hasFullSet(self)) {
            return;
        }
        Float stored = HealthConsistency.storedHealth(self);
        if (stored != null && stored < authority - 1.0E-3F) {
            HealthConsistency.forceStore(self, authority);
        }
    }
}
