package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.client.ClientWard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 客户端死亡界面拦截（一）：{@code Minecraft.setScreen} 头取消。
 *
 * <p>佩戴者受保护时，凡是死亡界面的打开请求在这里被吃掉——界面根本不出现，
 * 也就不会产生「点重生 → 服务端 respawn 把玩家换掉」的后续。</p>
 *
 * <p>识别规则见 {@link ClientWard#isDeathScreen}。移植自永恒之爱 MinecraftMixin。</p>
 */
@Mixin(Minecraft.class)
public abstract class InfinityDeathScreenMixin {

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void avaritia$blockDeathScreen(Screen screen, CallbackInfo ci) {
        if (!InfinityWard.CLIENT_DEATH_WARD) {
            return;
        }
        if (ClientWard.isProtectedClient() && ClientWard.isDeathScreen(screen)) {
            ci.cancel();
        }
    }

    /** 每 tick 尾巡检：哪怕界面已经打开（绕过 setScreen 的实现）也直接关掉。 */
    @Inject(method = "tick", at = @At("TAIL"))
    private void avaritia$closeDeathScreen(CallbackInfo ci) {
        if (!InfinityWard.CLIENT_DEATH_WARD) {
            return;
        }
        ClientWard.closeDeathScreen((Minecraft) (Object) this);
    }
}
