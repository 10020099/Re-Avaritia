package committee.nova.mods.avaritia.ward;

import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.fml.ModList;

/**
 * 车万女仆（Touhou Little Maid）软兼容。
 *
 * <p>不引入 TLM 编译期依赖。类判定只在 Forge {@link ModList} 已就绪后缓存成功结果；
 * 初始化太早时保留重试机会，不会把一次过早失败永久缓存成"女仆模组不存在"。</p>
 *
 * <p>TLM 1.5.3 护甲 capability 的 EAST 方向返回 {@code EntityArmorInvWrapper}；
 * Forge wrapper 最终转发到 {@code LivingEntity.getItemBySlot}。因此 Re-Avaritia 自己的
 * {@code InfinityArmorItem} 可以通过 {@code ToolUtils.isInfinite} 统一检查四件套，
 * 不会把女仆背包、Bauble、手持物误认成穿戴护甲。</p>
 */
public final class MaidCompat {

    private static final String MAID_MODID = "touhou_little_maid";
    private static final String MAID_CLASS =
            "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid";

    private static volatile Class<?> maidClass;
    private static volatile boolean absent;

    private MaidCompat() {
    }

    private static Class<?> resolveMaidClass() {
        Class<?> cached = maidClass;
        if (cached != null || absent) {
            return cached;
        }
        try {
            ModList mods = ModList.get();
            if (mods == null) {
                return null;
            }
            if (!mods.isLoaded(MAID_MODID)) {
                absent = true;
                return null;
            }
            cached = Class.forName(MAID_CLASS, false, MaidCompat.class.getClassLoader());
            maidClass = cached;
            return cached;
        } catch (Throwable ignored) {
            // ModList / classloader 尚未就绪：不缓存失败，下次调用重试
            return null;
        }
    }

    public static boolean isMaid(LivingEntity entity) {
        Class<?> type = resolveMaidClass();
        return entity != null && type != null && type.isInstance(entity);
    }

    /** Read one vanilla-mapped armor slot from TLM's EAST capability. */
    public static ItemStack armorStack(LivingEntity entity, int armorIndex) {
        if (!isMaid(entity) || armorIndex < 0 || armorIndex >= 4) {
            return ItemStack.EMPTY;
        }
        try {
            var optional = entity.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.EAST);
            if (!optional.isPresent()) {
                return ItemStack.EMPTY;
            }
            IItemHandler handler = optional.orElse(null);
            if (handler == null || armorIndex >= handler.getSlots()) {
                return ItemStack.EMPTY;
            }
            return handler.getStackInSlot(armorIndex);
        } catch (Throwable ignored) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * Write only the specified armor capability slot. TLM 1.5.3's EAST wrapper is
     * EntityArmorInvWrapper and therefore implements IItemHandlerModifiable.
     */
    public static boolean setArmorStack(LivingEntity entity, int armorIndex, ItemStack stack) {
        if (!isMaid(entity) || armorIndex < 0 || armorIndex >= 4) {
            return false;
        }
        try {
            var optional = entity.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.EAST);
            if (!optional.isPresent()) {
                return false;
            }
            IItemHandler handler = optional.orElse(null);
            if (!(handler instanceof IItemHandlerModifiable modifiable)
                    || armorIndex >= modifiable.getSlots()) {
                return false;
            }
            modifiable.setStackInSlot(armorIndex, stack);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
