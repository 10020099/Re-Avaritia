package committee.nova.mods.avaritia.init.mixins;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * {@link ClientLevel} 的私有成员访问口（客户端修复用）。
 *
 * <p>被外部从实体表 / tick 列表摘除时，需要把本地玩家塞回去——两个容器都是私有字段。</p>
 */
@Mixin(ClientLevel.class)
public interface InfinityClientLevelAccessor {

    /** {@code ClientLevel#addEntity(int, Entity)}（private）。 */
    @Invoker("addEntity")
    void avaritia$addEntity(int id, Entity entity);

    /** {@code ClientLevel#tickingEntities}（private final EntityTickList）。 */
    @Accessor("tickingEntities")
    EntityTickList avaritia$tickingEntities();
}
