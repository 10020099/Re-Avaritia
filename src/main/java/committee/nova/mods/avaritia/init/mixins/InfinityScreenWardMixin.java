package committee.nova.mods.avaritia.init.mixins;

import committee.nova.mods.avaritia.ward.InfinityWard;
import committee.nova.mods.avaritia.ward.client.ClientWard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 客户端死亡界面拦截（二）：{@code Screen.render} 头取消 + 关闭。
 *
 * <p>对付绕过 {@code Minecraft.setScreen}、直接构造/替换屏幕字段的实现：
 * 渲染前先检查「当前屏幕是不是死亡界面」，是就 {@code setScreen(null)} 并取消渲染。</p>
 *
 * <p>移植自永恒之爱 ScreenMixin。</p>
 */
@Mixin(Screen.class)
public abstract class InfinityScreenWardMixin {

    @Shadow
    protected Minecraft minecraft;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void avaritia$closeDeathScreenOnRender(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (!InfinityWard.CLIENT_DEATH_WARD) {
            return;
        }
        if (ClientWard.isProtectedClient() && ClientWard.isDeathScreen((Screen) (Object) this)) {
            if (minecraft != null) {
                minecraft.setScreen(null);
            }
            ci.cancel();
        }
    }
}
