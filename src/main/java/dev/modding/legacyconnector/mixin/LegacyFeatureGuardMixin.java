package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import dev.modding.legacyconnector.core.worldgen.LegacyFeatureGuard;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * A feature of a hosted legacy mod (its class in that mod's jar) that throws while a chunk generates places nothing there, logged (throttled) and
 * recorded for the mod, instead of crashing the server ("Feature placement"): legacy world generation must never throw. Another feature that throws
 * from a legacy mod's code (the mod's hook into the vanilla code it runs: the stack has a frame of a hosted mod) is handled the same way, charged
 * to that mod; under C2ME a chunk whose feature step threw never completes, and the server waits for it forever. Any other failure is untouched.
 */
@Mixin(value = ConfiguredFeature.class, priority = 1500)
public abstract class LegacyFeatureGuardMixin {
    @Shadow @Final private Feature<?> feature;

    @WrapMethod(method = "place")
    private boolean legacyconnector$guardLegacyFeature(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin,
            Operation<Boolean> original) {
        if (!LegacyFeatureGuard.isLegacy(feature)) {
            try {
                return original.call(level, generator, random, origin);
            } catch (RuntimeException | LinkageError | StackOverflowError e) {
                // a legacy mod's hook inside another feature (a coremod or mixin of the mod into vanilla code the feature runs)
                String mod = LegacyFeatureGuard.legacyModIn(e);
                if (mod == null) throw e;
                LegacyFeatureGuard.failedIn(mod, feature, origin, e);
                return false;
            }
        }
        LegacyFeatureGuard.enter();
        try {
            return original.call(level, generator, random, origin);
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            LegacyFeatureGuard.failed(feature, origin, e);
            return false;
        } finally {
            LegacyFeatureGuard.exit();
        }
    }
}
