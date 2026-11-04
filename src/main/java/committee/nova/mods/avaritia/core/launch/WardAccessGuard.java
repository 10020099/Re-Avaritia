package committee.nova.mods.avaritia.core.launch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * 全局字节码插桩（对照永恒之爱 AccessTransformer 的 FieldRule + MethodRule 两层）。
 *
 * <h2>第一层：字段写入插桩（FieldRule）</h2>
 * <p>与永恒之爱同一组字段（名字 + 描述符双匹配，<b>不比对 owner</b>——
 * 这样任意子类的写入都覆盖）：</p>
 * <ul>
 *   <li>{@code dead} / {@code f_20890_} {@code Z}</li>
 *   <li>{@code removalReason} / {@code f_146795_} {@code L...Entity$RemovalReason;}</li>
 *   <li>{@code deathTime} / {@code f_20919_} {@code I}</li>
 *   <li>{@code hurtTime} / {@code f_20916_} {@code I}</li>
 *   <li>{@code hurtDuration} / {@code f_20917_} {@code I}</li>
 *   <li>{@code position} / {@code f_19825_} {@code L...Vec3;}</li>
 *   <li>{@code blockPosition} / {@code f_19826_} {@code L...BlockPos;}</li>
 *   <li>{@code chunkPosition} / {@code f_185933_} {@code L...ChunkPos;}</li>
 * </ul>
 *
 * <h2>第二层：方法调用点插桩（MethodRule）—— 关键补齐</h2>
 *
 * <p><b>这一层此前缺失，正是「抗不住」的根因。</b>有些实现（如试炼碑）不改方法
 * <i>定义</i>，而是把所有类里对这几个方法的<b>调用点</b>改写成
 * {@code min(原值, 上限×(1−外部系数))} 之类的压低逻辑：</p>
 * <pre>
 * ;; 它在调用点插入：DUP; INVOKEVIRTUAL getHealth; SWAP; INVOKESTATIC 压低钩子
 * </pre>
 * <p>于是我们注入到 {@code getHealth()} <b>方法头</b>的守卫（返回满血）会先被正确执行、
 * 返回满血，但调用方那一层压低钩子又把满血压成负数——方法头守卫<b>打不过调用点改写</b>。</p>
 *
 * <p>与永恒之爱一致的正解：对同样的 5 个方法，把<b>调用点</b>也包一层守卫，
 * 受保护实体直接短路成可信读数，不再让任何一方注入的压低钩子拿到值：</p>
 * <ul>
 *   <li>{@code getHealth} / {@code m_21223_} {@code ()F} → 受保护时返回 {@code max(1, 上限)}</li>
 *   <li>{@code isDeadOrDying} / {@code m_21224_} {@code ()Z} → 受保护时返回 {@code false}</li>
 *   <li>{@code isAlive} / {@code m_6084_} {@code ()Z} → 受保护时返回 {@code true}</li>
 *   <li>{@code isRemoved} / {@code m_213877_}/{@code m_240725_} {@code ()Z} → 受保护时返回 {@code false}</li>
 *   <li>{@code getRemovalReason} / {@code m_146911_} {@code ()LEntity$RemovalReason;} → 受保护时返回 {@code null}</li>
 * </ul>
 * <p>方法名同时匹配 Mojmap 与 SRG（开发/生产两套环境都生效）。</p>
 *
 * <h2>字节码形态（与永恒之爱一致：条件跳过，不替换）</h2>
 * <pre>
 * ;; ---- 字段写入，PUTFIELD 处栈 = (ref, value) ----
 * DUP2; INVOKESTATIC shouldBlock...(Object,&lt;T&gt;)Z; IFEQ original; POP2; GOTO done
 * original: PUTFIELD ...        ;; 原始指令原样保留
 * done:
 *
 * ;; ---- 方法调用点，INVOKEVIRTUAL 处栈 = (recv) ----
 * DUP; INVOKESTATIC shouldGate...(Object)Z; IFEQ keep
 *       &lt;可信读数&gt;             ;; 受保护：直接产出结果
 * GOTO done
 * keep: INVOKEVIRTUAL ...       ;; 未受保护：原调用照常（含对手注入的压低钩子）
 * done:
 * </pre>
 *
 * <p><b>为什么方法头守卫之外还要调用点守卫</b>：对手的压低钩子挂在<b>调用方</b>，
 * 只有把守卫也挂到调用方、且抢在它前面执行，才能拦住。两类守卫互补，缺一不可。</p>
 *
 * <p>本层运行在 {@code BEFORE} 阶段、且本插件被排到 {@code LaunchPluginHandler} <b>队首</b>，
 * 因此对于同一阶段内后注册的对手插件（它们的插桩在我们之后发生、包在我们的
 * {@code keep} 分支里），受保护实体的调用点仍走我们的 {@code 可信读数} 分支取胜。</p>
 */
