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
 *
 * <h2>重入断环（2026-11-19 事故）</h2>
 *
 * <p>TLM 的 {@code EntityMaid.getCapability} 入口第一句是 {@code isAlive()}，
 * 而存活判定走 {@code getHealth()} —— 后者被本模组的读侧 mixin
 * （{@code avaritia$readAuthorityAtHead} / {@code readFloorSynced}）接管，接管守卫
 * {@code InfinityWard.hasFullSet} 的女仆分支又会调回 {@link #armorStack}。
 * 无人断环时两个实体的栈帧互相嵌套、无限递归（latest.log 848 段堆栈、
 * 渲染线程被吊死）。</p>
 *
 * <p>解法：同线程重入检测。查询进行中再次进入时直接按「capability 未就绪」的
 * 原版语义返回空 —— 内层 {@code getHealth} 因此走原版路径如实回答存活，
 * 最外层照常拿到真实护甲数据，四件套判定强度不变。</p>
 */
public final class MaidCompat {

    private static final String MAID_MODID = "touhou_little_maid";
    private static final String MAID_CLASS =
            "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid";
    private static final String MAIDSPELL_MODID = "touhou_little_maid_spell";

    private static volatile Class<?> maidClass;
    private static volatile boolean absent;
    private static volatile Boolean maidSpellLoaded;

    /**
     * 同线程 capability 查询进行中标记。按线程隔离：渲染线程与服务端线程各自独立，
     * 互不干扰。{@code armorStack} / {@code setArmorStack} 的 finally 保证清理，
     * 异常路径不会污染状态。
     */
    private static final ThreadLocal<Boolean> QUERYING = ThreadLocal.withInitial(() -> Boolean.FALSE);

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

    /** MaidSpell owns its challenge, retired-maid and movement lifecycle when installed. */
    public static boolean isMaidSpellLoaded() {
        Boolean cached = maidSpellLoaded;
        if (cached != null) {
            return cached;
        }
        try {
            ModList mods = ModList.get();
            if (mods == null) {
                return false;
            }
            cached = mods.isLoaded(MAIDSPELL_MODID);
            maidSpellLoaded = cached;
            return cached;
        } catch (Throwable ignored) {
            // ModList may be unavailable during early static initialization; retry later.
            return false;
        }
    }

    /** Read one vanilla-mapped armor slot from TLM's EAST capability. */
    public static ItemStack armorStack(LivingEntity entity, int armorIndex) {
        if (!isMaid(entity) || armorIndex < 0 || armorIndex >= 4) {
            return ItemStack.EMPTY;
        }
        // 重入：本次 capability 查询的内层 getHealth 守卫又来查护甲。
        // 按原版「capability 未就绪」语义返回空，断开递归环；强度不受影响——
        // 只有最外层查询才真正读槽位。
        if (QUERYING.get()) {
            return ItemStack.EMPTY;
        }
        QUERYING.set(Boolean.TRUE);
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
        } finally {
            QUERYING.set(Boolean.FALSE);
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
        // 与 armorStack 同一套重入断环；写路径同样会经 capability → isAlive → getHealth 成环。
        if (QUERYING.get()) {
            return false;
        }
        QUERYING.set(Boolean.TRUE);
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
        } finally {
            QUERYING.set(Boolean.FALSE);
        }
    }
}
