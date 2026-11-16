package committee.nova.mods.avaritia.core.launch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;
import java.util.Set;

/**
 * <h2>对手机制拦截 —— 在它动底层之前先废掉它的手段</h2>
 *
 * <p>有的实体之所以「怎么打都不死」，不是血量高，而是它<b>自己在最底层改东西</b>：
 * 用运行期生成的子类换 klass 指针、用 mixin 把移除链 cancel 掉。这种对手按血量思路
 * 永远打不动，因为它读写的根本不是原生血量。</p>
 *
 * <p>本类在类加载期把这些手段本身废掉（不改它的血量、不碰它的标志位）：</p>
 *
 * <ul>
 *   <li><b>klass 指针写入</b>：方法签名是 {@code (Entity, Class)}、同时用到
 *       {@code allocateInstance} 与 {@code putInt/putLong} —— 那是「按类分配一个模板对象，
 *       再把它的 klass 字写进目标对象」的手法。把这个方法体清空后，
 *       运行期换类不再发生，原生读数一路通到底。</li>
 *   <li><b>移除链 cancel</b>：方法里同时出现 {@code setRemovalReason(null)} 和
 *       {@code CallbackInfo.cancel()} —— 那是「把死亡标记清回去 + 拦掉移除」。
 *       清空之后，原版的死亡→移除流程恢复正常。</li>
 * </ul>
 *
 * <p>两条都按<b>行为特征</b>识别，不看类名、模组名、包名。误伤面：
 * 只命中确实在做这两件事的方法，普通业务方法不会同时满足这些特征。</p>
 *
 * <p><b>开关</b>：{@code -Davaritia.ward.mechanism=false} 关闭。</p>
 */
public final class ModMechanismInterceptor {

    /** klass 指针写入方法的参数签名：{@code (Entity, Class)}。 */
    private static final String KLASS_SWAP_DESC =
        "(Lnet/minecraft/world/entity/Entity;Ljava/lang/Class;)V";

    /** 已处理的类，避免重复扫描。 */
    private static final Set<String> DONE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private ModMechanismInterceptor() {
    }

    private static boolean enabled() {
        String value = System.getProperty("avaritia.ward.mechanism");
        return value == null || !"false".equalsIgnoreCase(value);
    }

    /** @return true 表示有方法被清空 */
    public static boolean transform(ClassNode classNode) {
        if (classNode == null || classNode.name == null || !enabled()) {
            return false;
        }
        if ((classNode.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ANNOTATION)) != 0) {
            return false;
        }
        if (classNode.name.startsWith("committee/nova/mods/avaritia/")) {
            return false;
        }
        if (DONE.contains(classNode.name)) {
            return false;
        }
        List<MethodNode> methods = classNode.methods;
        if (methods == null) {
            return false;
        }
        boolean changed = false;
        for (MethodNode method : methods) {
            if (method.instructions == null || method.instructions.size() == 0) {
                continue;
            }
            if (isEmptied(method)) {
                continue;
            }
            try {
                if (isKlassSwap(method) || isResurrectionCancel(method)
                        || isPatrolRespawn(method) || isRemovalDenial(method)) {
                    neuter(method);
                    changed = true;
                    LaunchLog.info("avaritia mechanism: 已废掉 " + classNode.name + "." + method.name);
                }
            } catch (Throwable t) {
                LaunchLog.error("avaritia mechanism failed on " + classNode.name + "." + method.name, t);
            }
        }
        if (changed) {
            DONE.add(classNode.name);
        }

