package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.KillSettlement;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.ForgeHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 死亡事件重入抑制。
 *
 * <h3>要解决什么</h3>
 * <p>很多模组把「死亡后处理」写在自己的 {@code die(DamageSource)} 覆写里：</p>
 * <pre>
 * public void die(DamageSource source) {
 *     super.die(source);                       // 原版主体
 *     SomeDeathProcedure.execute(...);         // ← 授予进度、生成战利品箱
 * }
 * </pre>
 * <p>而寰宇剑的左键不走原版管线，{@code InfinitySwordItem.die()} 是一份自己的实现，
 * 原本<b>从不调用 {@code victim.die()}</b>，于是所有这类后处理全部丢失——
 * 表现就是某些 BOSS 的进度不亮、战利品箱不生成。</p>
 *
 * <h3>为什么需要本 Mixin</h3>
 * <p>修法是主动调一次 {@code victim.die(source)} 让子类后处理跑起来。但原版
 * {@code LivingEntity.die()} 的第一行是：</p>
 * <pre>
 * if (ForgeHooks.onLivingDeath(this, source)) return;
 * </pre>
 * <p>直接调用会把 {@code LivingDeathEvent} <b>再派发一次</b>，整合包里所有监听器
 * （FTB 任务计数、死亡替代、复活类）都会收到两遍。</p>
 *
 * <p>所以这里在 {@code ForgeHooks.onLivingDeath} 入口加一道闸：当
 * {@link KillSettlement} 正在执行「补跑子类死亡后处理」时，直接返回 {@code true}
 * （= 视为已取消）。效果是原版主体立刻 {@code return}，而子类写在
 * {@code super.die()} <b>之后</b>的代码照常执行——正是我们要的。</p>
 *
 * <h3>为什么用 ThreadLocal</h3>
 * <p>服务端多线程（主线程 + 区块线程）都可能触发死亡，用静态布尔会串台。</p>
 */
@Mixin(value = ForgeHooks.class, remap = false)
public abstract class ForgeHooksDeathMixin {

    @Inject(method = "onLivingDeath", at = @At("HEAD"), cancellable = true, remap = false)
    private static void avaritia$suppressReentrantDeath(LivingEntity entity, DamageSource source,
                                                       CallbackInfoReturnable<Boolean> cir) {
        if (KillSettlement.isReplayingSubclassDeath()) {
            // true = 被取消 → 原版 die() 主体直接 return，事件不再重复派发
            cir.setReturnValue(Boolean.TRUE);
        }
    }
}
