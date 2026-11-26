package committee.nova.mods.avaritia.ward;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Bounded, read-only discovery of external remaining-health stores.
 *
 * <p>Reads class resources only; never invokes a discovered method nor initializes
 * a holder. A store qualifies only if its values are read on a health/death reader
 * path (getHealth / isAlive / isDeadOrDying). A second numeric map qualifies as a
 * rollback mirror only when a lifecycle path both compares floats and mutates a map
 * reachable from the same reader. No third-party class, method or field name is
 * used as a predicate.</p>
 */
public final class ExternalHealthPlan {
    public static final int MAX_SLOTS = 16;
    private static final int MAX_METHODS = 128;
    private static final int MAX_DEPTH = 10;
    private static final int MAX_GRAPH_NODES = 64;
    private static final Set<String> READERS = Set.of("getHealth", "m_21223_", "isAlive", "m_6084_",
            "isDeadOrDying", "m_21224_");
    private static final Set<String> LIFECYCLE = Set.of("tick", "m_8119_", "setHealth", "m_21153_",
            "hurt", "m_6469_", "aiStep", "m_8107_");
    private static final Set<String> MAP_GETTERS = Set.of("get", "getOrDefault", "containsKey");
    private static final Set<String> MAP_MUTATORS = Set.of("put", "putIfAbsent", "replace",
            "replaceAll", "compute", "computeIfAbsent", "computeIfPresent", "merge", "remove");

    private static final ClassValue<ExternalHealthPlan> CACHE = new ClassValue<>() {
        @Override protected ExternalHealthPlan computeValue(Class<?> type) {
            try { return discover(type); }
            catch (Exception | LinkageError e) { return empty(); }
        }
    };

    /** Pure bytecode description, also usable by offline regression tests. */
    public record Slot(String owner, String name, String descriptor, boolean primary) { }

    private record MethodRef(String owner, String name, String desc) { }
    private record FieldRef(String owner, String name, String desc) { }
    private record Cell(Slot slot, Map<?, ?> map, Object key, Number original) { }

    private final ClassLoader loader;
    private final List<Slot> slots;
    private final String fingerprint;

    private ExternalHealthPlan(ClassLoader loader, List<Slot> slots) {
        this.loader = loader;
        this.slots = List.copyOf(slots);
        this.fingerprint = digest(this.slots.toString());
    }

    public static ExternalHealthPlan of(Class<?> type) { return CACHE.get(type); }
    public List<Slot> slots() { return slots; }
    public String fingerprint() { return fingerprint; }
    public boolean isEmpty() { return slots.isEmpty(); }
    private static ExternalHealthPlan empty() { return new ExternalHealthPlan(null, List.of()); }

    private static boolean excluded(String owner) {
        return owner.startsWith("java/") || owner.startsWith("javax/") || owner.startsWith("jdk/")
                || owner.startsWith("sun/") || owner.startsWith("net/minecraft/")
                || owner.startsWith("net/minecraftforge/") || owner.startsWith("com/mojang/")
                || owner.startsWith("cpw/mods/") || owner.startsWith("org/objectweb/")
                || owner.startsWith("org/spongepowered/") || owner.startsWith("org/jetbrains/")
                || owner.startsWith("committee/nova/mods/avaritia/");
    }

    private static ExternalHealthPlan discover(Class<?> type) {
        Graph g = new Graph(type);
        Set<String> hierarchy = new LinkedHashSet<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            String owner = c.getName().replace('.', '/');
            if (!excluded(owner)) hierarchy.add(owner);
        }
        Set<FieldRef> primary = new LinkedHashSet<>();
        for (String owner : hierarchy) {
            ClassNode node = g.node(owner);
            if (node == null) continue;
            for (MethodNode method : node.methods) {
                if (!READERS.contains(method.name)) continue;
                if (!method.desc.equals("()F") && !method.desc.equals("()Z")) continue;
                primary.addAll(g.readMaps(new MethodRef(owner, method.name, method.desc), new HashSet<>(), 0));
            }
        }
        if (primary.isEmpty() || primary.size() > MAX_SLOTS) return empty();