        // ---- mixin 类兜底：BEFORE 转换器通常碰不到 mixin 类（Mixin 子系统自己加载），
        // 但万一碰到了（有些环境会把 mixin 类也走一遍 transformer），只清方法体不够——
        // 空的注入方法仍会执行（只是什么都不做），这已经足够。这里不需要额外动作。----
        return changed;
    }

    /**
     * 「巡检塞回」签名：同一方法里既调用 {@code forceAddEntity}（把不在世界里的实体硬塞回去）
     * 又调用 {@code setAntiCheatMode}（塞回时顺手改标志）。这是外部巡检线程的 tick 本体，
     * 清空后线程空转，不再复活实体。
     */
    private static boolean isPatrolRespawn(MethodNode method) {
        boolean forceAdd = false;
        boolean antiCheat = false;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call) {
                if ("forceAddEntity".equals(call.name)) {
                    forceAdd = true;
                } else if ("setAntiCheatMode".equals(call.name)) {
                    antiCheat = true;
                }
            }
        }
        return forceAdd && antiCheat;
    }

    /**
     * 「移除拒绝」签名：调用 {@code canKill}（读那道布尔闸），且 {@code desc} 带返回值
     * 或带 {@code CallbackInfo}——即拦截「移除」相关环节的注入方法。
     *
     * <p>这类方法的具体形状有四种：cancel 掉 {@code setRemoved}/{@code removeEntity}/
     * {@code stopTracking}，以及把 {@code isRemoved()} 的返回值硬改成 false。
     * 共同点是<b>都在读 canKill 并据此否决移除链</b>。清空后原版移除语义恢复。</p>
     */
    private static boolean isRemovalDenial(MethodNode method) {
        boolean readsGate = false;
        boolean deniesRemoval = false;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof MethodInsnNode call)) {
                continue;
            }
            // 读布尔闸：目标自己的公开方法名不经混淆，字节码里就是原始名字
            if ("getCanKill".equals(call.name)) {
                readsGate = true;
            }
            // 否决移除链的动作：cancel 掉注入 / 篡改返回值 / 直接调用移除链成员
            if ("cancel".equals(call.name)
                    || "setReturnValue".equals(call.name)
                    || "setRemoved".equals(call.name)
                    || "isRemoved".equals(call.name)
                    || "removeEntity".equals(call.name)
                    || "stopTracking".equals(call.name)) {
                deniesRemoval = true;
            }
        }
        return readsGate && deniesRemoval;
    }

    private static boolean isEmptied(MethodNode method) {
        AbstractInsnNode first = method.instructions.getFirst();
        return first != null && first.getOpcode() == Opcodes.RETURN
            && first.getNext() == null;
    }

    /**
     * 「换 klass 指针」签名：{@code (Entity, Class)} + 用到 {@code allocateInstance} 与
     * {@code putInt/putLong}。
     *
     * <p>注意这类实现通常<b>通过反射</b>调 Unsafe（{@code Class.getMethod(...).invoke(...)}），
     * 所以匹配的是方法里的字符串常量，而不是 Unsafe 的 INVOKE 指令。</p>
     */
    private static boolean isKlassSwap(MethodNode method) {
        if (!KLASS_SWAP_DESC.equals(method.desc)) {
            return false;
        }
        boolean allocate = false;
        boolean write = false;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String text) {
                if ("allocateInstance".equals(text)) {
                    allocate = true;
                } else if ("putInt".equals(text) || "putLong".equals(text)) {
                    write = true;
                }
            }
        }
        return allocate && write;
    }

    /**
     * 「复活 + 拦移除」签名：同时出现 {@code setRemovalReason} 与 {@code CallbackInfo.cancel}。
     *
     * <p>只拦这一件事的方法体：把死亡标记清回去 + 把移除 cancel 掉。</p>
     */
    private static boolean isResurrectionCancel(MethodNode method) {
        boolean resetRemoval = false;
        boolean cancel = false;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof MethodInsnNode call)) {
                continue;
            }
            if ("setRemovalReason".equals(call.name)) {
                resetRemoval = true;
            } else if ("cancel".equals(call.name)
                    && call.owner.endsWith("CallbackInfo")) {
                cancel = true;
            }
        }
        return resetRemoval && cancel;
    }

    /** 把方法体换成一条 {@code RETURN}，等价于「这个方法不再做任何事」。 */
    private static void neuter(MethodNode method) {
        if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
            return;
        }
        method.instructions.clear();
        if (method.tryCatchBlocks != null) {
            method.tryCatchBlocks.clear();
        }
        if (method.localVariables != null) {
            method.localVariables.clear();
        }
        if (method.visibleLocalVariableAnnotations != null) {
            method.visibleLocalVariableAnnotations.clear();
        }
        if (method.invisibleLocalVariableAnnotations != null) {
            method.invisibleLocalVariableAnnotations.clear();
        }
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        method.maxStack = 0;
    }
}
