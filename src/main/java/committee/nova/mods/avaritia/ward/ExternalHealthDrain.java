package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import committee.nova.mods.avaritia.common.net.S2CExternalHealthPacket;
import committee.nova.mods.avaritia.init.config.ModConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Health-only branch. A discovered external store owns the attack until verification
 * finishes. Failure is observable, never an invitation to force a death/removal.
 * Only the initial drain writes health; subsequent ticks observe, and invoke the
 * target's own die exactly once after its stores survive an actual entity tick.
 */
@Mod.EventBusSubscriber(modid = "avaritia")
public final class ExternalHealthDrain {
    private static final Map<LivingEntity, Track> TRACKS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int MAX_TRACKS = 128;
    private static final int OBSERVE_TICKS = 200;

    private ExternalHealthDrain() { }

    public static boolean owns(LivingEntity entity) {
        return entity != null && TRACKS.containsKey(entity);
    }

    /** True = external health branch handled or declined safely; do not run old finishers. */
    public static boolean tryAttack(LivingEntity victim, DamageSource source) {
        if (victim == null || source == null || !(victim.level() instanceof ServerLevel level)
                || victim instanceof Player || !ModConfig.isSwordAttackEndless.get()
                || !ModConfig.killSuperAttack.get() || InfinityWard.hasFullSet(victim)
                || source.getEntity() instanceof Player p && WardGuard.isOwnedMaid(p, victim)) return false;
        if (owns(victim)) return true;
        ExternalHealthPlan plan = ExternalHealthPlan.of(victim.getClass());
        if (plan.isEmpty()) return false;
        if (TRACKS.size() >= MAX_TRACKS) {
            Const.LOGGER.warn("外置血池: 待确认目标已达上限，本次不写入、不升级强制收尾（{}）", victim.getType());
            return true;
        }
        Track track = new Track(victim, source, plan, level.getGameTime());
        TRACKS.put(victim, track);
        if (victim.dead) { TRACKS.remove(victim); return true; }
        track.snapshot = plan.capture(victim);
        if (track.snapshot == null || !track.snapshot.hadHealth()) {
            TRACKS.remove(victim);
            Const.LOGGER.warn("外置血池: {} 已识别读取链，但目标条目不可用或没有正生命值；未改写、未强制判死", victim.getType());
            return true;
        }
        track.rawBefore = HealthConsistency.storedHealth(victim);
        if (!track.snapshot.drain()) {
            boolean restored = track.snapshot.restore();
            TRACKS.remove(victim);
            Const.LOGGER.warn("外置血池: {} 成组写入未通过，恢复结果={}；未进入死亡结算",
                    victim.getType(), restored);
            return true;
        }
        // Keep the vanilla mirror consistent if a startup transformer restored its getter.
        if (!HealthConsistency.forceStore(victim, 0) || !readsDead(victim)) {
            boolean restored = track.snapshot.restore();
            if (track.rawBefore != null) HealthConsistency.forceStore(victim, track.rawBefore);
            TRACKS.remove(victim);
            Const.LOGGER.warn("外置血池: {} 槽与读数未一致，已停止（血池恢复={}）", victim.getType(), restored);
            return true;
        }
        // This branch owns the target now: drop any legacy retry/forced-removal work.
        KillFallback.cancel(victim);
        VanillaKill.cancelPending(victim);
        sync(track);
        Const.LOGGER.info("超级攻击: {} 外置血池已成组清零（{} 处），等待目标实际 tick 自证",
                victim.getName().getString(), track.snapshot.size());
        return true;
    }

    private static boolean readsDead(LivingEntity victim) {
        float health = victim.getHealth();
        return Float.isFinite(health) && health <= 0 && !victim.isAlive() && victim.isDeadOrDying();
    }

    public static void tickAll(MinecraftServer server) {
        if (server == null || TRACKS.isEmpty()) return;
        for (Track track : new ArrayList<>(TRACKS.values())) {
            if (track.victim.getServer() != server) continue;
            try { step(track); }
            catch (Exception | LinkageError e) {
                track.finished = true;
                Const.LOGGER.warn("外置血池: {} 观察失败，保留目标自身生命周期，不升级强制收尾", track.victim.getType(), e);
            }
        }
    }

