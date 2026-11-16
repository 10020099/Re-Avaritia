package committee.nova.mods.avaritia.ward;

import committee.nova.mods.avaritia.Const;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <h2>血条推空 —— 写它自己的「累积伤害」，不碰移除、不碰开关</h2>
 *
 * <p>这类 Boss 的血条读数来自一个<b>自己维护的累积值</b>：{@code 进度 = (上限 − 累积值) / 上限}，
 * 与 {@code health} 无关。累积值存在字符串型同步数据里（数字间夹干扰字符、前面带位数），
 * 所以直接写 {@code health} 不会让血条动，也不会让它进入自己的「血空了」分支。</p>
 *
 * <p>本层只做一件事：<b>按它自己的编码模板把累积值写成上限</b>，让血条见底、
 * 并触发它自己的死亡判定（由它自己决定演出和移除，不越权）。</p>
 *
 * <h3>为什么跨 tick</h3>
 * <p>血条在目标自己的 tick 里重画，写入当帧读不到变化；而同步数据里可能有多个字符串槽，
 * 其中一些每 tick 被重算覆盖。所以：写 → 等几个 tick → 回读，只有<b>既驻留、又让进度下降</b>
 * 的槽才算命中；否则自动换下一个候选。整个过程由服务端 tick 推进。</p>
 */
public final class ExistenceDrain {

    private static final int SETTLE_TICKS = 2;
    private static final float EPS = 1.0E-3F;
    private static final Map<UUID, Probe> PROBES = new ConcurrentHashMap<>();

    private ExistenceDrain() {
    }

    /** 攻击时调用。 */
    public static boolean drain(LivingEntity victim) {
        if (victim == null || victim.level() == null || victim.level().isClientSide()) {
            return false;
        }
        float max = victim.getMaxHealth();
        if (!(max > 0.0F) || !Float.isFinite(max)) {
            return false;
        }
        BossEvent bar = bossBarOf(victim);
        if (bar == null) {
            return false;
        }
        long now = victim.level().getGameTime();
        Probe probe = PROBES.get(victim.getUUID());
        if (probe == null) {
            probe = Probe.start(victim, bar, max, now);
            if (probe == null) {
                return false;
            }
            PROBES.put(victim.getUUID(), probe);
        }
        boolean done = probe.advance(victim, bar, now);
        if (probe.finished) {
            PROBES.remove(victim.getUUID(), probe);
        }
        return done;
    }

