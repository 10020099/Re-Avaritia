package committee.nova.mods.avaritia.ward;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;

/**
 * 已断线玩家的正常注销上下文，只覆盖原版退出链中的单次实体清理。
 *
 * <p>第一层来自 onDisconnect 中的 PlayerList.remove 调用点；第二层来自
 * PlayerList.remove 中的 removePlayerImmediately 调用点。登出事件和存档期间
 * 不暴露生命周期读数，也不放行存储移除。上下文按玩家对象身份绑定，在 finally
 * 中恢复，既不依赖可被提前清掉的 UUID 标记，也不信任单独传入的卸载原因。</p>
 */
public final class PlayerLogoutContext {

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();
    private static final Scope SUSPENDED = new Scope(null);

    private PlayerLogoutContext() {
    }

    private static final class Scope {
        private final ServerPlayer player;
        private boolean claimed;
        private boolean cleaning;

        private Scope(ServerPlayer player) {
            this.player = player;
        }
    }

    /** 原版断线回调的玩家列表注销调用，连接仍在线或非服务端线程时不授予凭据。 */
    public static void removeDisconnectedPlayer(PlayerList list, ServerPlayer player, Runnable removal) {
        Scope previous = CURRENT.get();
        // 嵌套注销不得复用或重新授予外层凭据，含不匹配与异常路径。
        CURRENT.set(SUSPENDED);
        try {
            MinecraftServer server = player == null ? null : player.getServer();
            if (previous == null && server != null && server.getPlayerList() == list
                    && isDisconnected(player) && !StackWard.isUntrustedStack()) {
                CURRENT.set(new Scope(player));
            }
            removal.run();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /** 仅原版列表注销内那次 UNLOADED_WITH_PLAYER 实体清理可以激活一次放行。 */
    public static void removePlayerEntity(ServerLevel level, ServerPlayer player,
                                          Entity.RemovalReason reason, Runnable removal) {
        Scope scope = CURRENT.get();
        if (scope == null || scope.player != player || scope.claimed
                || reason != Entity.RemovalReason.UNLOADED_WITH_PLAYER
                || !isDisconnected(player) || player.serverLevel() != level
                || StackWard.isUntrustedStack()) {
            runWithoutPermit(removal);
            return;
        }
        scope.claimed = true;
        scope.cleaning = true;
        try {
            removal.run();
        } finally {
            scope.cleaning = false;
        }
    }

    /** 只在该玩家的可信注销清理栈里恢复真实生命周期读数，血量读数不受影响。 */
    public static boolean isCleaning(Entity entity) {
        Scope scope = CURRENT.get();
        return scope != null && scope.cleaning && scope.player == entity
                && isDisconnected(scope.player) && !StackWard.isUntrustedStack();
    }

    /** 破坏性原因和其它实体始终走原防护，不能借注销窗口放行。 */
    public static boolean allowsRemoval(Entity entity, Entity.RemovalReason reason) {
        return reason == Entity.RemovalReason.UNLOADED_WITH_PLAYER && isCleaning(entity);
    }

    /** 不匹配的嵌套操作不能继承外层清理权限；异常时也恢复原上下文。 */
    private static void runWithoutPermit(Runnable removal) {
        Scope previous = CURRENT.get();
        CURRENT.set(SUSPENDED);
        try {
            removal.run();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    private static boolean isDisconnected(ServerPlayer player) {
        if (player == null || player.connection == null || player.connection.connection == null) {
            return false;
        }
        MinecraftServer server = player.getServer();
        return server != null && server.isSameThread() && !player.connection.connection.isConnected();
    }
}