        Set<FieldRef> mirrors = new LinkedHashSet<>();
        Set<MethodRef> visited = new HashSet<>();
        for (String owner : hierarchy) {
            ClassNode node = g.node(owner);
            if (node == null) continue;
            for (MethodNode method : node.methods) {
                if (LIFECYCLE.contains(method.name)) {
                    g.mirrors(new MethodRef(owner, method.name, method.desc), primary, mirrors, visited, 0);
                }
            }
        }
        mirrors.removeAll(primary);
        List<Slot> result = new ArrayList<>();
        for (FieldRef f : primary) result.add(new Slot(f.owner, f.name, f.desc, true));
        for (FieldRef f : mirrors) result.add(new Slot(f.owner, f.name, f.desc, false));
        if (result.size() > MAX_SLOTS) return empty();
        result.sort(Comparator.comparing(s -> s.owner() + "." + s.name() + ":" + s.descriptor()));
        return new ExternalHealthPlan(type.getClassLoader(), result);
    }

    private static final class Graph {
        final ClassLoader loader;
        final String origin;
        final Map<String, ClassNode> nodes = new HashMap<>();
        int methods;
        Graph(Class<?> root) {
            this.loader = root.getClassLoader();
            this.origin = codeSource(root);
        }

        private static String codeSource(Class<?> type) {
            try {
                var source = type.getProtectionDomain().getCodeSource();
                return source == null || source.getLocation() == null ? null
                        : source.getLocation().toURI().toString();
            } catch (Exception | LinkageError ignored) { return null; }
        }

        /** Same mod file only: a helper in another jar is not assumed to hold this target's health. */
        boolean sameOrigin(String owner) {
            if (excluded(owner) || owner.startsWith("[")) return false;
            try {
                Class<?> type = Class.forName(owner.replace('/', '.'), false, loader);
                return origin != null && origin.equals(codeSource(type));
            } catch (Exception | LinkageError ignored) { return false; }
        }

        ClassNode node(String owner) {
            if (nodes.containsKey(owner)) return nodes.get(owner);
            if (!sameOrigin(owner) || nodes.size() >= MAX_GRAPH_NODES) return null;
            ClassNode result = null;
            try {
                Class<?> type = Class.forName(owner.replace('/', '.'), false, loader);
                byte[] bytes = ReflectAccess.classBytes(type);
                if (bytes != null) {
                    result = new ClassNode();
                    new ClassReader(bytes).accept(result, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                }
            } catch (Exception | LinkageError ignored) { }
            nodes.put(owner, result);
            return result;
        }

        MethodNode method(MethodRef ref) {
            ClassNode n = node(ref.owner);
            if (n == null) return null;
            for (MethodNode m : n.methods) {
                if (m.name.equals(ref.name) && m.desc.equals(ref.desc)) return m;
            }
            return null;
        }

        /** Static map whose values are floats/doubles; integer and UUID tables are rejected. */
        boolean numericMap(FieldRef ref) {
            ClassNode n = node(ref.owner);
            if (n == null) return false;
            for (FieldNode f : n.fields) {
                if (!f.name.equals(ref.name) || !f.desc.equals(ref.desc)) continue;
                if ((f.access & Opcodes.ACC_STATIC) == 0) return false;
                if (f.signature == null) return false;
                if (!f.signature.endsWith("Ljava/lang/Float;>;") && !f.signature.endsWith("Ljava/lang/Double;>;"))
                    return false;
                try {
                    Class<?> ft = Class.forName(Type.getType(f.desc).getClassName(), false, loader);
                    return Map.class.isAssignableFrom(ft);
                } catch (Exception | LinkageError e) { return false; }
            }
            return false;
        }

        /**
         * Maps read on a value-producing call path. Void calls are not followed, so
         * side effects (sounds, particle tables, timers) do not qualify a store.
         */
        Set<FieldRef> readMaps(MethodRef ref, Set<MethodRef> seen, int depth) {
            Set<FieldRef> out = new LinkedHashSet<>();
            if (depth > MAX_DEPTH || !seen.add(ref) || seen.size() > MAX_METHODS) return out;
            MethodNode m = method(ref);
            if (m == null) return out;
            for (AbstractInsnNode insn : m.instructions) {
                if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC) {
                    FieldRef candidate = new FieldRef(field.owner, field.name, field.desc);
                    if (numericMap(candidate)) out.add(candidate);
                } else if (insn instanceof MethodInsnNode call) {
                    if (Type.getReturnType(call.desc).getSort() != Type.VOID
                            && !call.name.startsWith("<") && sameOrigin(call.owner)) {
                        out.addAll(readMaps(new MethodRef(call.owner, call.name, call.desc), seen, depth + 1));
                    }
                } else if (insn instanceof InvokeDynamicInsnNode dynamic) {
                    for (Object arg : dynamic.bsmArgs) {
                        if (arg instanceof Handle h && sameOrigin(h.getOwner())
                                && Type.getReturnType(h.getDesc()).getSort() != Type.VOID) {
                            out.addAll(readMaps(new MethodRef(h.getOwner(), h.getName(), h.getDesc()), seen, depth + 1));
                        }
                    }
                }
            }
            return out;
        }

        private record Facts(Set<FieldRef> maps, boolean comparesFloats, boolean mutatesMap) { }

        /**
         * A mirror is only accepted when one lifecycle path can (a) reach the reader's
         * store, (b) compare floats and (c) mutate a float-valued map. That is the
         * structure of "compare with a saved snapshot, then restore it".
         */
        void mirrors(MethodRef ref, Set<FieldRef> primary, Set<FieldRef> result,
                     Set<MethodRef> visited, int depth) {
            Facts facts = facts(ref, new HashSet<>(), depth);
            if (!facts.comparesFloats || !facts.mutatesMap || !facts.maps.containsAll(primary)) return;
            for (FieldRef field : facts.maps) {
                if (!primary.contains(field) && numericMap(field)) result.add(field);
            }
        }

        private Facts facts(MethodRef ref, Set<MethodRef> seen, int depth) {
            Set<FieldRef> maps = new LinkedHashSet<>();
            boolean compares = false;
            boolean mutates = false;
            if (depth > MAX_DEPTH || !seen.add(ref) || seen.size() > MAX_METHODS || ++methods > MAX_METHODS)
                return new Facts(maps, false, false);
            MethodNode m = method(ref);
            if (m == null) return new Facts(maps, false, false);
            for (AbstractInsnNode insn : m.instructions) {
                int op = insn.getOpcode();
                if (op == Opcodes.FCMPL || op == Opcodes.FCMPG || op == Opcodes.DCMPL || op == Opcodes.DCMPG)
                    compares = true;
                if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC) {
                    FieldRef candidate = new FieldRef(field.owner, field.name, field.desc);
                    if (numericMap(candidate)) maps.add(candidate);
                } else if (insn instanceof MethodInsnNode call) {
                    if (isMapMutation(call)) mutates = true;
                    if (!call.name.startsWith("<") && sameOrigin(call.owner)) {
                        Facts nested = facts(new MethodRef(call.owner, call.name, call.desc), seen, depth + 1);
                        maps.addAll(nested.maps);
                        compares |= nested.comparesFloats;
                        mutates |= nested.mutatesMap;
                    }
                } else if (insn instanceof InvokeDynamicInsnNode dynamic) {
                    for (Object arg : dynamic.bsmArgs) {
                        if (arg instanceof Handle h && sameOrigin(h.getOwner())) {
                            Facts nested = facts(new MethodRef(h.getOwner(), h.getName(), h.getDesc()), seen, depth + 1);
                            maps.addAll(nested.maps);
                            compares |= nested.comparesFloats;
                            mutates |= nested.mutatesMap;
                        }
                    }
                }
            }
            return new Facts(maps, compares, mutates);
        }

        private boolean isMapMutation(MethodInsnNode call) {
            return MAP_MUTATORS.contains(call.name) && call.desc.startsWith("(Ljava/lang/Object;");
        }
    }

    /** Captures every required slot without executing any target setter. Null = not available. */
    public Snapshot capture(Object entity) {
        return capture(entity, true);
    }

    private Snapshot capture(Object entity, boolean requireConsistentMirrors) {
        if (isEmpty() || entity == null) return null;
        List<Cell> cells = new ArrayList<>();
        Set<Map<?, ?>> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Number> primaryValues = new ArrayList<>();
        boolean positive = false;
        for (Slot slot : slots) {
            Map<?, ?> map = resolve(slot);
            if (map == null) return null;
            Number value = identityValue(map, entity);
            if (!(value instanceof Float || value instanceof Double) || !Double.isFinite(value.doubleValue())
                    || value.doubleValue() < 0) return null;
            if (slot.primary()) {
                primaryValues.add(value);
                positive |= value.doubleValue() > 0;
            }
            // Multiple aliases must not cause duplicate writes; synchronization still uses all slots.
            if (seen.add(map)) cells.add(new Cell(slot, map, entity, value));
        }
        if (primaryValues.isEmpty()) return null;
        Number canonical = primaryValues.get(0);
        for (Number value : primaryValues) if (!Objects.equals(value, canonical)) return null;
        // A snapshot store is only part of this atomic plan if it agrees with the
        // authoritative reader before our write. Stale/unrelated maps fail closed.
        if (requireConsistentMirrors) {
            for (Cell cell : cells) {
                if (!cell.slot.primary() && !Objects.equals(cell.original, canonical)) return null;
            }
        }
        return new Snapshot(this, cells, positive);
    }

    private Map<?, ?> resolve(Slot slot) {
        try {
            Class<?> owner = Class.forName(slot.owner().replace('/', '.'), false, loader);
            Field f = owner.getDeclaredField(slot.name());
            if (!Modifier.isStatic(f.getModifiers()) || !Map.class.isAssignableFrom(f.getType())) return null;
            Object raw = ReflectAccess.readStaticQuietly(f);
            return raw instanceof Map<?, ?> map ? map : null;
        } catch (Exception | LinkageError e) { return null; }
    }

    private static Number identityValue(Map<?, ?> map, Object key) {
        try {
            synchronized (map) {
                for (Map.Entry<?, ?> e : map.entrySet()) {
                    if (e.getKey() == key) return e.getValue() instanceof Number n ? n : null;
                }
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean write(Cell c, Number expected, Number target) {
        try {
            synchronized (c.map) {
                for (Map.Entry e : c.map.entrySet()) {
                    if (e.getKey() != c.key) continue;
                    if (!Objects.equals(e.getValue(), expected)) return false;
                    // Do not trust setValue's return value: some entries are detached views.
                    e.setValue(target);
                    return Objects.equals(identityValue(c.map, c.key), target);
                }
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private static Number zero(Number value) {
        // Avoid ternary numeric promotion unboxing Float and returning Double.
        if (value instanceof Double) return Double.valueOf(0);
        return Float.valueOf(0);
    }

    public static final class Snapshot {
        private final ExternalHealthPlan plan;
        private final List<Cell> cells;
        private final boolean positive;
        private final Set<Cell> changed = Collections.newSetFromMap(new IdentityHashMap<>());

        private Snapshot(ExternalHealthPlan plan, List<Cell> cells, boolean positive) {
            this.plan = plan;
            this.cells = cells;
            this.positive = positive;
        }

        public boolean hadHealth() { return positive; }
        public int size() { return cells.size(); }

        /** Mirrors first, primaries last; no entity getters run between these writes. */
        public boolean drain() {
            List<Cell> order = new ArrayList<>(cells);
            order.sort(Comparator.comparing(c -> c.slot.primary()));
            for (Cell c : order) {
                Number target = zero(c.original);
                if (Objects.equals(c.original, target)) continue;
                // Record before writing: a setter may mutate and then throw.
                changed.add(c);
                if (!write(c, c.original, target)) {
                    restore();
                    return false;
                }
            }
            if (!isZero()) { restore(); return false; }
            return true;
        }

        public boolean isZero() {
            for (Cell c : cells) {
                if (plan.resolve(c.slot) != c.map) return false;
                if (!Objects.equals(identityValue(c.map, c.key), zero(c.original))) return false;
            }
            return true;
        }

        /** Compare-before-restore: never overwrite a revival/event handler's new value. */
        public boolean restore() {
            boolean ok = true;
            for (Cell c : changed) {
                Number now = identityValue(c.map, c.key);
                if (Objects.equals(now, c.original)) continue;
                if (!Objects.equals(now, zero(c.original)) || !write(c, now, c.original)) ok = false;
            }
            return ok;
        }

        public double[] values() {
            if (cells.isEmpty()) return null;
            Object key = cells.get(0).key;
            double[] out = new double[plan.slots.size()];
            for (int i = 0; i < out.length; i++) {
                Number value = identityValue(plan.resolve(plan.slots.get(i)), key);
                if (value == null || !Double.isFinite(value.doubleValue())) return null;
                out[i] = value.doubleValue();
            }
            return out;
        }
    }

    /** Client only: apply locally discovered slots, never server-supplied reflective names. */
    public boolean applyValues(Object entity, String fingerprint, double[] values) {
        if (!this.fingerprint.equals(fingerprint) || values.length != slots.size()) return false;
        Snapshot snapshot = capture(entity, false);
        if (snapshot == null) return false;
        for (double v : values) if (!Double.isFinite(v) || v < 0 || v > Float.MAX_VALUE) return false;
        List<Cell> written = new ArrayList<>();
        Map<Cell, Number> targets = new IdentityHashMap<>();
        for (Cell c : snapshot.cells) {
            int index = slots.indexOf(c.slot);
            if (index < 0) return false;
            double v = values[index];
            Number target = c.original instanceof Double ? Double.valueOf(v) : Float.valueOf((float) v);
            written.add(c);
            targets.put(c, target);
            if (!write(c, c.original, target)) {
                for (Cell previous : written) write(previous, targets.get(previous), previous.original);
                return false;
            }
        }
        return true;
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
