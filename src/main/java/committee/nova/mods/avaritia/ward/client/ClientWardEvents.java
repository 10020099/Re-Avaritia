package committee.nova.mods.avaritia.ward.client;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 客户端防护的事件驱动（自永恒之爱移植）。
 *
 * <p>双路驱动，与死亡界面拦截形成双保险：</p>
 * <ul>
 *   <li>{@code ClientTickEvent} START：只记录安全点；END：全量修复；</li>
 *   <li>{@code RenderTickEvent} START：全量修复（每帧，覆盖 tick 间隙）。</li>
 * </ul>
 *
 * <p>登录 / 换维度时清安全点记忆。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia", value = Dist.CLIENT)
public final class ClientWardEvents {

    private ClientWardEvents() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (!InfinityWard.CLIENT_REPAIR_WARD) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (event.phase == TickEvent.Phase.START) {
            ClientWard.repair(minecraft, true);
        } else {
            ClientWard.repair(minecraft, false);
        }
    }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (!InfinityWard.CLIENT_REPAIR_WARD) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            ClientWard.repair(Minecraft.getInstance(), false);
        }
    }

    /** 换维度时安全点失效（维度内坐标不可比）。 */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        ClientWard.forget(event.getEntity().getUUID());
    }

    /** 登出时清安全点。 */
    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        ClientWard.forget(event.getEntity().getUUID());
    }
}
