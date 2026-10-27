package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.util.ToolUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * 无尽套「状态层防护」总闸。
 *
 * <h3>为什么要这一层</h3>
 * <p>本模组原本的免伤全部写在<b>事件层</b>（{@code LivingDeathEvent} / {@code LivingHurtEvent} /
 * {@code LivingAttackEvent} / {@code LivingDamageEvent}，全部 {@code HIGHEST}）。
 * 事件层能挡住「走 {@code hurt()} 的伤害」，但挡不住下面这些——它们<b>根本不经过 {@code hurt()} </b>：</p>
 *
 * <table border="1">
 *   <caption>事件层看不见的通道</caption>
 *   <tr><th>通道</th><th>典型手法</th></tr>
 *   <tr><td>直接写血量</td><td>{@code setHealth(0)}、反射改同步槽、改 {@code DataItem.value} 字段</td></tr>
 *   <tr><td>直接判死</td><td>写 {@code dead = true}、{@code deathTime = 999999}</td></tr>
 *   <tr><td>清除实体</td><td>{@code discard()} / {@code setRemoved(DISCARDED)} / 摘出 tick 列表</td></tr>
 *   <tr><td>踢出玩家</td><td>{@code connection.disconnect(...)} / {@code PlayerList.remove(...)} / 直接发断开包</td></tr>
 * </table>
 *
 * <h3>设计原则</h3>
 * <ul>
 *   <li><b>不做适应过程，直接给结果</b>：命中即拦下，血量一动不动。</li>
 *   <li><b>不覆盖既有事件层</b>：本层只在新值已经 ≤0、或实体已被标记移除时介入。</li>
 *   <li><b>只认机制，不认模组</b>：判定里不出现任何第三方 mod 名。</li>
 * </ul>
 *
 * <h3>保护对象</h3>
 * <ul>
 *   <li>四件无尽甲穿齐的<b>玩家</b>；</li>
 *   <li>四件无尽甲穿齐的<b>车万女仆</b>（软兼容，只走血量层与清除层）。</li>
 * </ul>
 *
 * <h3>已移除：坐标守卫</h3>
 * <p>原设计用"坐标哨兵 + 每 tick 回滚"防传送篡改，但和正常传送（跨维度、长距离 `/tp`、
 * 末影珍珠）冲突，收益也有限。已整体移除，{@code Entity.setPos} 不再有注入。</p>
 */
public final class InfinityWard {

    private InfinityWard() {
    }

    /**
     * 开关取值：优先读系统属性，读不到用默认值。
     *
     * <p>这样不用改代码就能二分定位问题。PCL 的"游戏设置 → Java 参数"里加一项即可，例如：</p>
     * <pre>
     * -Davaritia.ward.field=false     关掉领域层（锁血 / 属性恢复 / 清冷却）
     * -Davaritia.ward.health=false    关掉血量写入守卫
     * -Davaritia.ward.floor=false     关掉血量地板
     * -Davaritia.ward.erasure=false   关掉清除防护
     * -Davaritia.ward.kick=false      关掉防踢
     * -Davaritia.ward.debug=false     关掉诊断日志
     * </pre>
     */
    private static boolean flag(String key, boolean def) {
        // 1) JVM 参数最高优先：便于不改配置文件就二分定位
        String v = System.getProperty("avaritia.ward." + key);
        if (v != null) {
            return Boolean.parseBoolean(v.trim());
        }
        // 2) 配置文件（游戏内 GUI 可改）
        Boolean configured = committee.nova.mods.avaritia.init.config.ModConfig.wardSwitch(key);
        if (configured != null) {
            return configured;
        }
        // 3) Registrar 还没跑（类初始化早于配置加载）→ 用默认值
        return def;
    }

    /**
     * 重新读取全部开关。
     *
     * <p>必须调用一次：本类第一次被引用时配置文件很可能还没加载，
     * 那时 {@link #flag} 只能拿到默认值。配置加载 / 重载后由
     * {@code WardConfigSync} 调这里刷新。</p>
     */
    public static void refresh() {
        HEALTH_WARD = flag("health", true);
        HEALTH_FLOOR = flag("floor", true);
        ERASURE_WARD = flag("erasure", true);
        HEALTH_READ_WARD = flag("read", true);
        FIELD_WARD = flag("field", true);
        DYING_WARD = flag("dying", true);
        DROP_WARD = flag("drop", true);
        DIE_WARD = flag("die", true);
        MAX_HEALTH_WARD = flag("maxhealth", true);
        HEALTH_AUTHORITY = flag("authority", true);
        HEALTH_FULL_LOCK = flag("full_lock", true);
        IDENTITY_WARD = flag("identity", true);
        KICK_WARD = flag("kick", true);
        SUPER_DEFENSE = flag("super_defense", true);
    }

    /** 开关：血量直写防护（{@code setHealth} + 血量同步槽）。 */
    public static boolean HEALTH_WARD = flag("health", true);

    /** 开关：血量地板，每 tick 检查一次，发现 ≤0 就回补到上一 tick 的快照。 */
    public static boolean HEALTH_FLOOR = flag("floor", true);

    /** 开关：实体清除防护（L1 入口拦截 / L2 每 tick 撤销 / L3 tick 列表）。 */
    public static boolean ERASURE_WARD = flag("erasure", true);

    /** 开关：血量读数守卫。客户端把读数抬到 ≥1，避免假死渲染。 */
    public static boolean HEALTH_READ_WARD = flag("read", true);

    /** 开关：领域防护（锁血 + 清物品冷却 + 恢复属性）。 */
    public static boolean FIELD_WARD = flag("field", true);

