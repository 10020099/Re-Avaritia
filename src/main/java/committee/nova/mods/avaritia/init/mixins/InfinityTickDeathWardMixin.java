package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 死亡流程守卫：切断「血量 ≤0」通往「实体被移除」的唯一那条路。
 *
 * <h2>为什么这一层是结构性的，而不是又一个补丁</h2>
 * <p>在本模组里，守护受保护实体的做法一直围绕「血量」打转——拦住 <code>setHealth</code>、
 * 拦住同步槽写入、每 tick 把血补回去。这些手段的共同前提是：<b>只要血量是满的，人就不会死</b>。</p>
 *
 * <p>这个前提可以被一个很简单的做法推翻：<b>让血量读数撒谎</b>。
 * 不必真的把血打掉，只要让 <code>getHealth()</code> 恒定返回 0，后面的死亡判定就会全部成立。
 * 而这又能用一整类手法做到——运行时改写方法体、覆写成读某个静态表、直接返回常量。
 * 于是守护方陷入一个必败的局面：<b>你在守一个对方可以随意重定义的量</b>。</p>
 *
 * <h2>换一个不变量</h2>
 * <p>原版里，「血量为 0」并不会直接导致实体消失。真正的收尾只有一步：</p>
 * <pre>
 * // LivingEntity.tick()
 * if (this.isDeadOrDying()) {
 *     this.tickDeath();
 * }
 *
 * // LivingEntity.tickDeath()
 * ++this.deathTime;
 * if (this.deathTime == 20) {
 *     this.remove(RemovalReason.KILLED);      // ← 唯一的移除
 * }
 * </pre>
 *
 * <p>所以真正该守的不变量不是「血量大于 0」，而是：</p>
 * <blockquote>
 *   <b>受保护实体不会因为任何血量判定而进入移除流程。</b>
 * </blockquote>
 *
 * <p>这条不变量<b>完全不依赖血量</b>。无论对方用哪种方式让读数变成 0，只要
 * <code>tickDeath</code> 不执行，<code>remove(KILLED)</code> 就永远不会发生，
 * 实体就一直存在、一直可玩。</p>
 *
 * <h2>为什么拦得干净</h2>
 * <ul>
 *   <li>{@code tickDeath()} 是 {@code protected}，不是 {@code final}，也不是任何
 *       "高频热路径"——每 tick 最多调一次，且只对血量已判负的实体调；</li>
 *   <li>它<b>不是</b> {@code getHealth} / {@code tick} / {@code isDeadOrDying} 那类
 *       会被"死亡机制"改写的方法，所以不会与对方的插桩抢同一个位置；</li>
 *   <li>拦下之后 {@code deathTime} 一并归零，避免它累积到 20 之后在某一 tick 越过去。</li>
 * </ul>
 *
 * <h2>和另外两层的关系</h2>
 * <table border="1">
 *   <caption>三层各管一件事，互不重叠</caption>
 *   <tr><th>层</th><th>管什么</th></tr>
 *   <tr><td>本类</td><td><b>不让死亡流程收尾</b>——移除永不发生</td></tr>
 *   <tr><td>{@code InfinityHealthReadMixin}</td>
 *       <td><b>不让读数撒谎</b>——让 {@code getHealth()} 返回可信值，于是 AI、渲染、
 *           死亡判定都正常，本类平时根本不会被触发</td></tr>
 *   <tr><td>{@code HealthWard}</td>
 *       <td><b>不让值被写坏</b>——同步槽与上限的写入守卫</td></tr>
 * </table>
 *
 * <p>本类是最后一道，也是唯一一道<b>不依赖任何血量读数</b>的。即使前面两层全部失效，
 * 它依然成立。</p>
 */
@Mixin(LivingEntity.class)
public abstract class InfinityTickDeathWardMixin {

    @Inject(method = "tickDeath", at = @At("HEAD"), cancellable = true)
    private void avaritia$noTickDeath(CallbackInfo ci) {
        if (!InfinityWard.DYING_WARD) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        if (!InfinityWard.hasFullSet(self)) {
            return;
        }
        // 真被移除（维度切换、区块卸载、被 /kill 强制清除）时不要再拦，
        // 否则会卡住世界卸载与传送。
        if (self.isRemoved()) {
            return;
        }
        // 把累积量清零，避免它在某一 tick 突然越过 20
        self.deathTime = 0;
        ci.cancel();
    }
}