    private static void step(Track t) {
        LivingEntity victim = t.victim;
        if (victim.level() != t.level) { TRACKS.remove(victim); return; }
        long elapsed = t.level.getGameTime() - t.started;
        // The target may override isRemoved to always return false. Check both real indexes.
        boolean present = t.level.getEntity(victim.getUUID()) == victim || t.level.getEntity(victim.getId()) == victim;
        if (!present) {
            if (!t.left) {
                t.left = true;
                if (!t.finished) Const.LOGGER.info("外置血池: {} 已由自身生命周期离场（deathTime={}）", victim.getType(), victim.deathTime);
            }
            if (elapsed >= OBSERVE_TICKS) TRACKS.remove(victim);
            return;
        }
        if (t.left) {
            t.finished = true;
            t.left = false;
            Const.LOGGER.warn("外置血池: {} 离场后重新出现；仅记录，不摘复活登记、不移除", victim.getType());
        }
        if (elapsed >= OBSERVE_TICKS) {
            if (!t.finished) Const.LOGGER.warn("外置血池: {} 观察结束仍在世界（health={} dead={} deathTime={}）；未强制收尾",
                    victim.getType(), victim.getHealth(), victim.dead, victim.deathTime);
            TRACKS.remove(victim);
            return;
        }
        if (t.finished) return;
        if (!t.verified) {
            // Server tick END alone is insufficient: an unloaded/frozen entity may not tick.
            if (elapsed < 1 || victim.tickCount <= t.entityTick) return;
            if (!t.snapshot.isZero() || !readsDead(victim)) {
                t.finished = true;
                sync(t);
                Const.LOGGER.warn("外置血池: {} 实际 tick 后血量未保持归零，停止；health={} dead={} deathTime={}",
                        victim.getType(), victim.getHealth(), victim.dead, victim.deathTime);
                return;
            }
            t.verified = true;
            sync(t);
            Const.LOGGER.info("超级攻击: {} 命中 L2（外置血池跨 tick 自证通过，交给目标自身死亡流程）", victim.getName().getString());
            if (!victim.dead) {
                if (t.source.getEntity() instanceof LivingEntity attacker) victim.setLastHurtByMob(attacker);
                if (t.source.getEntity() instanceof Player player) {
                    victim.setLastHurtByPlayer(player);
                    victim.lastHurtByPlayerTime = 100;
                }
                victim.lastDamageSource = t.source;
                victim.lastDamageStamp = t.level.getGameTime();
                // Mark before the call: exceptions/re-entrancy must not produce duplicate loot.
                t.calledDie = true;
                t.callingDie = true;
                try { victim.die(t.source); }
                finally { t.callingDie = false; }
                sync(t);
                if (t.cancelled || !victim.dead && !readsDead(victim)) {
                    t.finished = true;
                    Const.LOGGER.info("外置血池: {} 的死亡由目标或事件接管（cancelled={} health={}）；停止补刀", victim.getType(), t.cancelled, victim.getHealth());
                }
            }
        } else if (!t.snapshot.isZero() || !readsDead(victim)) {
            t.finished = true;
            sync(t);
            Const.LOGGER.warn("外置血池: {} 在死亡过程中改变血量；仅记录，不重新压血或强制移除", victim.getType());
        }
    }

    private static void sync(Track t) {
        if (t.snapshot == null) return;
        double[] values = t.snapshot.values();
        if (values != null) S2CExternalHealthPacket.send(t.victim, t.plan.fingerprint(), values);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void deathObserved(LivingDeathEvent event) {
        Track t = TRACKS.get(event.getEntity());
        if (t != null && t.callingDie) t.cancelled = event.isCanceled();
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        TRACKS.entrySet().removeIf(e -> e.getKey().getServer() == event.getServer());
    }

    private static final class Track {
        final LivingEntity victim;
        final DamageSource source;
        final ExternalHealthPlan plan;
        final ServerLevel level;
        final long started;
        final int entityTick;
        ExternalHealthPlan.Snapshot snapshot;
        Float rawBefore;
        boolean verified, calledDie, callingDie, cancelled, finished, left;
        Track(LivingEntity victim, DamageSource source, ExternalHealthPlan plan, long started) {
            this.victim = victim;
            this.source = source;
            this.plan = plan;
            this.level = (ServerLevel) victim.level();
            this.started = started;
            this.entityTick = victim.tickCount;
        }
    }
}