    /** 开关：死亡态判定守卫。让佩戴者永远不被认为「正在死亡」。 */
    public static boolean DYING_WARD = flag("dying", true);

    /** 开关：死亡掉落守卫。让「不会真死的人」不产生任何死亡掉落。 */
    public static boolean DROP_WARD = flag("drop", true);

    /** 开关：{@code die()} 入口守卫。 */
    public static boolean DIE_WARD = flag("die", true);

    /**
     * 开关：最大血量防护。
     *
     * <p>语义与轮盘一致：<b>降低的拦截、增加（提升）的放行</b>。
     * 恶意模组把 {@code MAX_HEALTH} 的 baseValue 压到 0 或 1，会让"血量地板"失去意义；
     * 而加装提升血量的装备属于正常玩法，必须放行。</p>
     */
    public static boolean MAX_HEALTH_WARD = flag("maxhealth", true);

    /**
     * 开关：血量权威（心泵）。
     *
     * <p>默认的血量地板是<b>反应式</b>的：外部把血写到 0，我们下一 tick 修回来。
     * 反应式的本质缺陷是「谁写入靠后谁赢」，而对手可能在独立线程里高频重写。</p>
     *
     * <p>权威模式把极性反转：受保护实体的血量由本模组<b>裁定</b>，
     * 外部写入不再被"修回来"，而是<b>在写入当场被拒绝</b>，残余的脏值在下一 tick 被抹平。
     * 判断依据不再读 {@code getHealth()}（它会撒谎），而是本模组自己维护的权威值。</p>
     */
    public static boolean HEALTH_AUTHORITY = flag("authority", true);

    /**
     * 开关：满血锁。需 {@link #HEALTH_AUTHORITY} 同时开启。
     *
     * <p>开启后受保护实体的血量恒等于血量上限：任何「把血量写低」的尝试一律拦下，
     * 伤害只在事件层记账，不落到实体上。关闭后回落到「允许掉血、只拦致死」的旧语义。</p>
     */
    public static boolean HEALTH_FULL_LOCK = flag("full_lock", true);

    /**
     * 开关：身份完整性。
     *
     * <p>受保护实体（及其同步数据对象）的<b>运行时类指针</b>不应在创建后改变。
     * 本层在首次见到时记录指针原值，之后每 tick 比对，发现漂移就还原并记日志。</p>
     *
     * <p>判定里不出现任何第三方类名——只认「和第一次见到时不一样」这个事实。</p>
     */
    public static boolean IDENTITY_WARD = flag("identity", true);

    /**
     * 开关：防踢。拦 {@code disconnect}、{@code PlayerList.remove} 与裸发断开包。
     *
     * <p>关服与主动退出会自动放行（见 {@link KickWard}），不需要为此关开关。</p>
     */
    public static boolean KICK_WARD = flag("kick", true);

    /**
     * 开关：<b>超级防御</b>。
     *
     * <p>做法是把「按实体继承链改写字节码」这类实现所需的去重集合<b>提前填满</b>，
     * 让它的改写步骤在第一步就短路掉。改写不发生，则血量读取、tick 入口、
     * 死亡判定都不被替换，后续各层防护（血量槽、死亡计时、移除守卫）就能正常工作。</p>
     *
     * <p>与其它开关一样是<b>热开关</b>：界面里改完立刻刷新，不需要重启。</p>
     */
    public static boolean SUPER_DEFENSE = flag("super_defense", true);

    public static boolean isProtected(Entity entity) {
        return entity instanceof LivingEntity living && isProtected(living);
    }

    public static boolean isProtected(LivingEntity entity) {
        // Server is authoritative for writes; read-side client protections use hasFullSet directly.
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return false;
        }
        return hasFullSet(entity);
    }

    /**
     * 只判「四件套穿齐」，不看端。
     *
     * <p><b>必须在实体初始化完成后才能调用。</b>{@code Entity} 的构造函数里就会调
     * {@code setPos}，那时 {@code Player.inventory}（{@code f_36093_}）还是 {@code null}，
     * {@code getItemBySlot} 会直接 NPE。因此这里先看背包是否已建好，再把整段包进 try-catch——
     * 构造期任何异常都不能漏出去，否则 {@code ServerPlayer} 构造中断，玩家进不了世界。</p>
     */
    public static boolean hasFullSet(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        if (entity instanceof Player player) {
            try {
                // 背包未初始化 = 还在构造期，一律不判定
                if (player.getInventory() == null) {
                    return false;
                }
                return ToolUtils.isInfinite(player);
            } catch (Throwable ignored) {
                return false;
            }
        }
        // 女仆：同样要求四件套穿齐，不额外放宽
        if (MaidCompat.isMaid(entity)) {
            try {
                // TLM 护甲数据存在 EAST armor capability 中，不依赖 EntityMaid GUI 的原版槽是否一致。
                for (int i = 0; i < 4; i++) {
                    var stack = MaidCompat.armorStack(entity, i);
                    if (stack.isEmpty() || !(stack.getItem() instanceof committee.nova.mods.avaritia.common.item.tools.InfinityArmorItem)) {
                        return false;
                    }
                }
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    /** 是否走领域层（只有玩家：要清物品冷却、恢复属性）。 */
    public static boolean usesFieldWard(LivingEntity entity) {
        return entity instanceof Player && isProtected(entity);
    }

    /** 防踢用：玩家版本。 */
    public static boolean isProtected(ServerPlayer player) {
        return isProtected((LivingEntity) player);
    }
}
