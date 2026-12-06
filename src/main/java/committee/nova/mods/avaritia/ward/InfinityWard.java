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
 * <h3>开关体系（vc 拍板 11-04 重构）</h3>
 * <p>超级防御为生命期防护总闸，防位置锁定、防视角锁定、防视角锁定进阶、防遮挡
 * 和防复活闸分别配置。其余全部分层（血量 / 地板 / 清除 / 读数 / 领域 / 死亡态 / 掉落 /
 * die 入口 / 上限 / 权威 / 满血锁 / 身份 / 防踢 / 防缴械 / 客户端死亡界面 / 客户端修复 /
 * 重生拦截 / 效果拦截 / 环境拦截 / NBT 拦截 / 能力失效拦截 / kill 入口 / hurt 硬拦截 /
 * 维度过渡 / 字节码守卫）全部跟随超级防御。</p>
 *
 * <p>每个分层仍可用 JVM 参数单独覆盖，便于不改配置二分定位：</p>
 * <pre>
 * -Davaritia.ward.super_defense=false   关掉整个超级防御
 * -Davaritia.ward.health=false          只关血量写入守卫
 * -Davaritia.ward.client_death_screen=false  只关客户端死亡界面拦截
 * </pre>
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
 *   <li>若未安装 MaidSpell，四件无尽甲穿齐的 TLM 女仆仍按本模组原有规则保护；安装 MaidSpell 后，TLM 女仆的全套防护判定统一放行，由 MaidSpell 管理其挑战和移动生命周期。</li>
 * </ul>
 *
 * <h3>已移除：坐标守卫</h3>
 * <p>原设计用"坐标哨兵 + 每 tick 回滚"防传送篡改，但和正常传送（跨维度、长距离 {@code /tp}、
 * 末影珍珠）冲突，收益也有限。已整体移除，{@code Entity.setPos} 不再有注入。</p>
 */
public final class InfinityWard {

    private InfinityWard() {
    }

    /**
     * 独立开关取值：优先读系统属性，其次读配置文件，最后用默认值。
     *
     * <p>用于独立机制开关及超级防御总闸；防遮挡不依赖超级防御和视角开关。</p>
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
     * 超级防御分组内的分层开关取值：JVM 参数 &gt; 超级防御总闸。
     *
     * <p>配置文件里不再有这些分层的独立键——它们整体跟随超级防御；
     * 想单独关某一层做对照实验，用 {@code -Davaritia.ward.<key>=false}。</p>
     */
    private static boolean layerFlag(String key) {
        String v = System.getProperty("avaritia.ward." + key);
        if (v != null) {
            return Boolean.parseBoolean(v.trim());
        }
        return SUPER_DEFENSE;
    }

    /**
     * 重新读取全部开关。
     *
     * <p>必须调用一次：本类第一次被引用时配置文件很可能还没加载，
     * 那时 {@link #flag} 只能拿到默认值。配置加载 / 重载后由
     * {@code WardConfigSync} 调这里刷新。</p>
     */
    public static void refresh() {
        SUPER_DEFENSE = flag("super_defense", true);
        OCCLUSION_WARD = flag("occlusion", false);
        // ---- 既有分层（原独立开关，现全部跟随超级防御） ----
        HEALTH_WARD = layerFlag("health");
        HEALTH_FLOOR = layerFlag("floor");
        ERASURE_WARD = layerFlag("erasure");
        HEALTH_READ_WARD = layerFlag("read");
        FIELD_WARD = layerFlag("field");
        DYING_WARD = layerFlag("dying");
        DROP_WARD = layerFlag("drop");
        DIE_WARD = layerFlag("die");
        MAX_HEALTH_WARD = layerFlag("maxhealth");
        HEALTH_AUTHORITY = layerFlag("authority");
        HEALTH_FULL_LOCK = layerFlag("full_lock");
        IDENTITY_WARD = layerFlag("identity");
        KICK_WARD = layerFlag("kick");
        HOLD_WARD = layerFlag("hold");
        // ---- 新分层（自永恒之爱移植，全部跟随超级防御） ----
        CLIENT_DEATH_WARD = layerFlag("client_death_screen");
        CLIENT_REPAIR_WARD = layerFlag("client_repair");
        RESPAWN_BLOCK_WARD = layerFlag("respawn_block");
        EFFECT_WARD = layerFlag("effect");
        ENV_WARD = layerFlag("env");
        NBT_WARD = layerFlag("nbt");
        CAPS_WARD = layerFlag("caps");
        KILL_WARD = layerFlag("kill");
        HURT_WARD = layerFlag("hurt");
        DIM_WARD = layerFlag("dim");
        BYTE_WARD = layerFlag("byte");
        // 补位复活闸：独立开关（配置键 respawn_gate，默认 false）；
        // 跟随超级防御总闸，JVM 参数 -Davaritia.ward.respawn_gate 可单关。
        RESPAWN_GATE_WARD = flag("respawn_gate", false);
    }

