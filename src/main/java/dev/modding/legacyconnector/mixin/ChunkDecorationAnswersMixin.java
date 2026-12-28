package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import dev.modding.legacyconnector.core.worldgen.DeniedKinds;
import org.spongepowered.asm.mixin.Mixin;

/** The scope of a chunk's answers to the denied population kinds ({@link DeniedKinds}): one biome decoration, also when it throws. */
@Mixin(value = ChunkGenerator.class, priority = 1500)
public abstract class ChunkDecorationAnswersMixin {
    @WrapMethod(method = "applyBiomeDecoration")
    private void legacyconnector$answersOfOneChunk(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, Operation<Void> original) {
        DeniedKinds.decorating(level, chunk.getPos().x, chunk.getPos().z, () -> original.call(level, chunk, structures));
    }
}
