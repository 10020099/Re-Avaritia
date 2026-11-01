package committee.nova.mods.avaritia.init.mixins;

import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** {@code AttributeMap.attributes} 的读取入口（供所有者登记遍历）。 */
@Mixin(AttributeMap.class)
public interface MobilityAttributeMapAccessor {

    @Accessor("attributes")
    Map<Attribute, AttributeInstance> avaritia$attributes();
}
