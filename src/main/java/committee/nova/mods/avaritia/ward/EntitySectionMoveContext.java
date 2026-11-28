package committee.nova.mods.avaritia.ward;

import java.util.function.BooleanSupplier;

/**
 * 原版区段迁移中，单次「从旧区段移出」的调用凭据。
 *
 * <p>区段迁移与实体清除都会调用 EntitySection.remove。只在两个原版管理器
 * onMove 的该调用点建立凭据，并按区段、实体的对象身份一次性消费；不能把整个
 * onMove 或同线程中的其它移除操作都当成正常迁移。</p>
 */
public final class EntitySectionMoveContext {

    private static final ThreadLocal<Permit> CURRENT = new ThreadLocal<>();

    private EntitySectionMoveContext() {
    }

    private static final class Permit {
        private final Object section;
        private final Object entity;
        private boolean consumed;

        private Permit(Object section, Object entity) {
            this.section = section;
            this.entity = entity;
        }
    }

    /** 包住原版 onMove 中唯一的旧区段移除调用，异常与嵌套调用均会恢复上下文。 */
    public static boolean removeForMove(Object section, Object entity, BooleanSupplier removal) {
        Permit previous = CURRENT.get();
        CURRENT.set(new Permit(section, entity));
        try {
            return removal.getAsBoolean();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /** 仅匹配的 EntitySection.remove 可以消费一次，嵌套移除仍走原防护。 */
    public static boolean consume(Object section, Object entity) {
        Permit permit = CURRENT.get();
        if (permit == null || permit.consumed || permit.section != section || permit.entity != entity) {
            return false;
        }
        permit.consumed = true;
        return true;
    }
}
