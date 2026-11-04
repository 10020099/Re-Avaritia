package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Complete entity-erasure defense port. No adaptation progression; only the fully protected result.
 *
 * <p>Four independent layers: public removal APIs, immediate state repair, persistent entity storage,
 * and the tick list. It preserves pre-attack armor/health snapshots and distinguishes TLM's legitimate
 * storage operation from attacks. It never re-adds an entity after removal; storage is blocked before that.</p>
 */
public final class ErasureWard {

    private static final long MEMORY_TICKS = 100L;
    private static final double ERASE_COORD_LIMIT = 3000.0D;
    private static final Map<UUID, Snapshot> TRACKED = new ConcurrentHashMap<>();

    /** 诊断开关：{@code -Davaritia.ward.diag=true}。 */
    private static final boolean DIAG = Boolean.getBoolean("avaritia.ward.diag");

    /** 诊断日志节流：UUID → 上次打印的 tick。 */
    private static final Map<UUID, Long> DIAG_LAST = new ConcurrentHashMap<>();
    private static final Field DEAD = findField(LivingEntity.class, boolean.class, "dead", "f_20890_");
    private static final Field REMOVAL_REASON = findField(Entity.class, Entity.RemovalReason.class,
            "removalReason", "f_146795_");

    private ErasureWard() {
    }

    private static final class Snapshot {
        final LivingEntity entity;
        final ItemStack[] armor = new ItemStack[4];
        double x, y, z;
        float yRot, xRot, health;
        long wearerUntil;
        long activeUntil;
        boolean erasureSeen;
        long lastLogTick = Long.MIN_VALUE;

        Snapshot(LivingEntity entity) {
            this.entity = entity;
            capture(entity);
        }

        void capture(LivingEntity living) {
            Vec3 pos = living.position();
            if (!isErasurePosition(pos)) {
                x = pos.x;
                y = pos.y;
                z = pos.z;
                yRot = living.getYRot();
                xRot = living.getXRot();
            }
            if (living.getHealth() > 0.0F) {
                health = living.getHealth();
            }
            if (eligibleNow(living)) {
                wearerUntil = living.level().getGameTime() + MEMORY_TICKS;
            }
            for (int i = 0; i < 4; i++) {
                ItemStack stack = MaidCompat.isMaid(living)
                        ? MaidCompat.armorStack(living, i)
                        : living.getItemBySlot(slotForArmorIndex(i));
                if (!stack.isEmpty()) {
                    armor[i] = stack.copy();
                }
            }
        }
    }

    private static EquipmentSlot slotForArmorIndex(int index) {
        // TLM armor capability order mirrors EquipmentSlot.values() filtered by Type.ARMOR:
        // FEET, LEGS, CHEST, HEAD. Keep the saved-stack index aligned with that order.
        return switch (index) {
            case 0 -> EquipmentSlot.HEAD;
            case 1 -> EquipmentSlot.CHEST;
            case 2 -> EquipmentSlot.LEGS;
            default -> EquipmentSlot.FEET;
        };
    }

    private static ItemStack armorAt(LivingEntity entity, int index) {
        if (MaidCompat.isMaid(entity)) {
            return MaidCompat.armorStack(entity, index);
        }
        return entity.getItemBySlot(slotForArmorIndex(index));
    }

    private static boolean eligibleNow(LivingEntity entity) {
        return InfinityWard.hasFullSet(entity);
    }

    public static boolean recordWearerIfEligible(LivingEntity entity) {
        if (!InfinityWard.ERASURE_WARD || entity == null || !eligibleNow(entity)) {
            return false;
        }
        Snapshot snapshot = snapshotFor(entity, true);
        if (snapshot == null) {
            return false;
        }
        snapshot.wearerUntil = entity.level().getGameTime() + MEMORY_TICKS;
        return true;
    }

    private static Snapshot snapshotFor(LivingEntity entity, boolean create) {
        Snapshot existing = TRACKED.get(entity.getUUID());
        if (existing != null) {
            if (eligibleNow(entity)) {
                existing.wearerUntil = entity.level().getGameTime() + MEMORY_TICKS;
                if (!isActive(existing, entity.level().getGameTime())) {
                    existing.capture(entity);
                }
            }
            return existing;
        }
        if (!create || !eligibleNow(entity)) {
            return null;
        }
        Snapshot fresh = new Snapshot(entity);
        Snapshot raced = TRACKED.putIfAbsent(entity.getUUID(), fresh);
        return raced == null ? fresh : raced;
    }

