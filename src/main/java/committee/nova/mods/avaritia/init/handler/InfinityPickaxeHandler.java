package committee.nova.mods.avaritia.init.handler;

import committee.nova.mods.avaritia.api.iface.ISwitchable;
import committee.nova.mods.avaritia.common.item.tools.infinity.InfinityPickaxeItem;
import committee.nova.mods.avaritia.init.config.ModConfig;
import committee.nova.mods.avaritia.util.ToolUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 世界崩解之镐的「点中即挖」。
 *
 * <p>原版的破坏进度对硬度为 -1 的方块恒为 0（屏障、下界传送门、末地传送门、
 * 末地折跃门都属于这一类），任何有限的挖掘速度都打不穿。永爱之刃的做法是
 * 左键点中方块后不走破坏进度，直接掉落并替换成空气。这里照做，但只对
 * 世界崩解之镐生效，且只在服务端结算。</p>
 *
 * <p>连锁不看手里拿什么：穿齐无尽四件套、按住连锁键，任何方式挖掉方块（镐、别的工具、
 * 甚至空手）都会把相邻的同种方块一起挖掉，上限 {@link #CHAIN_LIMIT}，做法与永爱的
 * {@code ChainLogic.findChain} 一致。锤子（范围挖掘）模式不连锁。</p>
 *
 * <p>潜行时不触发，把原版的精细挖掘留给玩家。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia")
public final class InfinityPickaxeHandler {

    /** 一次连锁最多挖掉的方块数（含点中的那一块）。客户端预览用同一个上限。 */
    public static final int CHAIN_LIMIT = 64;

    /** 玩家是否按住连锁键。客户端发 {@code C2SChainKeyPacket} 维护，登出时清掉。 */
    private static final Map<UUID, Boolean> CHAIN_HELD = new ConcurrentHashMap<>();

    /** 正在执行连锁挖掘。连锁里挖掉的方块会再次触发破坏事件，靠它避免递归连锁。 */
    private static final ThreadLocal<Integer> CHAIN_DEPTH = ThreadLocal.withInitial(() -> 0);

    /** 记录连锁键状态。只在按下/松开变化时由网络包调用。 */
    public static void setChainHeld(ServerPlayer player, boolean down) {
        if (down) {
            CHAIN_HELD.put(player.getUUID(), Boolean.TRUE);
        } else {
            CHAIN_HELD.remove(player.getUUID());
        }
    }

    private InfinityPickaxeHandler() {
    }

    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        Level level = event.getLevel();
        if (level.isClientSide() || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        Player player = event.getEntity();
        if (!(player instanceof ServerPlayer) || player.isShiftKeyDown()) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (!(stack.getItem() instanceof InfinityPickaxeItem)) {
            return;
        }
        BlockPos pos = event.getPos();
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return;
        }
        if (ISwitchable.isMode(stack, "infinity_pickaxe_hammer")) {
            // 范围挖掘。它直接删方块，不发破坏事件
            ToolUtils.destroyMaterialBlocks((ServerPlayer) player, pos, ModConfig.pickAxeBreakRange.get());
        } else {
            // 普通挖掘同样不发破坏事件，所以连锁不能指望 BreakEvent，在这里直接接上
            breakBlock(serverLevel, player, stack, pos);
            chainAround(serverLevel, (ServerPlayer) player, stack, pos, state);
        }
        event.setCanceled(true);
    }

    /**
     * 四件套连锁。挂在破坏事件上而不是左键上：镐的「点中即挖」取消了左键事件，
     * 但方块确实被挖掉了，破坏事件照样发，所以镐、别的工具和空手走的是同一条路。
     * 自己的 {@link #breakBlock} 会再进来一次，用深度挡住，避免连锁套连锁。
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (CHAIN_DEPTH.get() > 0 || event.getLevel().isClientSide()) {
            return;
        }
        Player player = event.getPlayer();
        if (!(player instanceof ServerPlayer serverPlayer)
                || !(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (player.isShiftKeyDown()) {
            return;
        }
        chainAround(serverLevel, serverPlayer, player.getMainHandItem(), event.getPos(), event.getState());
    }

    /**
     * 按住连锁键且穿齐四件套时，把起点周围相邻的同种方块一起挖掉。
     * 起点本身由调用方处理，这里跳过。{@link #breakBlock} 会再次触发破坏事件，
     * 用深度挡住，避免连锁套连锁。
     */
    private static void chainAround(ServerLevel level, ServerPlayer player, ItemStack stack,
                                    BlockPos origin, BlockState state) {
        if (CHAIN_DEPTH.get() > 0 || !CHAIN_HELD.containsKey(player.getUUID()) || !ToolUtils.isInfinite(player)) {
            return;
        }
        CHAIN_DEPTH.set(1);
        try {
            for (BlockPos target : chain(level, origin, state, CHAIN_LIMIT)) {
                if (!target.equals(origin)) {
                    breakBlock(level, player, stack, target);
                }
            }
        } finally {
            CHAIN_DEPTH.set(0);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        CHAIN_HELD.remove(event.getEntity().getUUID());
    }

    /** 掉落、经验、替换成空气。硬度不参与判断，屏障和传送门同样挖得掉。 */
    private static void breakBlock(ServerLevel level, Player player, ItemStack stack, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return;
        }
        BlockEntity blockEntity = level.getBlockEntity(pos);
        Block.dropResources(state, level, pos, blockEntity, player, stack);
        int exp = state.getExpDrop(level, level.random, pos, 0, 0);
        if (exp > 0) {
            state.getBlock().popExperience(level, pos, exp);
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        level.levelEvent(2001, pos, Block.getId(state));
    }

    /**
     * 从起点沿 26 邻接找同种方块，结果含起点，最多 {@code limit} 个。
     * 只看已加载的区块，不主动加载新区块。服务端挖掘和客户端预览共用这一份。
     */
    public static Set<BlockPos> chain(Level level, BlockPos start, BlockState startState, int limit) {
        Set<BlockPos> found = new HashSet<>();
        Block block = startState.getBlock();
        Set<BlockPos> seen = new HashSet<>();
        Queue<BlockPos> pending = new ArrayDeque<>();
        seen.add(start);
        pending.add(start);
        while (!pending.isEmpty() && found.size() < limit) {
            BlockPos current = pending.poll();
            found.add(current);
            if (found.size() >= limit) {
                break;
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        BlockPos next = current.offset(dx, dy, dz);
                        if (!seen.add(next) || !level.isLoaded(next)) {
                            continue;
                        }
                        if (level.getBlockState(next).is(block)) {
                            pending.add(next);
                        }
                    }
                }
            }
        }
        return found;
    }
}
