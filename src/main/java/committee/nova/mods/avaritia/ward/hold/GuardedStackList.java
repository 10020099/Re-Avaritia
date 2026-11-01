package committee.nova.mods.avaritia.ward.hold;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import org.apache.commons.lang3.Validate;

import java.util.Arrays;
import java.util.List;

/**
 * 守卫版物品栏列表：{@link NonNullList} 的子类，把 set / remove 的判定内置进方法体。
 *
 * <h2>为什么需要它（NonNullList mixin 的补充）</h2>
 * <p>{@code NonNullList} 是游戏最核心的类之一，<b>很可能在 avaritia 的 mixin 配置被解析
 * 之前就已经被 JVM 加载</b>——那样 {@code @Mixin(NonNullList.class)} 无论如何都不会生效
 * （mixin 只能改「尚未加载」的类，除非显式 retransform）。而 {@code Inventory} 是玩家
 * 实体的成员，加载时间晚得多，它的构造器 mixin 必然生效。</p>
 *
 * <p>所以本类配合 {@code HoldInventoryMixin} 的 {@code @Redirect}：把构造器里三次
 * {@code NonNullList.withSize(...)} 的返回值替换成本类实例。物品栏三表从此自带守卫，
 * <b>不依赖对 NonNullList 本身的注入</b>——RevelationFix 那种字段直写
 * {@code inventory.f_35975_.set(slot, EMPTY)} 也会落进本类的 set 里。</p>
 *
 * <p>两条防线并存（NonNullList mixin + 本类）是幂等的：命中两次判断也只会拒绝一次。</p>
 */
public class GuardedStackList extends NonNullList<ItemStack> {

    /**
     * 所属玩家（弱引用，不阻止玩家回收）。
     *
     * <p>★ 所有者必须存在<b>字段</b>里，不能靠外部 Map 查：{@code NonNullList} 继承
     * {@code AbstractList}，它的 {@code equals/hashCode} 是<b>按内容</b>算的（List 契约），
     * 背包内容一变 hashCode 就变，任何用 hashCode 索引的 Map 都会当场失联（踩过：
     * 用 WeakHashMap 时 armor 稳定能查到、items 一变就查不到）。</p>
     */
    private java.lang.ref.WeakReference<net.minecraft.world.entity.player.Player> avaritia$owner;

    public GuardedStackList(int size, ItemStack defaultValue) {
        super(createDelegate(size, defaultValue), defaultValue);
    }

    /** 绑定所属玩家（Inventory 构造尾部调用）。 */
    public void avaritia$bindOwner(net.minecraft.world.entity.player.Player owner) {
        this.avaritia$owner = new java.lang.ref.WeakReference<>(owner);
    }

    /** 所属玩家；未绑定或已回收返回 null。 */
    public net.minecraft.world.entity.player.Player avaritia$owner() {
        return this.avaritia$owner == null ? null : this.avaritia$owner.get();
    }

    private static List<ItemStack> createDelegate(int size, ItemStack defaultValue) {
        ItemStack[] array = new ItemStack[size];
        Arrays.fill(array, defaultValue);
        return Arrays.asList(array);
    }

    @Override
    public ItemStack set(int index, ItemStack element) {
        Validate.notNull(element);
        if (HoldWard.shouldBlockWrite(this, index, element, false)) {
            // 拒绝写入：返回「被替换的旧值」语义，槽位原样保留
            return this.get(index);
        }
        return super.set(index, element);
    }

    @Override
    public ItemStack remove(int index) {
        if (HoldWard.shouldBlockWrite(this, index, null, true)) {
            return this.get(index);
        }
        return super.remove(index);
    }
}
