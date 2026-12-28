package dev.modding.legacyconnector.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.modding.legacyconnector.v1_12_2.bridge.HeldFluids1122;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * PACK COMPAT (Embeddium 0.3 / Rubidium / Xenon on Forge 1.20.1, package {@code me.jellysquid.mods.sodium}):
 * answers 1.12.2 fluids held alongside blocks ({@link HeldFluids1122}) from {@code WorldSlice.getFluidState(int, int, int)}.
 * Free while nothing is held; does nothing without Embeddium.
 */
@Pseudo
@Mixin(targets = "me.jellysquid.mods.sodium.client.world.WorldSlice", remap = false)
public abstract class EmbeddiumSliceHeldFluidMixin {
    @ModifyReturnValue(method = "getFluidState(III)Lnet/minecraft/world/level/material/FluidState;", at = @At("RETURN"),
            remap = false, require = 0)
    private FluidState legacyconnector$heldFluidWorldSlice(FluidState own, int x, int y, int z) {
        if (!HeldFluids1122.any() || own != null && !own.isEmpty()) return own;
        FluidState held = HeldFluids1122.at(net.minecraft.client.Minecraft.getInstance().level, new BlockPos(x, y, z));
        return held != null ? held : own;
    }
}
