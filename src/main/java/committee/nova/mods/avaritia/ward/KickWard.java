package committee.nova.mods.avaritia.ward;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

/**
 * 防踢：拦住「把玩家踢出服务器」的各种手段。
 *
 * <h3>原版 / Forge 的踢人路径（已按 1.20.1 字节码核对）</h3>
 * <table border="1">
 *   <caption>入口与覆盖面</caption>
 *   <tr><th>#</th><th>方法</th><th>谁在用</th></tr>
 *   <tr><td>1</td><td>{@code ServerGamePacketListenerImpl.disconnect(Component)}</td>
 *       <td>`/kick`、`/ban`、心跳超时、服务器关停、绝大多数模组</td></tr>
 *   <tr><td>2</td><td>{@code ServerPlayer.disconnect()}</td>
 *       <td>无参快捷方式，内部转发到 1</td></tr>
 *   <tr><td>3</td><td>{@code Connection.disconnect(Component)}</td>
 *       <td>网络层，绕过 1 直接断</td></tr>
 *   <tr><td>4</td><td>{@code PlayerList.remove(ServerPlayer)}</td>
 *       <td>移除玩家（会连带断连）</td></tr>
 *   <tr><td>5</td><td>{@code send(new ClientboundDisconnectPacket(...))}</td>
 *       <td>直接发断开包，不调 disconnect 也能让客户端掉线</td></tr>
 *   <tr><td>6</td><td>{@code Connection.channel().close()}</td>
 *       <td>Netty 层直接关连接——<b>无法拦截</b>，见"已知缺口"</td></tr>
 * </table>
 *
 * <h3>三道放行条件</h3>
 * <ol>
 *   <li><b>服务器正在关停</b>：{@code ServerStoppingEvent} 之后一律放行，
 *       否则关服会卡在"踢不掉玩家"；</li>
 *   <li><b>玩家主动退出</b>：{@code onDisconnect} 触发时打标记，
 *       随后 {@code PlayerList.remove} 放行——不能因为防踢让玩家退不出游戏；</li>
 *   <li><b>非受保护玩家</b>：没穿齐四件套的一律不拦。</li>
 * </ol>
 *
 * <h3>已知缺口</h3>
 * <ul>
 *   <li>{@code Channel.close()} 之类的 Netty 底层关闭拦不到。这种只能靠客户端重连；</li>
 *   <li>拦下"心跳超时"踢会产生幽灵玩家（服务端认为在线、客户端已断），
 *       网络不稳时会看到"人还在但动不了"。要避免就关掉 {@link InfinityWard#KICK_WARD}。</li>
 * </ul>
 */
public final class KickWard {

    /** 服务器是否正在关停。 */
    private static volatile boolean shuttingDown = false;

    /** 正在主动退出的玩家（onDisconnect 阶段打标，PlayerList.remove 放行）。 */
    private static final Map<UUID, Long> EXITING = new ConcurrentHashMap<>();

    /** 主动退出标记的有效 tick 数。 */
    private static final long EXIT_TTL_TICKS = 200L;

    /** 最近一次被拦下的踢人原因，供调试查看。 */
    private static volatile String lastBlockedReason = null;

    private KickWard() {
    }

    /** 服务器开始关停。 */
    public static void onServerStopping() {
        shuttingDown = true;
        // 关服时把所有标记清掉，下次启动重新计
        EXITING.clear();
    }

    /** 服务器启动完成，复位。 */
    public static void onServerStarted() {
        shuttingDown = false;
        EXITING.clear();
        lastBlockedReason = null;
    }

    /** 标记"该玩家正在主动退出"。 */
    public static void markExiting(ServerPlayer player) {
        if (player != null) {
            EXITING.put(player.getUUID(), player.level().getGameTime() + EXIT_TTL_TICKS);
        }
    }

    /** 是否正在主动退出。 */
    public static boolean isExiting(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        Long until = EXITING.get(player.getUUID());
        if (until == null) {
            return false;
        }
        if (player.level().getGameTime() > until) {
            EXITING.remove(player.getUUID());
            return false;
        }
        return true;
    }

    /**
     * 是否拦下这次踢人/移除。
     *
     * @param player 目标玩家
     * @param reason 踢人原因（仅用于记录，判定不看内容）
     * @return true = 拦下
     */
    public static boolean shouldBlock(ServerPlayer player, String reason) {
        if (!InfinityWard.KICK_WARD) {
            return false;
        }
        if (player == null) {
            return false;
        }
        // 关服放行，否则关不干净
        if (shuttingDown) {
            return false;
        }
        // 主动退出放行
        if (isExiting(player)) {
            return false;
        }
        if (!InfinityWard.isProtected(player)) {
            return false;
        }
        lastBlockedReason = reason;
        return true;
    }

    /** 供命令或调试读取。 */
    public static String lastBlockedReason() {
        return lastBlockedReason;
    }

    public static void forget(UUID id) {
        EXITING.remove(id);
    }
}
