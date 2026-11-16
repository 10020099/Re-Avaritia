package committee.nova.mods.avaritia.core.launch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.List;
import java.util.Set;

/**
 * <h2>血量槽归位（allSuper 式方法改写）</h2>
 *
 * <p>有些 Boss 把 {@code getHealth()} 覆写成一个<b>恒定值</b>（通常是「恒等于上限」），
 * 真实血量另存（加密字符串、自建累加器、Boss 血条进度），并在此基础上搭一套
 * 「反作弊 / 不可死」判定。这类目标的表现是：<b>血条不动、怎么打都不死</b>。</p>
 *
 * <p>本层不去猜它的血量存在哪、也不去解析它的编码格式，而是直接<b>把三处覆写改回父类实现</b>：</p>
 * <ul>
 *   <li>{@code getHealth()} —— 读回原生血量槽；</li>
 *   <li>{@code setHealth(float)} —— 写回原生血量槽（原版这里是唯一真相）；</li>
 *   <li>{@code die(DamageSource)} —— 走原生死亡流程，绕过「反作弊不放行」的短路。</li>
 * </ul>
 *
 * <h3>为什么这能「一刀砍死」</h3>
 * <p>改完之后原生血量重新成为唯一真相：判定层把血写成 0 的那一刻，
 * 目标自己的血量读数就是 0，死亡流程也正常进入——与它的反作弊开没开、
 * 编码格式是什么、有没有外部线程监护都无关。</p>
 *
 * <h3>识别判据（纯行为，不认类名/模组名）</h3>
 * <p>只处理满足下面条件的方法：</p>
 * <ol>
 *   <li>方法名/描述符是血量三件套之一（SRG 名），说明它确实在
 *       {@code LivingEntity} 这条继承链上；</li>
 *   <li><b>不调用父类同名实现</b>（{@code INVOKESPECIAL super.xxx}）——完全接管了语义；</li>
 *   <li><b>不碰原生血量槽</b>（{@code LivingEntity.DATA_HEALTH_ID}）。
 *       碰了说明它是在原生值上做加工，属于正常覆写，原样保留。</li>
 * </ol>
 * <p>三条同时成立 = 「血量读数被劫持」的签名。只有命中这个签名的类，
 * 才会连带改写它的 {@code die}——避免误伤带正常死亡演出的 Boss。</p>
 *
 * <p><b>开关</b>：{@code -Davaritia.ward.healthSlot=false} 可整层关闭；
 * 本类只做字节码字符串匹配，不引用任何游戏类（启动期安全）。</p>
 */
public final class HealthSlotRestorer {

    /** {@code LivingEntity#getHealth()F} */
    private static final String GET_HEALTH = "m_21223_";
    private static final String GET_HEALTH_DESC = "()F";

    /** {@code LivingEntity#setHealth(F)V} */
    private static final String SET_HEALTH = "m_21153_";
    private static final String SET_HEALTH_DESC = "(F)V";

    /** {@code LivingEntity#die(Lnet/minecraft/world/damagesource/DamageSource;)V} */
    private static final String DIE = "m_6667_";
    private static final String DIE_DESC = "(Lnet/minecraft/world/damagesource/DamageSource;)V";

    /** {@code LivingEntity.DATA_HEALTH_ID} —— 原生血量同步槽。 */
    private static final String DATA_HEALTH_ID = "f_20966_";

    /** {@code Entity.getEntityData()} —— 读同步数据（原生血量槽的唯一入口）。 */
    private static final String GET_ENTITY_DATA = "m_20088_";

    /** {@code SynchedEntityData.get(accessor)} —— 从同步数据里取值。 */
    private static final String SYNCED_GET = "m_135370_";

    /**
     * 引擎类永不改写。
     *
     * <p>踩过：{@code LivingEntity} 自己也声明了 {@code getHealth}，它的父类
     * {@code Entity} 没有这个方法，一旦改写就会把整条链打成
     * {@code NoSuchMethodError: Entity.getHealth()}，游戏起不来。</p>
     */
    private static final String[] ENGINE_PREFIXES = {
        "net/minecraft/",
        "net/minecraftforge/",
        "cpw/mods/",
        "com/mojang/",
        "org/spongepowered/",
        "org/objectweb/",
    };

    /** 已处理的类（幂等；ModLauncher 可能对同一类多次调用）。 */
    private static final Set<String> DONE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private HealthSlotRestorer() {
    }

    /** 运行期开关：默认开启，JVM 参数可关。 */
    private static boolean enabled() {
        String value = System.getProperty("avaritia.ward.healthSlot");
        return value == null || !"false".equalsIgnoreCase(value);
    }

    /**
     * 处理一个类。
     *
     * @return true 表示有方法被改写
     */
    public static boolean transform(ClassNode classNode) {
        if (classNode == null || classNode.name == null || classNode.superName == null) {
            return false;
        }
        if (!enabled()) {
            return false;
        }
        if ((classNode.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ANNOTATION)) != 0) {
            return false;
        }
        for (String prefix : ENGINE_PREFIXES) {
            if (classNode.name.startsWith(prefix)) {
                return false;                 // 引擎类不动：父类未必有同名实现
            }
        }
        // {@code Entity} 是唯一没有这三个方法的父类，直接继承它的类改写后必然
        // 抛 NoSuchMethodError。这一条是踩过坑之后的硬保险。
        if ("net/minecraft/world/entity/Entity".equals(classNode.superName)) {
            return false;
        }
        // 自身不处理：避免动到我们自己的血量修复路径
        if (classNode.name.startsWith("committee/nova/mods/avaritia/")) {
            return false;
        }
        if (DONE.contains(classNode.name)) {
            return false;
        }