    /**
     * 开关：<b>超级防御</b> —— 分组总闸。
     *
     * <p>一口气包含：上面全部既有分层 + 下列移植分层（客户端死亡界面拦截 /
     * 客户端每 tick 状态修复 / 服务端重生流程硬拦截 / 有害效果添加入口拦截 /
     * 环境物理写入拦截（冻结/窒息/雷击/击退/摩擦/隐身）/ NBT 读取拦截 /
     * 能力失效拦截 / {@code kill} 入口 / {@code hurt} 硬拦截 / 维度过渡保护 /
     * 字节码层方法守卫）。</p>
     *
     * <p>关掉它等于把整套防御全关（防位置锁定 / 防视角锁定两个独立开关不受影响）。
     * 与其它开关一样是<b>热开关</b>：界面里改完立刻刷新，不需要重启。</p>
     *
     * <p>★ 必须最先声明：下面的分层开关在类初始化时经 {@link #layerFlag} 读它，
     * 静态初始化按声明顺序执行，放后面会导致全部层初始化成 false（直到 refresh 才纠正）。</p>
     */
    public static boolean SUPER_DEFENSE = flag("super_defense", true);

    /** 独立客户端防遮挡；默认关闭，允许正常全屏地图/瞄准镜按需使用。 */
    public static boolean OCCLUSION_WARD = flag("occlusion", false);

    /** 开关：血量直写防护（{@code setHealth} + 血量同步槽）。 */
    public static boolean HEALTH_WARD = layerFlag("health");

    /** 开关：血量地板，每 tick 检查一次，发现 ≤0 就回补到上一 tick 的快照。 */
    public static boolean HEALTH_FLOOR = layerFlag("floor");

    /** 开关：实体清除防护（L1 入口拦截 / L2 每 tick 撤销 / L3 tick 列表 + 存储层全扩展）。 */
    public static boolean ERASURE_WARD = layerFlag("erasure");

    /** 开关：血量读数守卫。客户端把读数抬到 ≥1，避免假死渲染。 */
    public static boolean HEALTH_READ_WARD = layerFlag("read");

    /** 开关：领域防护（锁血 + 清物品冷却 + 恢复属性）。 */
    public static boolean FIELD_WARD = layerFlag("field");

    /** 开关：死亡态判定守卫。让佩戴者永远不被认为「正在死亡」。 */
    public static boolean DYING_WARD = layerFlag("dying");

    /** 开关：死亡掉落守卫。让「不会真死的人」不产生任何死亡掉落。 */
    public static boolean DROP_WARD = layerFlag("drop");

    /** 开关：{@code die()} 入口守卫。 */
    public static boolean DIE_WARD = layerFlag("die");

    /**
     * 开关：最大血量防护。
     *
     * <p>语义与轮盘一致：<b>降低的拦截、增加（提升）的放行</b>。
     * 恶意模组把 {@code MAX_HEALTH} 的 baseValue 压到 0 或 1，会让"血量地板"失去意义；
     * 而加装提升血量的装备属于正常玩法，必须放行。</p>
     */
    public static boolean MAX_HEALTH_WARD = layerFlag("maxhealth");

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
    public static boolean HEALTH_AUTHORITY = layerFlag("authority");

    /**
     * 开关：满血锁。需 {@link #HEALTH_AUTHORITY} 同时开启。
     *
     * <p>开启后受保护实体的血量恒等于血量上限：任何「把血量写低」的尝试一律拦下，
     * 伤害只在事件层记账，不落到实体上。关闭后回落到「允许掉血、只拦致死」的旧语义。</p>
     */
    public static boolean HEALTH_FULL_LOCK = layerFlag("full_lock");

