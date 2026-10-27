package committee.nova.mods.avaritia.init.handler;

import committee.nova.mods.avaritia.ward.KillFallback;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 击杀回退管线的每 tick 驱动。
 *
 * <h3>为什么挂在服务端 tick 末尾</h3>
 * <p>回退需要<b>跨 tick 持续</b>：目标可能给伤害加了墙钟冷却（
 * {@code System.currentTimeMillis()} 级别的闸），一 tick 内连打再多也只有一次生效。
 * 引擎层没法在一 tick 内"快进时间"，所以只能每 tick 来一次，让目标自己的冷却当限速。</p>
 *
 * <p>挂在 {@code Phase.END} 而不是 {@code START}：让这一 tick 里所有实体逻辑都跑完，
 * 我们再动手，避免和它们的 AI 抢同一个 tick 的状态。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia")
public final class KillFallbackHandler {

    private KillFallbackHandler() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        var server = event.getServer();
        if (server == null) {
            return;
        }
        KillFallback.tickAll(server);
    }
}
