package committee.nova.mods.avaritia.common.net;

import committee.nova.mods.avaritia.init.handler.InfinityPickaxeHandler;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 连锁键的按下/松开状态。客户端按键变化时发一次，服务端按玩家记下来，
 * 左键挖掘时据此决定要不要连锁。
 */
public class C2SChainKeyPacket {

    private final boolean down;

    public C2SChainKeyPacket(FriendlyByteBuf buf) {
        this.down = buf.readBoolean();
    }

    public C2SChainKeyPacket(boolean down) {
        this.down = down;
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBoolean(down);
    }

    public void run(Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null) {
                InfinityPickaxeHandler.setChainHeld(player, down);
            }
        });
        context.setPacketHandled(true);
    }
}
