package dev.modding.legacyconnector.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.modding.legacyconnector.v1_12_2.bridge.HeldFluids1122;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * PACK COMPAT (Embeddium 0.3 / Rubidium / Xenon on Forge 1.20.1, package {@code me.jellysquid.mods.sodium}):
 * lets {@code ChunkBuilderMeshingTask.execute} mesh 1.12.2 fluids held alongside blocks ({@link HeldFluids1122}).
 * Covers both production SRG ({@code m_60819_}) and Mojmap dev ({@code getFluidState}) descriptors.
 */
@Pseudo
@Mixin(targets = "me.jellysquid.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask", remap = false)
public abstract class EmbeddiumMeshingHeldFluidMixin {
    @WrapOperation(
            method = "execute(Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildContext;Lme/jellysquid/mods/sodium/client/util/task/CancellationToken;)Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildOutput;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;m_60819_()Lnet/minecraft/world/level/material/FluidState;", remap = false),
            remap = false, require = 0)
    private FluidState legacyconnector$heldFluidMeshingSrg(BlockState state, Operation<FluidState> original, @Local(ordinal = 0) BlockPos.MutableBlockPos pos) {
        return legacyconnector$resolveHeldFluid(state, original, pos);
    }

    @WrapOperation(
            method = "execute(Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildContext;Lme/jellysquid/mods/sodium/client/util/task/CancellationToken;)Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildOutput;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;getFluidState()Lnet/minecraft/world/level/material/FluidState;", remap = false),
            remap = false, require = 0)
    private FluidState legacyconnector$heldFluidMeshingDev(BlockState state, Operation<FluidState> original, @Local(ordinal = 0) BlockPos.MutableBlockPos pos) {
        return legacyconnector$resolveHeldFluid(state, original, pos);
    }

    private static FluidState legacyconnector$resolveHeldFluid(BlockState state, Operation<FluidState> original, BlockPos.MutableBlockPos pos) {
        FluidState own = original.call(state);
        if (!own.isEmpty() || !HeldFluids1122.any() || pos == null) return own;
        FluidState held = HeldFluids1122.at(net.minecraft.client.Minecraft.getInstance().level, pos);
        return held == null ? own : held;
    }
}
