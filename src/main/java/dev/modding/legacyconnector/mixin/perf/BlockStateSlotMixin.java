package dev.modding.legacyconnector.mixin.perf;

import net.minecraft.world.level.block.state.BlockBehaviour;
import dev.modding.legacyconnector.core.perf.LegacyStateSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** perf: the 1.7.10 metadata of a vanilla state (BlockBridge.legacyMeta), remembered on the state; see {@link LegacyStateSlot}. */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateSlotMixin implements LegacyStateSlot {
    @Unique
    private int legacyconnector$meta1710;
    @Unique
    private volatile Object legacyconnector$state1122;

    @Override
    public int legacyconnector$meta1710() {
        return legacyconnector$meta1710;
    }

    @Override
    public void legacyconnector$setMeta1710(int metaPlusOne) {
        legacyconnector$meta1710 = metaPlusOne;
    }

    @Override
    public Object legacyconnector$state1122() {
        return legacyconnector$state1122;
    }

    @Override
    public void legacyconnector$setState1122(Object value) {
        legacyconnector$state1122 = value;
    }
}
