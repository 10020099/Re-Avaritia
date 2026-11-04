package committee.nova.mods.avaritia.ward.hold;

import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;

/**
 * 防缴械（HoldWard）—— <b>拦截式</b>，不是对抗式。
 *
 * <h2>守的是「写出口」，不是收缴代码</h2>
 * <p>任何收缴最终都要把物品从背包列表里弄出去，而 1.20.1 的物品栏三表
 * （{@code Inventory.items / armor / offhand}）都是 {@link NonNullList}，它的
 * 「减少」路径只有两个 vanilla 方法：{@code set(int, E)} 与 {@code remove(int)}——
 * {@code clear()} 的两条分支（带默认值的 withSize 走 set、无默认值的走迭代 remove）、
 * {@code removeIf}/{@code iterator.remove} 全部汇入它们。所以把这两个方法守住，
 * 等于封死全部上游花样：Inventory API、字段直写（RevelationFix 4.8 的
 * {@code items.set(slot, EMPTY)}）、反射、乃至别的 mod 用 ASM 改写自己。</p>
 *
 * <h2>判定只认 vanilla 语义</h2>
 * <ul>
 *   <li>{@code this} 属于某个玩家背包（{@link GuardedStackList} 实例字段 / 所有者表兜底）；</li>
 *   <li>旧值 ∈ 物品标签 {@code avaritia:ward_protected}（或本体无尽件代码兜底）；</li>
 *   <li>新值是 {@code EMPTY}（或 remove 语义）；</li>
 *   <li><b>不在</b>玩家点击窗口内（{@link ClickContext}）——窗口内的都是玩家亲手操作。</li>
 * </ul>
 * <p>全程不出现任何第三方模组名。物品范围由数据包标签决定（tag 即配置）。</p>
 *
 * <h2>连带掐断收缴的冷却副作用</h2>
 * <p>收缴方常给被"没收"的物品塞冷却（如 RevelationFix 的 70t）。冷却的唯一写入口是
 * vanilla {@link ItemCooldowns#addCooldown}，这里对<b>身上带保护物品的玩家</b>整体拒写——
 * 冷却对该玩家完全不存在，但不影响其他玩家的正常冷却。</p>
 *
 * <p>单一总闸 {@link #HOLD}，优先级与 {@code InfinityWard} 一致：
 * {@code -Davaritia.ward.hold=false} &gt; 配置文件 {@code [ward_switch]} &gt; 默认 true。</p>
 */
public final class HoldWard {

    private HoldWard() {
    }

    /** 受保护物品标签：数据包 {@code data/avaritia/tags/items/ward_protected.json}。 */
    public static final TagKey<Item> WARD_PROTECTED =
            TagKey.create(Registries.ITEM, new ResourceLocation("avaritia", "ward_protected"));

    private static boolean flag(String key, boolean def) {
        String v = System.getProperty("avaritia.ward." + key);
        if (v != null) {
            return Boolean.parseBoolean(v.trim());
        }
        Boolean configured = ModConfig.wardSwitch(key);
        if (configured != null) {
            return configured;
        }
        return def;
    }

    /**
     * 防缴械总闸：背包三表 + 饰品栏写守卫 + 受保护玩家冷却掐断，一关全关。
     *
     * <p>取值跟随 {@code InfinityWard.HOLD_WARD}（超级防御分组内的一层）：
     * {@code -Davaritia.ward.hold=false} &gt; 超级防御总闸。配置加载 / 重载后
     * 由 {@code WardConfigSync} → {@code InfinityWard.refresh()} 统一刷新，
     * 这里再同步一次。</p>
     */
    public static boolean HOLD = committee.nova.mods.avaritia.ward.InfinityWard.HOLD_WARD;

    /** 配置加载 / 热重载后刷新（由 {@code WardConfigSync} 统一调用）。 */
    public static void refresh() {
        HOLD = committee.nova.mods.avaritia.ward.InfinityWard.HOLD_WARD;
    }

    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("Avaritia/Hold");

    /** 首次拦截只报一次：日志里能确认守卫真的触发了，又不至于刷屏。 */
    private static volatile boolean reportedOnce;