public final class WardAccessGuard {

    private static final String HOOKS = "committee/nova/mods/avaritia/core/launch/WardByteHooks";

    /** 本模组桥接包：自身不插桩，避免递归。 */
    private static final String BRIDGE_PREFIX = "committee/nova/mods/avaritia/core/launch";

    /** 本模组整体包前缀：字段写入放行（我们的修复路径要能写）。 */
    private static final String OWN_PREFIX = "committee/nova/mods/avaritia/";

    // ================================================================= 字段规则

    /** 字段规则：name / SRG name / 描述符 / 钩子（描述符由字段类型决定）。 */
    private static final class FieldRule {
        final String name;
        final String srgName;
        final String desc;
        final String hook;
        final String hookDesc;

        FieldRule(String name, String srgName, String desc, String hook, String hookDesc) {
            this.name = name;
            this.srgName = srgName;
            this.desc = desc;
            this.hook = hook;
            this.hookDesc = hookDesc;
        }

        boolean matches(FieldInsnNode f) {
            // owner 可比可不比；这里不比对，覆盖所有子类（与永恒之爱一致）
            return desc.equals(f.desc) && (name.equals(f.name) || srgName.equals(f.name));
        }
    }

    private static final FieldRule[] FIELD_RULES = {
            // 引用类型：钩子签名 (Object, Object)Z —— 引用在栈上就是 Object
            new FieldRule("removalReason", "f_146795_",
                    "Lnet/minecraft/world/entity/Entity$RemovalReason;",
                    "shouldBlockFieldRef", "(Ljava/lang/Object;Ljava/lang/Object;)Z"),
            new FieldRule("position", "f_19825_",
                    "Lnet/minecraft/world/phys/Vec3;",
                    "shouldBlockFieldRef", "(Ljava/lang/Object;Ljava/lang/Object;)Z"),
            new FieldRule("blockPosition", "f_19826_",
                    "Lnet/minecraft/core/BlockPos;",
                    "shouldBlockFieldRef", "(Ljava/lang/Object;Ljava/lang/Object;)Z"),
            new FieldRule("chunkPosition", "f_185933_",
                    "Lnet/minecraft/world/level/ChunkPos;",
                    "shouldBlockFieldRef", "(Ljava/lang/Object;Ljava/lang/Object;)Z"),
            // 布尔：钩子签名 (Object, Z)Z
            new FieldRule("dead", "f_20890_", "Z",
                    "shouldBlockFieldBool", "(Ljava/lang/Object;Z)Z"),
            // 整型：钩子签名 (Object, I)Z
            new FieldRule("deathTime", "f_20919_", "I",
                    "shouldBlockFieldInt", "(Ljava/lang/Object;I)Z"),
            new FieldRule("hurtTime", "f_20916_", "I",
                    "shouldBlockFieldInt", "(Ljava/lang/Object;I)Z"),
            new FieldRule("hurtDuration", "f_20917_", "I",
                    "shouldBlockFieldInt", "(Ljava/lang/Object;I)Z"),
    };

    // ================================================================= 方法规则

    /** 可信读数的种类：决定 {@code 受保护} 分支压入什么。 */
    private static final int KIND_HEALTH_F = 0;   // ()F  → max(1, 上限)
    private static final int KIND_FALSE_Z = 1;    // ()Z  → false
    private static final int KIND_TRUE_Z = 2;     // ()Z  → true
    private static final int KIND_NULL_OBJ = 3;   // ()L...; → null

