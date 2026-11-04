package committee.nova.mods.avaritia.core.launch;

import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.EnumSet;

/**
 * 字节码层 AFTER 守卫（自永恒之爱 HeartLatePlugin 移植）。
 *
 * <h2>做什么</h2>
 * <p>以 {@code ILaunchPluginService.AFTER} 阶段处理 {@code Entity} 与 {@code LivingEntity}，
 * 在六个「语义会被对手篡改」的方法头注入守卫：</p>
 * <table border="1">
 *   <tr><th>方法</th><th>守卫真值时返回</th><th>守卫判定</th></tr>
 *   <tr><td>{@code getHealth} / {@code getMaxHealth}</td><td>受保护血量（max(1, 上限)）</td><td>isProtectedEntity</td></tr>
 *   <tr><td>{@code isDeadOrDying}</td><td>{@code false}</td><td>isProtectedEntity</td></tr>
 *   <tr><td>{@code isAlive}</td><td>{@code true}</td><td>isProtectedLifecycleAccess</td></tr>
 *   <tr><td>{@code isRemoved}</td><td>{@code false}</td><td>isProtectedLifecycleAccess</td></tr>
 *   <tr><td>{@code getRemovalReason}</td><td>{@code null}</td><td>isProtectedLifecycleAccess</td></tr>
 * </table>
 * <p>方法名同时匹配 Mojmap 与 SRG（开发/生产两套环境都生效）。
 * 本插件通过 {@link #ensureLast()} 把自己排到 {@code LaunchPluginHandler} 插件表
 * <b>队尾</b>：即使对手也在 AFTER 阶段改了这些方法，本守卫注入在它们之后、运行时在
 * 方法头优先执行——这是 mixin 之外的第二道兜底。</p>
 *
 * <h2>容错</h2>
 * <p>本类被 app classloader 加载（启动早期），<b>绝不触碰游戏类</b>；
 * 全部操作 try-catch，失败只记日志。整层可用 {@code -Davaritia.ward.byte=false} 关闭。</p>
 */
public final class WardLateLaunchPlugin implements ILaunchPluginService {

    static final String NAME = "avaritia_ward_late_guard";
    private static final String HOOKS = "committee/nova/mods/avaritia/core/launch/WardByteHooks";
    private static final String ENTITY = "net/minecraft/world/entity/Entity";
    private static final String LIVING = "net/minecraft/world/entity/LivingEntity";

    /** 是否已经排过队（幂等）。 */
    private static boolean ordered;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public EnumSet<Phase> handlesClass(Type classType, boolean isEmpty) {
        String name = classType.getClassName().replace('.', '/');
        if (ENTITY.equals(name) || LIVING.equals(name)) {
            return EnumSet.of(Phase.AFTER);
        }
        return EnumSet.noneOf(Phase.class);
    }

    @Override
    public boolean processClass(Phase phase, ClassNode classNode, Type classType) {
        if (phase != Phase.AFTER || classNode == null) {
            return false;
        }
        if (!ENTITY.equals(classNode.name) && !LIVING.equals(classNode.name)) {
            return false;
        }
        if (!WardTransformationService.launchGateEnabled()) {
            return false;
        }
        boolean changed = false;
        for (MethodNode method : classNode.methods) {
            if (method.instructions == null || method.instructions.size() == 0) {
                continue;
            }
            String key = method.name + method.desc;
            if ("()F".equals(method.desc)
                    && ("getHealth".equals(method.name) || "m_21223_".equals(method.name)
                        || "getMaxHealth".equals(method.name) || "m_21233_".equals(method.name))) {
                injectGuard(method, floatResult(), false);
                changed = true;
            } else if (("isDeadOrDying()Z".equals(key) || "m_21224_()Z".equals(key))) {
                injectGuard(method, booleanResult(false), false);
                changed = true;
            } else if (("isAlive()Z".equals(key) || "m_6084_()Z".equals(key))) {
                injectGuard(method, booleanResult(true), true);
                changed = true;
            } else if (("isRemoved()Z".equals(key) || "m_213877_()Z".equals(key))) {
                injectGuard(method, booleanResult(false), true);
                changed = true;
            } else if (("getRemovalReason()L" + ENTITY + "$RemovalReason;".replace('/', '/')).equals(key)
                    || ("m_146911_()L" + ENTITY + "$RemovalReason;").equals(key)) {
                injectGuard(method, nullResult(), true);
                changed = true;
            }
        }
        return changed;
    }

