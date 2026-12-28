package dev.modding.legacyconnector.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import dev.modding.legacyconnector.core.EntityLegacyData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * What 1.7.10 to 1.12.2 mods attached to a vanilla entity (extended properties, capabilities) is put into its persistent data right before it is
 * written, and read back when it is loaded. The game's save, logout and leave events are not enough: a chunk is written before its entities leave,
 * and a mob that changes dimension is copied through its NBT.
 */
@Mixin(value = Entity.class, priority = 1500)
public abstract class EntityLegacyDataMixin {
    @Inject(method = "saveWithoutId", at = @At("HEAD"), require = 0)
    private void legacyconnector$saveLegacyData(CompoundTag tag, CallbackInfoReturnable<CompoundTag> cir) {
        EntityLegacyData.saving((Entity) (Object) this);
    }

    @Inject(method = "load", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;readAdditionalSaveData(Lnet/minecraft/nbt/CompoundTag;)V"), require = 0)
    private void legacyconnector$loadLegacyData(CompoundTag tag, CallbackInfo ci) {
        EntityLegacyData.loaded((Entity) (Object) this);
    }
}
