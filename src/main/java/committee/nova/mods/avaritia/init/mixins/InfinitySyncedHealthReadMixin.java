package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.HealthWard;
import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.SyncedDataAccess;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 同步槽<b>读</b>侧下限。
 *
 * <h3>和 {@code InfinityHealthReadMixin} 的分工</h3>
 * <ul>
 *   <li>{@code InfinityHealthReadMixin} 守 {@code LivingEntity.getHealth()}；</li>
 *   <li>本类守 {@code SynchedEntityData.get(...)} —— 同步包解包、字段直写后读值都走这条，
 *       <b>不经过 {@code getHealth()}</b>。</li>
 * </ul>
 *
 * <p>为什么两个都要：有模组（如布耶尔那类）直接把 {@code DataItem.value} 改成 0，
 * 既不调 {@code setHealth} 也不调 {@code SynchedEntityData.set}。
 * 这种写入只能靠"读的时候给下限"兜住，否则客户端会拿到 0 血去播死亡动画。</p>
 *
 * <p>槽位识别用<b>值匹配</b>：读数 ≤0、且存储里确实是这个槽、宿主是四件套佩戴者，
 * 三个条件同时成立才抬高，不会误伤其它 Float 同步数据。</p>
 */
@Mixin(SynchedEntityData.class)
public abstract class InfinitySyncedHealthReadMixin {

    @SuppressWarnings("unchecked")
    @Inject(method = "get", at = @At("RETURN"), cancellable = true)
    private <T> void avaritia$readFloorSynced(EntityDataAccessor<T> key, CallbackInfoReturnable<T> cir) {
        if (!InfinityWard.HEALTH_READ_WARD) {
            return;
        }
        if (key != LivingEntity.DATA_HEALTH_ID) {
            return;
        }
        Object value = cir.getReturnValue();
        if (!(value instanceof Float health)) {
            return;
        }
        SynchedEntityData self = (SynchedEntityData) (Object) this;
        LivingEntity owner = SyncedDataAccess.ownerOf(self);
        if (owner == null || !InfinityWard.hasFullSet(owner)) {
            return;
        }
        float authority = HealthWard.shadowOf(owner);
        if (!(authority > 0.0F)) {
            authority = owner.getMaxHealth();
        }
        if (!(authority > 0.0F) || !Float.isFinite(authority)) {
            authority = HealthWard.readFloor();
        }
        if (health < authority) {
            cir.setReturnValue((T) Float.valueOf(authority));
        }
    }
}
