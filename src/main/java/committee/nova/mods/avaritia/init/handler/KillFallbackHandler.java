package committee.nova.mods.avaritia.init.handler;

import committee.nova.mods.avaritia.ward.KillFallback;
import committee.nova.mods.avaritia.ward.VanillaKill;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 击杀管线的每 tick 驱动。
 *
 * <h3>为什么挂在服务端 tick 末尾</h3>
 * <p>有两件事必须<b>跨 tick 持续</b>：</p>
 * <ul>
 *   <li>{@link KillFallback}：目标可能给伤害加了墙钟冷却
 *       （{@code System.currentTimeMillis()} 级别的闸），一 tick 内连打再多也只有一次生效。
 *       引擎层没法在一 tick 内「快进时间」，所以只能每 tick 来一次，让目标自己的冷却当限速。</li>
 *   <li>{@link VanillaKill#tick}：已经判死、但移除步骤被目标拦掉的那些实体，
 *       在宽限期过后补完原版 {@code tickDeath} 本该做的移除。</li>
 * </ul>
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
        committee.nova.mods.avaritia.ward.ExternalHealthDrain.tickAll(server);
        KillFallback.tickAll(server);
        committee.nova.mods.avaritia.ward.ExistenceDrain.tickAll(server);
        // 移除收尾：给目标一段自然死亡时间，过了还没走才算它把这步也拦了
        VanillaKill.tick(server);
    }
}
