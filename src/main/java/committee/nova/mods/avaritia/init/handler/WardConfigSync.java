package committee.nova.mods.avaritia.init.handler;

import committee.nova.mods.avaritia.ward.InfinityWard;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.config.ModConfigEvent;

/**
 * 配置 → 防护开关的同步桥。
 *
 * <h3>为什么需要它</h3>
 * <p>{@link InfinityWard} 的开关是 {@code public static boolean}，在<b>类初始化</b>时求值。
 * 而类初始化可能早于配置加载——那时 {@code ForgeConfigSpec} 的取值会抛
 * {@code IllegalStateException}，只能回落到默认值。如果不补一次刷新，
 * 玩家在 GUI 里关掉的开关就永远不会生效。</p>
 *
 * <p>所以这里监听配置的加载与重载，加载完成后调一次
 * {@link InfinityWard#refresh()} 把真实值装进去。</p>
 *
 * <h3>优先级</h3>
 * <p>{@code -Davaritia.ward.<key>=false}（JVM 参数）> 配置文件 > 默认值。
 * JVM 参数永远最高，是为了在不改配置文件的前提下做临时对照实验。</p>
 *
 * <p>本类挂在 <b>MOD 事件总线</b>上：{@code ModConfigEvent} 是 {@code IModBusEvent}，
 * 挂到 Forge 总线是收不到的。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class WardConfigSync {

    private WardConfigSync() {
    }

    /** 配置首次加载完成。 */
    @SubscribeEvent
    public static void onConfigLoading(ModConfigEvent.Loading event) {
        InfinityWard.refresh();
        committee.nova.mods.avaritia.ward.hold.HoldWard.refresh();
        committee.nova.mods.avaritia.ward.mobility.MobilityWard.refresh();
        committee.nova.mods.avaritia.ward.aim.AimWard.refresh();
    }

    /** 运行期重载（GUI 保存、{@code /reload}）。 */
    @SubscribeEvent
    public static void onConfigReloading(ModConfigEvent.Reloading event) {
        InfinityWard.refresh();
        committee.nova.mods.avaritia.ward.hold.HoldWard.refresh();
        committee.nova.mods.avaritia.ward.mobility.MobilityWard.refresh();
        committee.nova.mods.avaritia.ward.aim.AimWard.refresh();
    }
}