    /** 服务端每 tick 推进。 */
    public static void tickAll(MinecraftServer server) {
        if (PROBES.isEmpty() || server == null) {
            return;
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        for (Map.Entry<UUID, Probe> entry : PROBES.entrySet()) {
            Probe probe = entry.getValue();
            try {
                probe.advance(null, probe.bar, now);
            } catch (Throwable t) {
                probe.finished = true;
            }
            if (probe.finished) {
                PROBES.remove(entry.getKey(), probe);
            }
        }
    }

    // ------------------------------------------------------------------

    private static final class Probe {
        private final BossEvent bar;
        private final float max;
        private final List<Slot> slots;
        private final float baseline;
        private int index;
        private long dueTick;
        private boolean finished;
        private String originalRaw;
        private String targetDigits = "";
        private boolean pending;

        private Probe(BossEvent bar, float max, List<Slot> slots, float baseline) {
            this.bar = bar;
            this.max = max;
            this.slots = slots;
            this.baseline = baseline;
        }

        static Probe start(LivingEntity victim, BossEvent bar, float max, long now) {
            List<Slot> slots = new ArrayList<>();
            for (Slot slot : slotsOf(victim)) {
                String raw = slot.read(victim);
                if (raw == null || raw.isEmpty()) {
                    continue;
                }
                Template t = Template.parse(raw);
                if (t == null || t.digits().isEmpty()) {
                    continue;
                }
                long value = parse(t.digits());
                if (value < 0 || value > (long) (max * 8.0F) + 8) {
                    continue;
                }
                slots.add(slot);
                Const.LOGGER.info("血条推空: 候选槽 raw=\"{}\" 解码={}", trim(raw), String.valueOf(value));
            }
            if (slots.isEmpty()) {
                Const.LOGGER.info("血条推空: {} 没有找到可解析的累积值槽", victim.getName().getString());
                return null;
            }
            Probe probe = new Probe(bar, max, slots, progressOf(bar));
            probe.dueTick = now;
            Const.LOGGER.info("血条推空: {} 共 {} 个候选，血条进度={}，上限={}",
                victim.getName().getString(), String.valueOf(slots.size()),
                String.valueOf(probe.baseline), String.valueOf(max));
            return probe;
        }

        boolean advance(LivingEntity victim, BossEvent currentBar, long now) {
            if (finished) {
                return false;
            }
            float progress = progressOf(currentBar);
            if (pending && now >= dueTick) {
                pending = false;
                boolean dropped = Float.isFinite(progress) && progress < baseline - EPS;
                Const.LOGGER.info("血条推空: 回读 槽[{}] raw=\"{}\" 进度={}",
                    String.valueOf(index), trim(currentBar == null ? null : readBack(victim)), String.valueOf(progress));
                if (dropped) {
                    finished = true;
                    Const.LOGGER.info("血条推空: {} 成功（进度 {} → {}）",
                        String.valueOf(baseline), String.valueOf(progress));
                    return true;
                }
                index++;
                originalRaw = null;
                if (index >= slots.size()) {
                    finished = true;
                    Const.LOGGER.warn("血条推空: 所有候选都未能推动血条，本层放弃");
                    return false;
                }
            }
            if (!pending && victim != null && index < slots.size()) {
                Slot slot = slots.get(index);
                originalRaw = slot.read(victim);
                Template t = Template.parse(originalRaw);
                if (t == null) {
                    index++;
                    return false;
                }
                targetDigits = formatLike(t.digits(), max);
                String encoded = t.render(targetDigits);
                boolean ok = encoded != null && slot.write(victim, encoded);
                Const.LOGGER.info("血条推空: 写 槽[{}] \"{}\" → \"{}\"（{}）",
                    String.valueOf(index), trim(originalRaw), trim(encoded), ok ? "已写入" : "写入失败");
                pending = true;
                dueTick = now + SETTLE_TICKS;
            }
            return false;
        }

        private String readBack(LivingEntity victim) {
            if (victim == null || index >= slots.size()) {
                return null;
            }
            return slots.get(index).read(victim);
        }
    }

    private static String trim(String raw) {
        if (raw == null) {
            return "null";
        }
        return raw.length() <= 48 ? raw : raw.substring(0, 48) + "...";
    }

    // ------------------------------------------------------------------ 槽

    private static final class Slot {
        private final EntityDataAccessor<?> accessor;

        Slot(EntityDataAccessor<?> accessor) {
            this.accessor = accessor;
        }

        String read(LivingEntity entity) {
            try {
                Object value = entity.getEntityData().get(raw());
                return value instanceof String s ? s : null;
            } catch (Throwable ignored) {
                return null;
            }
        }

        boolean write(LivingEntity entity, String value) {
            try {
                entity.getEntityData().set(raw(), value);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        @SuppressWarnings("unchecked")
        private <T> EntityDataAccessor<T> raw() {
            return (EntityDataAccessor<T>) accessor;
        }
    }

    private static List<Slot> slotsOf(LivingEntity entity) {
        List<Slot> out = new ArrayList<>();
        for (Class<?> c = entity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (field.getType() != EntityDataAccessor.class) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    if (field.get(null) instanceof EntityDataAccessor<?> accessor) {
                        out.add(new Slot(accessor));
                    }
                } catch (Throwable ignored) {
                    // skip
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 血条

    private static BossEvent bossBarOf(LivingEntity victim) {
        for (Class<?> c = victim.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (!BossEvent.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    if (field.get(victim) instanceof BossEvent bar) {
                        return bar;
                    }
                } catch (Throwable ignored) {
                    // skip
                }
            }
        }
        return null;
    }

    /** 只取 {@code BossEvent} 自己声明的 float（progress）——子类里的 hurtNum 不是进度。 */
    private static float progressOf(BossEvent bar) {
        for (Field field : BossEvent.class.getDeclaredFields()) {
            if (field.getType() != float.class || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            try {
                field.setAccessible(true);
                return field.getFloat(bar);
            } catch (Throwable ignored) {
                return Float.NaN;
            }
        }
        return Float.NaN;
    }

    // ------------------------------------------------------------------ 编码

    private record Template(String head, char separator, String digits) {

        static Template parse(String raw) {
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            for (int i = 1; i < raw.length() - 1; i++) {
                char ch = raw.charAt(i);
                if (Character.isDigit(ch) || !Character.isDigit(raw.charAt(i + 1))) {
                    continue;
                }
                StringBuilder head = new StringBuilder();
                StringBuilder digits = new StringBuilder();
                int j = 0;
                while (j < raw.length() && raw.charAt(j) != ch) {
                    head.append(raw.charAt(j++));
                }
                while (j < raw.length()) {
                    if (raw.charAt(j) == ch && j + 1 < raw.length() && Character.isDigit(raw.charAt(j + 1))) {
                        digits.append(raw.charAt(j + 1));
                        j += 2;
                        continue;
                    }
                    j++;
                }
                if (digits.length() > 0) {
                    return new Template(head.toString(), ch, digits.toString());
                }
            }
            StringBuilder digits = new StringBuilder();
            for (char ch : raw.toCharArray()) {
                if (Character.isDigit(ch)) {
                    digits.append(ch);
                }
            }
            return digits.length() == 0 ? null : new Template("", (char) 0, digits.toString());
        }

        String render(String newDigits) {
            if (newDigits == null || newDigits.isEmpty()) {
                return null;
            }
            int cut = head.length();
            while (cut > 0 && Character.isDigit(head.charAt(cut - 1))) {
                cut--;
            }
            String prefixHead = head.substring(0, cut);
            String prefixDigits = head.substring(cut);
            StringBuilder sb = new StringBuilder();
            if (!prefixDigits.isEmpty()) {
                sb.append(Math.max(0, newDigits.length() - 1));
            }
            sb.append(prefixHead);
            if (separator == 0) {
                return sb.append(newDigits).toString();
            }
            for (int i = 0; i < newDigits.length(); i++) {
                sb.append(separator).append(newDigits.charAt(i));
            }
            return sb.toString();
        }
    }

    private static String formatLike(String originalDigits, float target) {
        int length = originalDigits.length();
        if (length <= 0) {
            return null;
        }
        String text = Long.toString(Math.max(0L, Math.round(target)));
        return text.length() >= length ? text : "0".repeat(length - text.length()) + text;
    }

    private static long parse(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return -1L;
        }
    }
}