    /** 方法规则：name / SRG name(s) / 描述符 / 可信读数种类 / 用哪套判定。 */
    private static final class CallRule {
        final String name;
        final String[] srgNames;
        final String desc;
        final int kind;
        /** true = 生命期判定（isAlive/isRemoved/getRemovalReason），false = 血量读数判定。 */
        final boolean lifecycle;

        CallRule(String name, String[] srgNames, String desc, int kind, boolean lifecycle) {
            this.name = name;
            this.srgNames = srgNames;
            this.desc = desc;
            this.kind = kind;
            this.lifecycle = lifecycle;
        }

        boolean matches(MethodInsnNode m) {
            int op = m.getOpcode();
            if (op != Opcodes.INVOKEVIRTUAL && op != Opcodes.INVOKEINTERFACE) {
                return false;
            }
            if (!desc.equals(m.desc)) {
                return false;
            }
            if (name.equals(m.name)) {
                return true;
            }
            for (String s : srgNames) {
                if (s.equals(m.name)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final CallRule[] CALL_RULES = {
            new CallRule("getHealth", new String[]{"m_21223_"},
                    "()F", KIND_HEALTH_F, false),
            new CallRule("isDeadOrDying", new String[]{"m_21224_"},
                    "()Z", KIND_FALSE_Z, false),
            new CallRule("isAlive", new String[]{"m_6084_"},
                    "()Z", KIND_TRUE_Z, true),
            new CallRule("isRemoved", new String[]{"m_213877_", "m_240725_"},
                    "()Z", KIND_FALSE_Z, true),
            new CallRule("getRemovalReason", new String[]{"m_146911_"},
                    "Lnet/minecraft/world/entity/Entity$RemovalReason;", KIND_NULL_OBJ, true),
    };

    private WardAccessGuard() {
    }

    /** 处理一个类；返回 true = 有方法被修改。 */
    public static boolean transform(ClassNode classNode) {
        if (classNode == null || classNode.name == null) {
            return false;
        }
        // 跳过接口与注解（没有方法体）
        if ((classNode.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ANNOTATION)) != 0) {
            return false;
        }
        // 桥接包自身不插桩：守卫实现里若调用这些方法会形成递归
        // （递归由 WardByteHooks 内的重入闸兜底，这里直接从源头避免）
        if (classNode.name.startsWith(BRIDGE_PREFIX)) {
            return false;
        }
        // 字段写入：本模组自身放行——我们的修复路径要能正常写这些字段
        boolean fieldWrap = !classNode.name.startsWith(OWN_PREFIX);
        boolean changed = false;
        for (MethodNode method : classNode.methods) {
            if (method.instructions == null || method.instructions.size() == 0) {
                continue;
            }
            try {
                changed |= instrument(method, fieldWrap);
            } catch (Throwable t) {
                LaunchLog.error("avaritia access guard failed on "
                        + classNode.name + "." + method.name, t);
            }
        }
        return changed;
    }

    private static boolean instrument(MethodNode method, boolean fieldWrap) {
        boolean changed = false;
        boolean callsDone = alreadyHooked(method, true);
        boolean fieldsDone = alreadyHooked(method, false);
        // 先收集再改链（改链会让遍历失效）
        java.util.List<MethodInsnNode> calls = new java.util.ArrayList<>();
        java.util.List<FieldInsnNode> fields = new java.util.ArrayList<>();
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!callsDone && insn instanceof MethodInsnNode call && ruleOfCall(call) != null) {
                calls.add(call);
            } else if (!fieldsDone && fieldWrap && insn instanceof FieldInsnNode field
                    && field.getOpcode() == Opcodes.PUTFIELD && ruleOfField(field) != null) {
                fields.add(field);
            }
        }
        for (MethodInsnNode call : calls) {
            wrapCall(method, call, ruleOfCall(call));
            changed = true;
        }
        for (FieldInsnNode field : fields) {
            wrapPutField(method, field, ruleOfField(field));
            changed = true;
        }
        return changed;
    }

    private static FieldRule ruleOfField(FieldInsnNode field) {
        for (FieldRule rule : FIELD_RULES) {
            if (rule.matches(field)) {
                return rule;
            }
        }
        return null;
    }