    private static void reportFirstBlock(String channel) {
        if (!reportedOnce) {
            reportedOnce = true;
            LOGGER.info("[avaritia] 防缴械已触发（{}）：受保护物品的程序化清空/移除被原地拒绝。", channel);
        }
    }

    // ---------------------------------------------------------------- 所有者表

    /**
     * 背包三表 → 所属玩家（兜底表）。
     *
     * <p>★ <b>必须是 IdentityHashMap，绝不能是 WeakHashMap</b>：{@code NonNullList} 继承
     * {@code AbstractList}，{@code equals/hashCode} 按<b>内容</b>计算（List 契约），
     * 背包内容一变 hashCode 就变，WeakHashMap 会当场把人"弄丢"（踩过：armor 内容稳定
     * 可查到、items 一变就查不到 → 守卫对 main 背包静默放行）。</p>
     *
     * <p>主查找路径其实走 {@link GuardedStackList} 的实例字段（零查找、不受内容影响）；
     * 本表仅作为「redirect 万一失效、三表还是原生 NonNullList」时的兜底。
     * IdentityHashMap 不弱引用 key，因此每次登记顺手清掉已回收玩家的死条目。</p>
     */
    private static final Map<NonNullList<?>, WeakReference<Player>> INVENTORY_OWNERS =
            Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    /** ItemCooldowns → 所属玩家（同上；ItemCooldowns 无 equals 覆写，身份比较即正确语义）。 */
    private static final Map<ItemCooldowns, WeakReference<Player>> COOLDOWN_OWNERS =
            Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    /**
     * Inventory 构造尾部调用：登记它的三张表（items / armor / offhand）。
     *
     * <p>★ 这里<b>绝不能碰 owner 的任何需要 gameProfile 的方法</b>（getName / getDisplayName / getScoreboardName …）：
     * Inventory 在 {@code Player} 构造器<b>中途</b>创建，那一刻 {@code gameProfile}（f_36084_）还是 null，
     * 调 {@code getName()} 会直接 NPE 掉整个玩家进服流程（踩过：Couldn't place player in world）。</p>
     */
    public static void registerInventory(NonNullList<ItemStack> list, Player owner) {
        if (list == null || owner == null) {
            return;
        }
        if (list instanceof GuardedStackList guarded) {
            guarded.avaritia$bindOwner(owner); // 快路径：所有者直接挂在列表上
        }
        synchronized (INVENTORY_OWNERS) {
            INVENTORY_OWNERS.entrySet().removeIf(e -> e.getValue().get() == null);
            INVENTORY_OWNERS.put(list, new WeakReference<>(owner));
        }
    }

    /** Player 构造尾部调用。 */
    public static void registerCooldowns(ItemCooldowns cooldowns, Player owner) {
        if (cooldowns == null || owner == null) {
            return;
        }
        synchronized (COOLDOWN_OWNERS) {
            COOLDOWN_OWNERS.entrySet().removeIf(e -> e.getValue().get() == null);
            COOLDOWN_OWNERS.put(cooldowns, new WeakReference<>(owner));
        }
    }

    private static Player inventoryOwner(NonNullList<?> list) {
        if (list instanceof GuardedStackList guarded) {
            Player owner = guarded.avaritia$owner();
            if (owner != null) {
                return owner;
            }
        }
        WeakReference<Player> ref = INVENTORY_OWNERS.get(list);
        return ref == null ? null : ref.get();
    }

    private static Player cooldownOwner(ItemCooldowns cooldowns) {
        WeakReference<Player> ref = COOLDOWN_OWNERS.get(cooldowns);
        return ref == null ? null : ref.get();
    }

    // ---------------------------------------------------------------- 判定

