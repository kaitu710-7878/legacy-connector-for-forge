package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.commands.PlaceCommand;
import net.minecraft.world.level.levelgen.structure.Structure;
import dev.modding.legacyconnector.core.worldgen.LegacyPlace;
import org.spongepowered.asm.mixin.Mixin;

/**
 * {@code /place structure} marks its thread ({@link LegacyPlace}): legacy structures, which never start by themselves in the modern
 * structure step, lay one out there for the command.
 */
@Mixin(value = PlaceCommand.class, priority = 1500)
public abstract class PlaceCommandLegacyStructureMixin {
    @WrapMethod(method = "placeStructure")
    private static int legacyconnector$legacyStructures(CommandSourceStack source, Holder.Reference<Structure> structure, BlockPos pos, Operation<Integer> original) {
        BlockPos previous = LegacyPlace.enter(pos);
        try {
            return original.call(source, structure, pos);
        } finally {
            LegacyPlace.leave(previous);
        }
    }
}
