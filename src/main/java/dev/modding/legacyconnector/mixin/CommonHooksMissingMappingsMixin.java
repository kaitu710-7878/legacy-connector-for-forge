package dev.modding.legacyconnector.mixin;

import dev.modding.legacyconnector.core.MissingContent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.WorldData;
import net.minecraftforge.common.ForgeHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ForgeHooks.class, remap = false, priority = 1500)
public abstract class CommonHooksMissingMappingsMixin {
    @Inject(method = "readAdditionalLevelSaveData", at = @At("HEAD"), remap = false, require = 0)
    private static void legacyconnector$readMissingMappings(CompoundTag root, LevelStorageSource.LevelDirectory directory, CallbackInfo ci) {
        MissingContent.onLevelRead(root);
    }

    @Inject(method = "writeAdditionalLevelSaveData", at = @At("RETURN"), remap = false, require = 0)
    private static void legacyconnector$writeMissingMappings(WorldData worldData, CompoundTag root, CallbackInfo ci) {
        MissingContent.onLevelWrite(root);
    }
}