    /**
     * 物品是否在保护范围内。
     *
     * <p>两道：①本体无尽件<b>代码兜底</b>——不管数据包标签是否加载、是否被谁改坏，
     * 本体四甲 / 寰宇剑 / 无尽盾永远受保护；②{@link #WARD_PROTECTED} 标签扩展
     * （more_avaritia 等外部无尽装备由数据包列进来）。<b>注意</b>：1.20.1 的 TagLoader
     * 对缺失引用是「整条 tag 作废」而不是跳过单条——tag 里绝不能写不存在的物品 ID。</p>
     */
    public static boolean isProtectedStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.getItem() instanceof committee.nova.mods.avaritia.common.item.tools.InfinityArmorItem) {
            return true;
        }
        if (stack.is(committee.nova.mods.avaritia.init.registry.ModItems.infinity_sword.get())
                || stack.is(committee.nova.mods.avaritia.init.registry.ModItems.infinity_shield.get())) {
            return true;
        }
        return stack.is(WARD_PROTECTED);
    }

    /**
     * 玩家身上（背包 / 装备 / 副手 / 饰品）是否持有任意受保护物品。
     *
     * <p>用于冷却掐断的资格判定，<b>不区分客户端服务端</b>（冷却写入两端都会发生，
     * 两端必须给出一致结论，否则客户端会显示服务端并不存在的冷却）。</p>
     */
    public static boolean isProtectedPlayer(Player player) {
        if (player == null) {
            return false;
        }
        try {
            if (player.getInventory() == null) {
                return false; // 构造期
            }
            for (ItemStack stack : player.getInventory().items) {
                if (isProtectedStack(stack)) return true;
            }
            for (ItemStack stack : player.getInventory().armor) {
                if (isProtectedStack(stack)) return true;
            }
            for (ItemStack stack : player.getInventory().offhand) {
                if (isProtectedStack(stack)) return true;
            }
        } catch (Throwable ignored) {
            return false;
        }
        return hasProtectedCurio(player);
    }

    /** 饰品栏扫描（软依赖：Curios 缺席或接口异常一律 false）。 */
    private static boolean hasProtectedCurio(Player player) {
        if (!ModList.get().isLoaded("curios")) {
            return false;
        }
        try {
            return top.theillusivec4.curios.api.CuriosApi.getCuriosInventory(player)
                    .map(handler -> handler.findFirstCurio(HoldWard::isProtectedStack).isPresent())
                    .orElse(false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 背包三表的写守卫判定（NonNullList set / remove 的 HEAD，以及 GuardedStackList 的 override）。
     *
     * @param isRemove true 表示来自 {@code remove(int)}（无新值，等价清空）
     */
    public static boolean shouldBlockWrite(NonNullList<?> list, int index, Object newValue, boolean isRemove) {
        if (!HOLD) {
            return false; // 快速路径：总开关关闭
        }
        Player owner = inventoryOwner(list);
        if (owner == null) {
            return false; // 99.9% 的 NonNullList 是容器 / 合成表 / 其它结构
        }
        if (ClickContext.inPlayerClick()) {
            return false; // 玩家亲手操作
        }
        if (index < 0 || index >= list.size()) {
            return false;
        }
        Object oldObj = list.get(index);
        if (!(oldObj instanceof ItemStack old) || !isProtectedStack(old)) {
            return false;
        }
        if (isRemove) {
            reportFirstBlock("remove");
            return true;
        }
        if (!(newValue instanceof ItemStack ns) || ns.isEmpty()) {
            reportFirstBlock("set-empty");
            return true;
        }
        return false;
    }

    /** 饰品栏写守卫判定（DynamicStackHandler.setStackInSlot）。 */
    public static boolean shouldBlockCurio(ItemStack oldStack, ItemStack newStack) {
        if (!HOLD || ClickContext.inPlayerClick()) {
            return false;
        }
        boolean block = isProtectedStack(oldStack) && (newStack == null || newStack.isEmpty());
        if (block) {
            reportFirstBlock("curios");
        }
        return block;
    }

    /** 冷却写守卫判定（ItemCooldowns.addCooldown）。 */
    public static boolean shouldBlockCooldown(ItemCooldowns cooldowns) {
        if (!HOLD) {
            return false;
        }
        Player owner = cooldownOwner(cooldowns);
        if (owner == null) {
            return false;
        }
        return isProtectedPlayer(owner);
    }
}
