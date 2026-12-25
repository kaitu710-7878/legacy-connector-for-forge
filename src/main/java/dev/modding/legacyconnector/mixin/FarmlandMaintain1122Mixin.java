package dev.modding.legacyconnector.mixin;

import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block;
import dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122;
import legacyconnector.v1_12_2.net.minecraftforge.common.EnumPlantType;
import legacyconnector.v1_12_2.net.minecraftforge.common.IPlantable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1.12.2 farmland kept its moisture while any {@code IPlantable} crop of type {@code Crop} stood above it (IC2's crop stick
 * and crops). Modern farmland asks the {@code maintains_farmland} block tag instead, so after a reload a legacy crop was not
 * recognized and the tilled soil reverted to dirt. Ask the legacy plantable directly.
 */
@Mixin(FarmBlock.class)
public abstract class FarmlandMaintain1122Mixin {
    @Inject(method = "shouldMaintainFarmland", at = @At("RETURN"), cancellable = true, require = 0)
    private static void legacyconnector$legacyCropMaintainsFarmland(BlockGetter level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) return;
        BlockState above = level.getBlockState(pos.above());
        if (above.getBlock() instanceof Legacy1122Block host && host.legacy() instanceof IPlantable plant) {
            try {
                var legacyPos = legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.mcc$of(pos.above());
                if (plant.getPlantType(WorldBridge1122.access(level), legacyPos) == EnumPlantType.Crop) cir.setReturnValue(true);
            } catch (RuntimeException | LinkageError ignored) {
                // the modern tag answer stands
            }
        }
    }
}
