package committee.nova.mods.avaritia.init.handler;

import committee.nova.mods.avaritia.common.item.tools.infinity.InfinityPickaxeItem;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 世界崩解之镐的「点中即挖」。
 *
 * <p>原版的破坏进度对硬度为 -1 的方块恒为 0（屏障、下界传送门、末地传送门、
 * 末地折跃门都属于这一类），任何有限的挖掘速度都打不穿。永爱之刃的做法是
 * 左键点中方块后不走破坏进度，直接掉落并替换成空气。这里照做，但只对
 * 世界崩解之镐生效，且只在服务端结算。</p>
 *
 * <p>潜行时不触发，把原版的精细挖掘留给玩家。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia")
public final class InfinityPickaxeHandler {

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
        BlockEntity blockEntity = level.getBlockEntity(pos);
        Block.dropResources(state, level, pos, blockEntity, player, stack);
        int exp = state.getExpDrop(serverLevel, serverLevel.random, pos, 0, 0);
        if (exp > 0) {
            state.getBlock().popExperience(serverLevel, pos, exp);
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        level.levelEvent(2001, pos, Block.getId(state));
        event.setCanceled(true);
    }
}
