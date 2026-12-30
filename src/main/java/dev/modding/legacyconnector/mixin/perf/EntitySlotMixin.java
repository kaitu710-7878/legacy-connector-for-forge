package dev.modding.legacyconnector.mixin.perf;

import dev.modding.legacyconnector.core.perf.LegacySlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** perf: one field holding the legacy view of an entity (EntityBridge.wrap); see {@link LegacySlot}. Adds state only, changes no behaviour. */
@Mixin(net.minecraft.world.entity.Entity.class)
public abstract class EntitySlotMixin implements LegacySlot {
    @Unique
    private volatile Object legacyconnector$slot1710;
    @Unique
    private volatile Object legacyconnector$slot1122;

    @Override
    public Object legacyconnector$slot1710() {
        return legacyconnector$slot1710;
    }

    @Override
    public void legacyconnector$setSlot1710(Object value) {
        legacyconnector$slot1710 = value;
    }

    @Override
    public Object legacyconnector$slot1122() {
        return legacyconnector$slot1122;
    }

    @Override
    public void legacyconnector$setSlot1122(Object value) {
        legacyconnector$slot1122 = value;
    }
}