    /** Still protected briefly after an attack strips/removes the four pieces. */
    private static boolean recentlyWearing(LivingEntity entity) {
        Snapshot snapshot = TRACKED.get(entity.getUUID());
        return snapshot != null && entity.level().getGameTime() <= snapshot.wearerUntil;
    }

    /** Capture baseline while the four Re armor pieces are still equipped. */
    public static void observe(LivingEntity entity) {
        if (!InfinityWard.ERASURE_WARD || entity == null) {
            return;
        }
        if (!eligibleNow(entity)) {
            return;
        }
        Snapshot snapshot = snapshotFor(entity, true);
        if (snapshot != null && !isActive(snapshot, entity.level().getGameTime())) {
            snapshot.capture(entity);
        }
    }

    /** Target-specific attack gate (More/Buer) to stop the sequence before it starts. */
    public static boolean shouldBlockAttack(LivingEntity entity, String source) {
        if (!InfinityWard.ERASURE_WARD || entity == null || !isProtectedForAttack(entity)) {
            return false;
        }
        Snapshot snapshot = snapshotFor(entity, true);
        if (snapshot == null) {
            return false;
        }
        markErasure(entity, snapshot, source);
        return true;
    }

    /**
     * Gate for Entity.remove/setRemoved/discard. Client-side destructive calls are blocked too because
     * More/Buer run portions of their item attack callbacks on both logical sides. Server-originated
     * removal packets are handled by the client's vanilla packet path and do not call these item stacks.
     */
    public static boolean shouldWardRemoval(Entity entity, Entity.RemovalReason reason, String source) {
        if (!InfinityWard.ERASURE_WARD || !(entity instanceof LivingEntity living)) {
            return false;
        }
        // 诊断：把「谁在移除受保护实体」的调用栈打出来。
        // 这是定位死亡源头的唯一可靠方式 —— 不再靠猜。
        if (DIAG && entity instanceof net.minecraft.world.entity.player.Player) {
            Long last = DIAG_LAST.get(entity.getUUID());
            long now = entity.level() == null ? 0L : entity.level().getGameTime();
            if (last == null || now - last >= 40L) {
                DIAG_LAST.put(entity.getUUID(), now);
                StringBuilder sb = new StringBuilder("[移除溯源] reason=").append(reason)
                        .append(" hp=").append(living.getHealth())
                        .append(" max=").append(living.getMaxHealth())
                        .append(" deathTime=").append(living.deathTime)
                        .append(" dead=").append(living.dead)
                        .append("\n  调用栈:");
                StackTraceElement[] st = Thread.currentThread().getStackTrace();
                for (int i = 0; i < Math.min(st.length, 26); i++) {
                    String cn = st[i].getClassName();
                    if (cn.startsWith("java.lang.Thread") || cn.startsWith("committee.nova.mods.avaritia.ward.ErasureWard")) {
                        continue;
                    }
                    sb.append("\n    ").append(cn).append('.').append(st[i].getMethodName())
                            .append(':').append(st[i].getLineNumber());
                }
                Const.LOGGER.debug(sb.toString());
            }
        }
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) {
            return false;
        }
        if (!isProtectedForRemoval(living)) {
            return false;
        }
        Snapshot snapshot = TRACKED.get(living.getUUID());
        if (snapshot == null && eligibleNow(living)) {
            snapshot = snapshotFor(living, true);
        }
        if (snapshot == null) {
            return false;
        }
        if (reason == Entity.RemovalReason.DISCARDED && isCallerFromTlm()) {
            TRACKED.remove(living.getUUID(), snapshot);
            return false;
        }
        // Only active direct client weapon callbacks are blocked. Server packet reconciliation may arrive
        // in the same tick as the local callback, so give it a short grace after a client-side mark.
        if (living.level().isClientSide()) {
            long now = living.level().getGameTime();
            if (now > snapshot.activeUntil || !snapshot.erasureSeen) {
                return false; // server-side clear was not observed, or its memory window expired
            }
            if (!isClientWeaponCall()) {
                return false; // allow the server's vanilla entity-removal packet to reconcile the client
            }
            return true;
        }
        markErasure(living, snapshot, source);
        return true;
    }

    /** PersistentEntitySectionManager callback gate; caller passes its realEntity shadow. */
    public static boolean shouldWardStorageRemoval(Entity entity, Entity.RemovalReason reason) {
        return shouldWardRemoval(entity, reason, "entity-manager.onRemove");
    }

    /** Buer invokes getTarget before it creates the destructive packet/removal sequence. */
    public static boolean shouldBlockBuerRemoval(Entity entity) {
        return entity instanceof LivingEntity living
                && shouldBlockAttack(living, "buer.forceRemove");
    }

    /** EntityTickList has no removal reason; only stop a confirmed attack erasure. */
    public static boolean shouldWardTickListRemoval(Entity entity) {
        if (!(entity instanceof LivingEntity living) || !InfinityWard.ERASURE_WARD) {
            return false;
        }
        Snapshot snapshot = TRACKED.get(living.getUUID());
        return snapshot != null && isActive(snapshot, living.level().getGameTime());
    }

    private static void markErasure(LivingEntity entity, Snapshot snapshot, String source) {
        long now = entity.level().getGameTime();
        snapshot.erasureSeen = true;
        snapshot.activeUntil = Math.max(snapshot.activeUntil, now + MEMORY_TICKS);
        repairImmediately(entity, snapshot, source);
    }

    /** Immediate repair during the attack call, before More proceeds to position/invisibility writes. */
    private static void repairImmediately(LivingEntity entity, Snapshot snapshot, String source) {
        try {
            clearRemovalReason(entity);
            clearDead(entity);
            entity.deathTime = 0;
            if (entity.getPose() == Pose.DYING) {
                entity.setPose(Pose.STANDING);
            }
            if (entity.isInvisible()) {
                entity.setInvisible(false);
            }
            restoreArmor(entity, snapshot);
            restoreErasurePosition(entity, snapshot);
            float targetHealth = Math.max(1.0F, Math.min(
                    snapshot.health > 0.0F ? snapshot.health : entity.getMaxHealth(),
                    Math.max(entity.getMaxHealth(), 1.0F)));
            if (entity.getHealth() < targetHealth) {
                entity.setHealth(targetHealth);
            }
            if (snapshot.lastLogTick != entity.level().getGameTime()) {
                Const.LOGGER.debug("[avaritia-erasure] blocked {} for {} (maid={}, hp={}, reason={})",
                        source, entity.getName().getString(), MaidCompat.isMaid(entity), entity.getHealth(), removalReason(entity));
                snapshot.lastLogTick = entity.level().getGameTime();
            }
        } catch (Throwable ignored) {
            // Never propagate into an attacker's stack.
        }
    }

    private static void restoreArmor(LivingEntity entity, Snapshot snapshot) {
        for (int i = 0; i < 4; i++) {
            ItemStack saved = snapshot.armor[i];
            if (saved == null || saved.isEmpty()) {
                continue;
            }
            EquipmentSlot slot = slotForArmorIndex(i);
            if (armorAt(entity, i).isEmpty()) {
                ItemStack restored = saved.copy();
                if (MaidCompat.isMaid(entity)) {
                    MaidCompat.setArmorStack(entity, i, restored);
                } else {
                    entity.setItemSlot(slot, restored);
                }
            }
        }
    }

    private static void restoreErasurePosition(LivingEntity entity, Snapshot snapshot) {
        Vec3 current = entity.position();
        if (isErasurePosition(current) && !isErasurePosition(new Vec3(snapshot.x, snapshot.y, snapshot.z))) {
            entity.moveTo(snapshot.x, snapshot.y, snapshot.z, snapshot.yRot, snapshot.xRot);
        }
    }

    private static boolean isErasurePosition(Vec3 pos) {
        return Math.abs(pos.x) > ERASE_COORD_LIMIT || Math.abs(pos.y) > ERASE_COORD_LIMIT
                || Math.abs(pos.z) > ERASE_COORD_LIMIT;
    }

    /** Per-entity tick path. Global server sweep below handles targets removed from ticking. */
    public static boolean maintain(LivingEntity entity) {
        if (!InfinityWard.ERASURE_WARD || entity == null || entity.level().isClientSide()) {
            return false;
        }
        Snapshot snapshot = TRACKED.get(entity.getUUID());
        if (snapshot == null) {
            if (!eligibleNow(entity)) {
                return false;
            }
            snapshot = snapshotFor(entity, true);
            if (snapshot == null) {
                return false;
            }
        }
        long now = entity.level().getGameTime();
        if (!snapshot.erasureSeen || !isActive(snapshot, now)) {
            if (eligibleNow(entity)) {
                snapshot.capture(entity);
            } else if (now > snapshot.activeUntil) {
                TRACKED.remove(entity.getUUID(), snapshot);
            }
            return false;
        }
        repairImmediately(entity, snapshot, "living-tick");
        return true;
    }

    /** Independent server watchdog: refresh current wearers and repair the active clear cohort. */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onServerTick(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        if (event.phase == net.minecraftforge.event.TickEvent.Phase.END) {
            serverTick(event.getServer());
        }
    }

    /** Independent server watchdog: refresh current wearers and repair the active clear cohort. */
    public static void serverTick(MinecraftServer server) {
        if (!InfinityWard.ERASURE_WARD || server == null) {
            return;
        }
        try {
            // Like the wheel mod, periodically seed snapshots from loaded entities without relying on their own tick.
            // The active victim registry below is swept every server tick.
            if (server.getTickCount() % 5 == 0) {
                for (ServerLevel level : server.getAllLevels()) {
                    for (Entity candidate : level.getAllEntities()) {
                        if (candidate instanceof LivingEntity living) {
                            recordWearerIfEligible(living);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Still repair the retained cohort below.
        }
        Iterator<Map.Entry<UUID, Snapshot>> iterator = TRACKED.entrySet().iterator();
        while (iterator.hasNext()) {
            Snapshot snapshot = iterator.next().getValue();
            LivingEntity entity = snapshot.entity;
            if (entity.level().isClientSide()) {
                iterator.remove();
                continue;
            }
            long now = entity.level().getGameTime();
            if (snapshot.erasureSeen && now <= snapshot.activeUntil) {
                repairImmediately(entity, snapshot, "server-tick");
                continue;
            }
            if (now > snapshot.wearerUntil && !snapshot.erasureSeen) {
                iterator.remove();
            }
        }
    }

    /** Target helper for optional More/Buer entry mixins. */
    public static boolean isProtectedForAttack(Entity entity) {
        if (!(entity instanceof LivingEntity living) || !InfinityWard.ERASURE_WARD) {
            return false;
        }
        return snapshotFor(living, false) != null || eligibleNow(living);
    }

    /** Runtime removal gate honours the remembered wearer state, including after equipment starts being stripped. */
    private static boolean isProtectedForRemoval(LivingEntity entity) {
        Snapshot snapshot = TRACKED.get(entity.getUUID());
        if (snapshot != null && entity.level().getGameTime() <= snapshot.wearerUntil) {
            return true;
        }
        return eligibleNow(entity);
    }

    private static boolean isCallerFromTlm() {
        try {
            StackTraceElement[] stack = Thread.currentThread().getStackTrace();
            for (int i = 2; i < Math.min(stack.length, 32); i++) {
                if (stack[i].getClassName().startsWith("com.github.tartaricacid.touhoulittlemaid.")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** Only block client-side direct weapon item callbacks, not server removal sync packets. */
    private static boolean isClientWeaponCall() {
        try {
            StackTraceElement[] stack = Thread.currentThread().getStackTrace();
            for (int i = 2; i < Math.min(stack.length, 32); i++) {
                String className = stack[i].getClassName();
                if (className.startsWith("net.minecraft.client.multiplayer.ClientPacketListener")
                        || className.startsWith("net.minecraft.client.multiplayer.ClientLevel")) {
                    return false;
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isActive(Snapshot snapshot, long now) {
        return snapshot.erasureSeen && now <= snapshot.activeUntil;
    }

    private static Object removalReason(LivingEntity entity) {
        if (REMOVAL_REASON == null) {
            return null;
        }
        try {
            return REMOVAL_REASON.get(entity);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void clearRemovalReason(LivingEntity entity) {
        if (REMOVAL_REASON == null) {
            return;
        }
        try {
            Object reason = REMOVAL_REASON.get(entity);
            if (reason != Entity.RemovalReason.CHANGED_DIMENSION
                    && reason != Entity.RemovalReason.UNLOADED_TO_CHUNK
                    && reason != Entity.RemovalReason.UNLOADED_WITH_PLAYER) {
                REMOVAL_REASON.set(entity, null);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void clearDead(LivingEntity entity) {
        if (DEAD == null) {
            return;
        }
        try {
            if (DEAD.getBoolean(entity)) {
                DEAD.setBoolean(entity, false);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void forget(UUID id) {
        TRACKED.remove(id);
    }

    /**
     * 清 volatile 生命期状态（客户端每 tick 修复用）：{@code removalReason} 与 {@code dead}。
     *
     * <p>保留对维度 / 卸载类移除原因的排除——那些是正常流程，不能清。</p>
     */
    public static void clearVolatileState(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        clearRemovalReason(entity);
        clearDead(entity);
    }

    private static Field findField(Class<?> owner, Class<?> type, String... names) {
        for (String name : names) {
            try {
                Field field = owner.getDeclaredField(name);
                if (field.getType() == type) {
                    field.setAccessible(true);
                    return field;
                }
            } catch (NoSuchFieldException ignored) {
                // Try next alias.
            }
        }
        return null;
    }
}
