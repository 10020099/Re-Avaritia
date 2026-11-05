package committee.nova.mods.avaritia.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import committee.nova.mods.avaritia.client.AvaritiaForgeClient;
import committee.nova.mods.avaritia.common.net.C2SChainKeyPacket;
import committee.nova.mods.avaritia.init.handler.InfinityPickaxeHandler;
import committee.nova.mods.avaritia.init.handler.NetworkHandler;
import committee.nova.mods.avaritia.util.ToolUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.awt.Color;
import java.util.Collections;
import java.util.Set;

/**
 * 无尽四件套的连锁预览。
 *
 * <p>做法照永爱的 {@code chainmining.client.ClientEvents}：客户端每 tick 按准心指向的方块
 * 重算连锁集合，渲染阶段只给集合的外露面画边框，被同类方块挡住的面不画，
 * 所以看起来是一整块连通区域的轮廓而不是一堆重叠的格子。</p>
 *
 * <p>颜色用彩虹循环，和物品名的彩虹渐变是同一个思路。锤子模式和潜行时不显示。</p>
 */
@Mod.EventBusSubscriber(modid = "avaritia", value = Dist.CLIENT)
public final class ChainPreviewRenderer {

    private static final int MAX_RENDER_BLOCKS = 2048;
    private static final double RENDER_DISTANCE_SQR = 48.0 * 48.0;
    /** 边框略微外扩，避免和方块表面共面闪烁。 */
    private static final double OUTSET = 0.002;

    private static Set<BlockPos> highlighted = Collections.emptySet();
    private static BlockPos lastTarget = null;
    /** 上次同步给服务端的按键状态，只在变化时发包。 */
    private static boolean lastKeyDown = false;

    private ChainPreviewRenderer() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            if (lastKeyDown) {
                lastKeyDown = false;
                NetworkHandler.CHANNEL.sendToServer(new C2SChainKeyPacket(false));
            }
            clear();
            return;
        }
        boolean keyDown = AvaritiaForgeClient.CHAIN_KEY.isDown();
        if (keyDown != lastKeyDown) {
            lastKeyDown = keyDown;
            NetworkHandler.CHANNEL.sendToServer(new C2SChainKeyPacket(keyDown));
        }
        // 连锁跟四件套走，不看手里拿什么，锤子模式也照样连锁
        boolean chainActive = keyDown
                && ToolUtils.isInfinite(minecraft.player)
                && !minecraft.player.isShiftKeyDown();
        if (!chainActive || !(minecraft.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK) {
            clear();
            return;
        }
        BlockPos target = hit.getBlockPos();
        BlockState state = minecraft.level.getBlockState(target);
        if (state.isAir()) {
            clear();
            return;
        }
        if (target.equals(lastTarget)) {
            return;
        }
        lastTarget = target;
        highlighted = InfinityPickaxeHandler.chain(minecraft.level, target, state, InfinityPickaxeHandler.CHAIN_LIMIT);
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || highlighted.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 camera = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffer = minecraft.renderBuffers().bufferSource();
        VertexConsumer consumer = buffer.getBuffer(RenderType.lines());
        float[] color = rainbow();

        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        Matrix4f pose = poseStack.last().pose();
        Matrix3f normal = poseStack.last().normal();
        int drawn = 0;
        for (BlockPos pos : highlighted) {
            if (drawn >= MAX_RENDER_BLOCKS) {
                break;
            }
            double dx = pos.getX() + 0.5 - camera.x;
            double dy = pos.getY() + 0.5 - camera.y;
            double dz = pos.getZ() + 0.5 - camera.z;
            if (dx * dx + dy * dy + dz * dz > RENDER_DISTANCE_SQR) {
                continue;
            }
            for (Direction face : Direction.values()) {
                if (highlighted.contains(pos.relative(face))) {
                    continue;
                }
                drawFaceEdges(consumer, pose, normal, pos, face, color);
            }
            drawn++;
        }
        poseStack.popPose();
        buffer.endBatch(RenderType.lines());
    }

    private static void drawFaceEdges(VertexConsumer consumer, Matrix4f pose, Matrix3f normal,
                                      BlockPos pos, Direction face, float[] color) {
        float x0 = (float) (pos.getX() - OUTSET);
        float y0 = (float) (pos.getY() - OUTSET);
        float z0 = (float) (pos.getZ() - OUTSET);
        float x1 = (float) (pos.getX() + 1 + OUTSET);
        float y1 = (float) (pos.getY() + 1 + OUTSET);
        float z1 = (float) (pos.getZ() + 1 + OUTSET);
        float[][] corners = switch (face) {
            case DOWN -> new float[][]{{x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1}};
            case UP -> new float[][]{{x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}};
            case NORTH -> new float[][]{{x0, y0, z0}, {x1, y0, z0}, {x1, y1, z0}, {x0, y1, z0}};
            case SOUTH -> new float[][]{{x0, y0, z1}, {x1, y0, z1}, {x1, y1, z1}, {x0, y1, z1}};
            case WEST -> new float[][]{{x0, y0, z0}, {x0, y0, z1}, {x0, y1, z1}, {x0, y1, z0}};
            case EAST -> new float[][]{{x1, y0, z0}, {x1, y0, z1}, {x1, y1, z1}, {x1, y1, z0}};
        };
        for (int i = 0; i < 4; i++) {
            float[] from = corners[i];
            float[] to = corners[(i + 1) % 4];
            consumer.vertex(pose, from[0], from[1], from[2]).color(color[0], color[1], color[2], 1.0F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
            consumer.vertex(pose, to[0], to[1], to[2]).color(color[0], color[1], color[2], 1.0F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
        }
    }

    /** 五秒转一圈的彩虹色，和永爱 chainColor=rainbow 的算法一致。 */
    private static float[] rainbow() {
        float hue = (float) (System.currentTimeMillis() % 5000L) / 5000.0F;
        int rgb = Color.HSBtoRGB(hue, 1.0F, 1.0F);
        return new float[]{(rgb >> 16 & 0xFF) / 255.0F, (rgb >> 8 & 0xFF) / 255.0F, (rgb & 0xFF) / 255.0F};
    }

    /**
     * 左上角的连锁信息：按住连锁键就显示。对准可连锁的方块时带上数量，
     * 没对准时只显示「连锁」提示，让人知道键是按着的。
     */
    @SubscribeEvent
    public static void onRenderOverlay(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.CROSSHAIR.type()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.screen != null || !lastKeyDown) {
            return;
        }
        Component text = highlighted.isEmpty()
                ? Component.translatable("hud.avaritia.chain")
                : Component.translatable("hud.avaritia.chain.count", highlighted.size(), InfinityPickaxeHandler.CHAIN_LIMIT);
        GuiGraphics graphics = event.getGuiGraphics();
        graphics.drawString(minecraft.font, text, 4, 4, 0xFFFFFF, true);
    }

    private static void clear() {
        highlighted = Collections.emptySet();
        lastTarget = null;
    }
}
