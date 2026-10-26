package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.HealthWard;
import committee.nova.mods.avaritia.ward.SyncedDataAccess;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 守血量<b>同步槽</b>入口：{@code SynchedEntityData.set(...)}。
 *
 * <p>这是比 {@code setHealth} 更底的一层。有些武器/模组完全不走 {@code setHealth}，
 * 直接往同步数据里塞 0，客户端就会看到 0 血进死亡态——服务端再回满也晚了。
 * 本层在写入前拦下，此时血量根本没变，不会出现"假死"帧。</p>
 *
 * <p>槽位识别用<b>值匹配</b>（写入前旧值 == 当前血量），不依赖 {@code DATA_HEALTH_ID} 的访问权限，
 * 也不会误伤其它 Float 型同步数据。</p>
 */
@Mixin(SynchedEntityData.class)
public abstract class InfinityHealthSlotMixin {

    /**
     * <b>必须写完整描述符。</b>{@code SynchedEntityData} 有两个 {@code set} 重载：
     * <pre>
     * set(EntityDataAccessor&lt;T&gt;, T)              → (Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;)V
     * set(EntityDataAccessor&lt;T&gt;, T, boolean)     → (Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V
     * </pre>
     * 只写 {@code "set"} 时 Mixin 会挑错重载，报
     * {@code Invalid descriptor ... Expected (...) but found (...)}，
     * 而且是 {@code FATAL}——直接启动崩溃。这里只拦两参版本，
     * 三参版本是 {@code setDirty} 的快捷路径，血量写入不经过它。
     *
     * <p>描述符里的 {@code Ljava/lang/Object;} 是泛型擦除后的形态。</p>
     */
    @Inject(
            method = "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private <T> void avaritia$wardHealthSlot(EntityDataAccessor<T> key, T value, CallbackInfo ci) {
        if (!(value instanceof Float newHealth)) {
            return;
        }
        SynchedEntityData self = (SynchedEntityData) (Object) this;
        LivingEntity owner = SyncedDataAccess.ownerOf(self);
        if (owner == null) {
            return;
        }
        Float oldHealth = SyncedDataAccess.storedFloat(self, key);
        if (oldHealth == null) {
            return;
        }
        if (HealthWard.shouldBlockHealthSlot(owner, oldHealth, newHealth)) {
            ci.cancel();
        }
    }
}
