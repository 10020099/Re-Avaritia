package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code ServerPlayer.die()} 入口守卫。
 *
 * <h3>为什么 {@link InfinityDieWardMixin} 不够</h3>
 * <p>{@code ServerPlayer} <b>重写了</b> {@code die(DamageSource)}，而且重写体里有
 * 一大堆自己的副作用——发死亡界面包、广播实体事件、记分、掉落——这些都在
 * {@code super.die(...)} 之前或之外执行。</p>
 *
 * <p>所以只在 {@code LivingEntity.die} 上拦，会有两种漏法：</p>
 * <ul>
 *   <li>子类重写体在调 {@code super} <b>之前</b>就把副作用做完了；</li>
 *   <li>子类重写体根本没调 {@code super}（第三方实体的常见写法）。</li>
 * </ul>
 * <p>表现就是：血量明明是满的，却弹出了死亡界面。本类在<b>子类自己的入口</b>拦，
 * 把重写体连同它前面的副作一起挡住。</p>
 *
 * <h3>拦下来之后谁负责</h3>
 * <p>血量由 {@code HealthWard} 的权威模式维护，死亡判定由
 * {@code InfinityDyingWardMixin} 兜。本类只负责「不让死亡流程起步」。</p>
 */
@Mixin(ServerPlayer.class)
public abstract class InfinityServerPlayerDieMixin {

    @Inject(method = "die", at = @At("HEAD"), cancellable = true)
    private void avaritia$noServerPlayerDie(DamageSource source, CallbackInfo ci) {
        if (!InfinityWard.DIE_WARD) {
            return;
        }
        if (InfinityWard.isProtected((LivingEntity) (Object) this)) {
            ci.cancel();
        }
    }
}
