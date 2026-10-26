package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 存活判定守卫：让佩戴者<b>永远被认为活着</b>。
 *
 * <h3>为什么这条是独立的一层</h3>
 * <p>原版 {@code LivingEntity.isAlive()} 的实现是：</p>
 * <pre>
 * return !this.isRemoved() &amp;&amp; this.getHealth() &gt; 0.0f;
 * </pre>
 * <p>它同时依赖「没被移除」和「血量大于 0」两件事。<b>所以哪怕没有模组去改类指针，
 * 只要有人把血量写成 0，{@code isAlive()} 就会返回 {@code false}</b>，后果是：</p>
 * <ul>
 *   <li>怪物 AI 的目标筛选（{@code NearestAttackableTargetGoal} 等）会把你过滤掉——
 *       表现就是「僵尸苦力怕都看不见我」；</li>
 *   <li>尸壳、监守者这类用不同感知通道的仍然能<b>发现</b>你（振动 / 嗅觉不查 {@code isAlive}），
 *       但真正出手前仍要过这一关，于是「只吼不打」；</li>
 *   <li>部分模组的「是否可攻击」判定同样读它。</li>
 * </ul>
 *
 * <h3>为什么拦在 RETURN 而不是 HEAD</h3>
 * <p>这条判定每 tick 会被调用成百上千次（每个 AI 目标、每次伤害、每次渲染可见性检查）。
 * 拦在 {@code RETURN}、且<b>只在原值已经是 false 时</b>才介入，等于正常情况零开销。</p>
 *
 * <h3>边界</h3>
 * <ul>
 *   <li>实体真的被移除（{@code isRemoved()}）时不撒谎——否则世界卸载、区块保存会卡住；</li>
 *   <li>只对四件套佩戴者生效；</li>
 *   <li>复用 {@link InfinityWard#DYING_WARD} 开关，与「永远不处于死亡过程中」同源。</li>
 * </ul>
 *
 * <p><b>注意它的局限</b>：如果对象头里的类指针被换成了一个<b>覆写了 {@code isAlive()} </b>
 * 的类，虚分派会走那个覆写，本注入不会执行。那种情况由
 * {@link committee.nova.mods.avaritia.ward.IdentityWard} 负责还原类指针来兜住。
 * 两层是互补关系，不是重复。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityAliveWardMixin {

    @Inject(method = "isAlive", at = @At("RETURN"), cancellable = true)
    private void avaritia$keepAlive(CallbackInfoReturnable<Boolean> cir) {
        // 原值已经是 true：最常见的路径，直接走
        if (Boolean.TRUE.equals(cir.getReturnValue())) {
            return;
        }
        if (!InfinityWard.DYING_WARD) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        // 真被移除就别撒谎
        if (self.isRemoved()) {
            return;
        }
        if (!InfinityWard.hasFullSet(self)) {
            return;
        }
        cir.setReturnValue(Boolean.TRUE);
    }
}