    /**
     * 开关：身份完整性。
     *
     * <p>受保护实体（及其同步数据对象）的<b>运行时类指针</b>不应在创建后改变。
     * 本层在首次见到时记录指针原值，之后每 tick 比对，发现漂移就还原并记日志。</p>
     *
     * <p>判定里不出现任何第三方类名——只认「和第一次见到时不一样」这个事实。</p>
     */
    public static boolean IDENTITY_WARD = layerFlag("identity");

    /**
     * 开关：防踢。拦 {@code disconnect}、{@code PlayerList.remove} 与裸发断开包。
     *
     * <p>关服与主动退出会自动放行（见 {@link KickWard}），不需要为此关开关。</p>
     */
    public static boolean KICK_WARD = layerFlag("kick");

    /**
     * 开关：防缴械。背包 / 装备 / 副手 / 饰品栏的写守卫 + 受保护玩家的冷却掐断。
     *
     * <p>实现与单一总闸语义在 {@code ward.hold.HoldWard}，那里读的是本字段。</p>
     */
    public static boolean HOLD_WARD = layerFlag("hold");

    /** 开关：客户端死亡界面拦截（{@code Minecraft.setScreen} + {@code Screen.render} 三重关闭）。 */
    public static boolean CLIENT_DEATH_WARD = layerFlag("client_death_screen");

    /** 开关：客户端每 tick 状态修复（清 dead/removalReason/计时器、回满血槽、姿势恢复、塞回 tick 列表、安全点回传）。 */
    public static boolean CLIENT_REPAIR_WARD = layerFlag("client_repair");

    /** 开关：服务端重生流程硬拦截（{@code PlayerList.respawn} 直接退回原实体）。 */
    public static boolean RESPAWN_BLOCK_WARD = layerFlag("respawn_block");

    /** 开关：有害效果添加入口拦截（{@code addEffect} × 2 + {@code onEffectAdded}）。 */
    public static boolean EFFECT_WARD = layerFlag("effect");

    /** 开关：环境物理写入拦截（冻结三件套 / 空气 / 雷击 / 击退 / 摩擦 / 隐身）。 */
    public static boolean ENV_WARD = layerFlag("env");

    /** 开关：NBT 读取拦截（{@code readAdditionalSaveData} 外部栈取消 + 存档读写位置/血量卫生）。 */
    public static boolean NBT_WARD = layerFlag("nbt");

    /** 开关：能力失效拦截（{@code CapabilityProvider.invalidateCaps}）。 */
    public static boolean CAPS_WARD = layerFlag("caps");

    /** 开关：{@code Entity.kill} 入口拦截。 */
    public static boolean KILL_WARD = layerFlag("kill");

    /** 开关：{@code hurt} 硬拦截（方法头直接返回 false，不进入原版伤害管线）。 */
    public static boolean HURT_WARD = layerFlag("hurt");

    /** 开关：维度过渡保护（跨维度过程中暂停修复/拦截，避免与正常流程对抗）。 */
    public static boolean DIM_WARD = layerFlag("dim");

    /** 开关：字节码层方法守卫（launch plugin AFTER 注入的运行时闸门）。 */
    public static boolean BYTE_WARD = layerFlag("byte");

    /**
     * 开关：补位复活截断闸（{@code RespawnGateWard}）。
     *
     * <p>截断「管理器按 tick 重造实体」这一类复活：判死登记窗口期内，
     * 同类型同维度的替身实体进不了世界（{@code EntityJoinLevelEvent} 取消）。
     * 与 {@code PersistPurge}（同 UUID 存档快照重现）互补。</p>
     *
     * <p><b>默认关</b>——一般玩法用不上，误杀友方 / 频繁刷怪的玩家按需开。
     * 跟随超级防御总闸；JVM 参数 {@code -Davaritia.ward.respawn_gate=true} 可单独开。
     * 窗口秒数由 {@code ModConfig.respawnGateWindowSeconds} 控制（1~86400），
     * 登记时刻固化，中途改配置不影响已登记条目。</p>
     */
    public static boolean RESPAWN_GATE_WARD = false;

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
        // A 方案：MaidSpell owns its tamable maid pets and their challenge/movement lifecycle.
        // Fully release its TLM maids from every Re-Avaritia full-set ward to avoid competing state.
        if (MaidCompat.isMaid(entity) && MaidCompat.isMaidSpellLoaded()) {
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
