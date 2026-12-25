package dev.modding.legacyconnector.mixin;

import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block;
import dev.modding.legacyconnector.v1_12_2.bridge.StatesBridge1122;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A 1.12.2 block can carry a different material per state (IC2's tile block: machines are solid, its crop is a plant).
 * Modern block properties hold one collision/solid answer for the whole block, so vanilla's farmland survival check saw
 * the crop as solid and turned the tilled soil back into dirt. Ask the legacy state's material for hosted blocks.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateSolid1122Mixin {
    @Inject(method = "isSolid", at = @At("HEAD"), cancellable = true)
    private void legacyconnector$legacyMaterialSolid(CallbackInfoReturnable<Boolean> cir) {
        BlockState state = (BlockState) (Object) this;
        if (!(state.getBlock() instanceof Legacy1122Block)) return;
        var legacy = StatesBridge1122.toLegacy(state);
        if (legacy != null && legacy.getMaterial() != null) cir.setReturnValue(legacy.getMaterial().isSolid());
    }
}