    /** 把本插件排到 LaunchPluginHandler 队尾（AFTER 阶段最后执行）。全部反射 + 容错。 */
    static synchronized void ensureLast() {
        if (ordered) {
            return;
        }
        try {
            Object launcher = Class.forName("cpw.mods.modlauncher.Launcher")
                    .getField("INSTANCE").get(null);
            java.lang.reflect.Field lpField = launcher.getClass().getDeclaredField("launchPlugins");
            lpField.setAccessible(true);
            Object launchPlugins = lpField.get(launcher);
            java.lang.reflect.Field pluginsField =
                    Class.forName("cpw.mods.modlauncher.LaunchPluginHandler")
                            .getDeclaredField("plugins");
            pluginsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Map<String, ILaunchPluginService> plugins =
                    (java.util.Map<String, ILaunchPluginService>) pluginsField.get(launchPlugins);
            if (plugins == null) {
                return;
            }
            if (plugins.size() > 1 && plugins.get(NAME) instanceof WardLateLaunchPlugin
                    && isLast(plugins)) {
                ordered = true;
                return;
            }
            java.util.LinkedHashMap<String, ILaunchPluginService> reordered =
                    new java.util.LinkedHashMap<>();
            plugins.forEach((key, plugin) -> {
                if (!NAME.equals(key)) {
                    reordered.put(key, plugin);
                }
            });
            reordered.put(NAME, new WardLateLaunchPlugin());
            pluginsField.set(launchPlugins, reordered);
            ordered = true;
            LaunchLog.info("avaritia late guard registered last ({} plugins)", reordered.size());
        } catch (Throwable t) {
            LaunchLog.error("Unable to register the late avaritia guard", t);
        }
    }

    private static boolean isLast(java.util.Map<String, ILaunchPluginService> plugins) {
        String last = null;
        for (String key : plugins.keySet()) {
            last = key;
        }
        return NAME.equals(last);
    }

    private static boolean hasGuard(MethodNode method) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call && call.owner.equals(HOOKS)) {
                return true;
            }
        }
        return false;
    }

    private static void injectGuard(MethodNode method, InsnList result, boolean lifecycle) {
        if (hasGuard(method)) {
            return;
        }
        AbstractInsnNode first = method.instructions.getFirst();
        if (first == null) {
            return;
        }
        LabelNode skip = new LabelNode();
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(org.objectweb.asm.Opcodes.ALOAD, 0));
        hook.add(new MethodInsnNode(
                org.objectweb.asm.Opcodes.INVOKESTATIC, HOOKS,
                lifecycle ? "isProtectedLifecycleAccess" : "isProtectedEntity",
                lifecycle ? "(Ljava/lang/Object;)Z" : "(Lnet/minecraft/world/entity/Entity;)Z",
                false));
        hook.add(new JumpInsnNode(org.objectweb.asm.Opcodes.IFEQ, skip));
        hook.add(result);
        hook.add(skip);
        hook.add(new org.objectweb.asm.tree.FrameNode(
                org.objectweb.asm.Opcodes.F_NEW, 0, null, 0, null));
        method.instructions.insertBefore(first, hook);
        method.maxStack = Math.max(method.maxStack, 2);
    }

    private static InsnList floatResult() {
        InsnList list = new InsnList();
        list.add(new VarInsnNode(org.objectweb.asm.Opcodes.ALOAD, 0));
        list.add(new MethodInsnNode(
                org.objectweb.asm.Opcodes.INVOKESTATIC, HOOKS, "protectedHealth",
                "(Lnet/minecraft/world/entity/LivingEntity;)F", false));
        list.add(new InsnNode(org.objectweb.asm.Opcodes.FRETURN));
        return list;
    }

    private static InsnList booleanResult(boolean value) {
        InsnList list = new InsnList();
        list.add(new InsnNode(value ? org.objectweb.asm.Opcodes.ICONST_1 : org.objectweb.asm.Opcodes.ICONST_0));
        list.add(new InsnNode(org.objectweb.asm.Opcodes.IRETURN));
        return list;
    }

    private static InsnList nullResult() {
        InsnList list = new InsnList();
        list.add(new InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
        list.add(new InsnNode(org.objectweb.asm.Opcodes.ARETURN));
        return list;
    }
}
