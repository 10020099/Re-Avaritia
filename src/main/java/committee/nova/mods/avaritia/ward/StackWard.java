package committee.nova.mods.avaritia.ward;

import java.lang.StackWalker;

/**
 * 调用栈判定（自永恒之爱 StackHelper 移植）—— 区分「原版/可信流程」与「第三方模组流程」。
 *
 * <h2>判据</h2>
 * <p>用 {@link StackWalker} 扫当前调用栈：<b>只要存在一个不属于可信包前缀的帧</b>，
 * 即判定为不可信栈。可信前缀 = 原版 / Forge / ModLauncher / Mojang / Mixin / LWJGL /
 * JDK 自身 / 本模组。</p>
 *
 * <h2>为什么按「帧存在」而不是「直接调用者」</h2>
 * <p>对手的攻击代码几乎总是从模组事件回调 / tick 回调里发起，调用链根部一定是模组帧；
 * 而原版死亡重生、跨维度、退出游戏等正常流程的调用链全部落在可信包内。
 * 按帧存在判定简单且不会误伤正常玩法。</p>
 *
 * <h2>用途</h2>
 * <p>只对「正常流程也必须放行」的入口做门控：重生（{@code PlayerList.respawn}）、
 * 移除链（{@code ChunkMap / ServerChunkCache / EntityLookup / EntitySection /
 * ServerLevel.removePlayerImmediately}）、NBT 读取、能力失效等。
 * 其余入口（血量 / die / 效果 / 冻结等）不做栈判定——命中即拦。</p>
 */
public final class StackWard {

    private StackWard() {
    }

    /** 可信包前缀（与永恒之爱一致，包名换成本模组）。 */
    private static final String[] TRUSTED_PREFIXES = {
            "net.minecraft.",
            "net.minecraftforge.",
            "cpw.mods.",
            "com.mojang.",
            "org.spongepowered.",
            "org.lwjgl.",
            // 原版自身大量使用这两套集合库：
            //   - ClientPacketListener 用 fastutil 的 IntArrayList 遍历批量移除包；
            //   - EntityTickList 的 active 表就是 Object2IntLinkedOpenHashMap。
            // 少了这两项，原版「客户端收到移除包」这条正常链路会被判成不可信栈，
            // 进而跳过 removalReason 的字段写入，导致 Entity.setRemoved 下一行 NPE。
            // 第三方攻击栈里必然还带着它自己的帧，所以放行这两套库不会削弱判定。
            "it.unimi.",
            "com.google.",
            "org.apache.",
            "java.",
            "javax.",
            "jdk.",
            "sun.",
            "committee.nova.mods.avaritia.",
    };

    private static final StackWalker WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private static boolean isUntrustedFrame(StackWalker.StackFrame frame) {
        String className = frame.getClassName();
        for (String prefix : TRUSTED_PREFIXES) {
            if (className.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 当前调用栈是否包含不可信（第三方模组）帧。
     *
     * <p>任何一步失败都返回 {@code false}（放行）——栈判定是加固层，不是唯一防线，
     * 宁漏不误拦正常流程。</p>
     */
    public static boolean isUntrustedStack() {
        try {
            return WALKER.walk(frames -> frames.anyMatch(StackWard::isUntrustedFrame));
        } catch (Throwable ignored) {
            return false;
        }
    }
}