    private static CallRule ruleOfCall(MethodInsnNode call) {
        for (CallRule rule : CALL_RULES) {
            if (rule.matches(call)) {
                return rule;
            }
        }
        return null;
    }

    /**
     * 本方法是否已经插过某一类守卫（幂等）。
     *
     * <p>调用点钩子名以 {@code shouldGate}/{@code force} 开头，字段钩子名以
     * {@code shouldBlock} 开头，两类互不干扰。</p>
     */
    private static boolean alreadyHooked(MethodNode method, boolean forCall) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode m && HOOKS.equals(m.owner)) {
                if (forCall && (m.name.startsWith("shouldGate") || m.name.startsWith("force"))) {
                    return true;
                }
                if (!forCall && m.name.startsWith("shouldBlock")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 字段写入：在 PUTFIELD 前插入「条件跳过」。原始 PUTFIELD 保持原位不动。
     *
     * <p>栈形态（进入 PUTFIELD 时）：{@code (ref, value)}。插入：</p>
     * <pre>
     * DUP2                       (ref, value, ref, value)
     * INVOKESTATIC hook(...)Z    (ref, value, Z)
     * IFEQ original              (ref, value)
     * POP2                       ()
     * GOTO done
     * original: &lt;原 PUTFIELD&gt;
     * done:
     * </pre>
     */
    private static void wrapPutField(MethodNode method, FieldInsnNode field, FieldRule rule) {
        LabelNode original = new LabelNode();
        LabelNode done = new LabelNode();
        InsnList hook = new InsnList();
        hook.add(new InsnNode(Opcodes.DUP2));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, rule.hook, rule.hookDesc, false));
        hook.add(new JumpInsnNode(Opcodes.IFEQ, original));
        hook.add(new InsnNode(Opcodes.POP2));
        hook.add(new JumpInsnNode(Opcodes.GOTO, done));
        hook.add(original);
        method.instructions.insertBefore(field, hook);
        InsnList tail = new InsnList();
        tail.add(done);
        method.instructions.insert(field, tail);
        method.maxStack = Math.max(method.maxStack, 2);
    }

    /**
     * 方法调用点：在 {@code INVOKEVIRTUAL} 前插入「条件短路」。原始调用保持原位不动。
     *
     * <p>栈形态（进入调用时）：{@code (recv)}。插入：</p>
     * <pre>
     * DUP                        (recv, recv)
     * INVOKESTATIC shouldGate...(Object)Z   (recv, Z)
     * IFEQ keep                  (recv)
     * &lt;可信读数&gt;                 (result)      ;; 受保护：直接产出
     * GOTO done
     * keep: &lt;原 INVOKEVIRTUAL&gt;   (result)      ;; 未受保护：照常调用
     * done:
     * </pre>
     */
    private static void wrapCall(MethodNode method, MethodInsnNode inv, CallRule rule) {
        LabelNode keep = new LabelNode();
        LabelNode done = new LabelNode();
        InsnList pre = new InsnList();
        pre.add(new InsnNode(Opcodes.DUP));
        pre.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS,
                rule.lifecycle ? "shouldGateLifecycle" : "shouldGateHealth",
                "(Ljava/lang/Object;)Z", false));
        pre.add(new JumpInsnNode(Opcodes.IFEQ, keep));
        switch (rule.kind) {
            case KIND_HEALTH_F -> pre.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, HOOKS, "forceHealth", "(Ljava/lang/Object;)F", false));
            case KIND_TRUE_Z -> {
                pre.add(new InsnNode(Opcodes.POP));
                pre.add(new InsnNode(Opcodes.ICONST_1));
            }
            case KIND_NULL_OBJ -> {
                pre.add(new InsnNode(Opcodes.POP));
                pre.add(new InsnNode(Opcodes.ACONST_NULL));
            }
            default -> {
                pre.add(new InsnNode(Opcodes.POP));
                pre.add(new InsnNode(Opcodes.ICONST_0));
            }
        }
        pre.add(new JumpInsnNode(Opcodes.GOTO, done));
        pre.add(keep);
        method.instructions.insertBefore(inv, pre);
        InsnList tail = new InsnList();
        tail.add(done);
        method.instructions.insert(inv, tail);
        method.maxStack = Math.max(method.maxStack, 2);
    }
}