        MethodNode getHealth = find(classNode, GET_HEALTH, GET_HEALTH_DESC);
        if (getHealth == null) {
            return false;                     // 没接管血量读数，不是目标
        }
        if (alreadyRestored(classNode, getHealth)) {
            return false;
        }
        if (!isHijacked(classNode, getHealth)) {
            return false;                     // 正常覆写：在原生值上加工，原样保留
        }

        boolean changed = restore(classNode, getHealth, Type.FLOAT_TYPE);

        MethodNode setHealth = find(classNode, SET_HEALTH, SET_HEALTH_DESC);
        if (setHealth != null && !alreadyRestored(classNode, setHealth) && isHijacked(classNode, setHealth)) {
            changed |= restore(classNode, setHealth, Type.VOID_TYPE);
        }

        MethodNode die = find(classNode, DIE, DIE_DESC);
        if (die != null && !alreadyRestored(classNode, die) && isHijacked(classNode, die)) {
            changed |= restore(classNode, die, Type.VOID_TYPE);
        }

        if (changed) {
            DONE.add(classNode.name);
            LaunchLog.info("avaritia health-slot: 血量槽已归位 " + classNode.name
                + "（getHealth/setHealth/die → super）");
        }
        return changed;
    }

    // ------------------------------------------------------------------
    // 判定
    // ------------------------------------------------------------------

    private static MethodNode find(ClassNode classNode, String name, String desc) {
        List<MethodNode> methods = classNode.methods;
        if (methods == null) {
            return null;
        }
        for (MethodNode method : methods) {
            if (name.equals(method.name) && desc.equals(method.desc)) {
                return method;
            }
        }
        return null;
    }

    /** 已经是「直接转调父类」的形状就不再重复改写。 */
    private static boolean alreadyRestored(ClassNode classNode, MethodNode method) {
        if (method.instructions == null || method.instructions.size() < 2) {
            return false;
        }
        AbstractInsnNode first = method.instructions.getFirst();
        if (!(first instanceof VarInsnNode load) || load.getOpcode() != Opcodes.ALOAD || load.var != 0) {
            return false;
        }
        for (AbstractInsnNode insn = first.getNext(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call) {
                return call.getOpcode() == Opcodes.INVOKESPECIAL
                    && method.name.equals(call.name)
                    && classNode.superName.equals(call.owner);
            }
        }
        return false;
    }

    /**
     * 判断这个方法是否「劫持」了原生血量语义。
     *
     * <p>两条都要成立：不调用父类实现、不碰原生血量槽。</p>
     */
    private static boolean isHijacked(ClassNode classNode, MethodNode method) {
        if (method.instructions == null || method.instructions.size() == 0) {
            return false;
        }
        boolean callsSuper = false;
        boolean touchesSlot = false;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call) {
                if (call.getOpcode() == Opcodes.INVOKESPECIAL
                        && method.name.equals(call.name)
                        && method.desc.equals(call.desc)
                        && classNode.superName.equals(call.owner)) {
                    callsSuper = true;
                }
            } else if (insn instanceof FieldInsnNode field && DATA_HEALTH_ID.equals(field.name)) {
                touchesSlot = true;
            } else if (insn instanceof MethodInsnNode read
                    && (GET_ENTITY_DATA.equals(read.name) || SYNCED_GET.equals(read.name))) {
                // 读同步数据 = 在原生血量槽上取值：属于正常覆写，原样保留。
                // （LivingEntity 自己的 getHealth 就是这么写的，这条判据是防误判的关键。）
                touchesSlot = true;
            }
        }
        return !callsSuper && !touchesSlot;
    }

    // ------------------------------------------------------------------
    // 改写：方法体整体替换为 super.xxx(...)
    // ------------------------------------------------------------------

    /**
     * 把方法体替换成「直接转调父类同名方法」。
     *
     * <p>不留原逻辑：这一层的目的就是让原生血量重新成为唯一真相。
     * 需要保留原实现的场合由 JVM 参数整层关闭。</p>
     */
    private static boolean restore(ClassNode classNode, MethodNode method, Type returnType) {
        if ((method.access & (Opcodes.ACC_NATIVE | Opcodes.ACC_ABSTRACT)) != 0) {
            return false;
        }
        Type[] args = Type.getArgumentTypes(method.desc);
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

        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        int slot = 1;
        for (Type arg : args) {
            method.instructions.add(new VarInsnNode(arg.getOpcode(Opcodes.ILOAD), slot));
            slot += arg.getSize();
        }
        method.instructions.add(new MethodInsnNode(
            Opcodes.INVOKESPECIAL, classNode.superName, method.name, method.desc, false));
        method.instructions.add(new InsnNode(returnType.getOpcode(Opcodes.IRETURN)));

        // 直线代码：不需要栈映射帧，也不引入新局部变量
        method.maxStack = Math.max(2, slot);
        method.maxLocals = Math.max(method.maxLocals, slot);
        // 名字保持不变：对外仍是同一个覆写，只是行为等价于「没覆写」——
        // 反射按名查找、内部 this 调用都不会受影响。
        return true;
    }
}
