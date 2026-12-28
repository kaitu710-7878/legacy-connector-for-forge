package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import dev.modding.legacyconnector.core.LegacyMods;
import dev.modding.legacyconnector.v1_12_2.bridge.EntityBridge1122;
import dev.modding.legacyconnector.v1_12_2.entity.LivingSteps1122;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Runs 1.12.2 living hooks at their old steps, and its hooked armour formula only for translated legacy mods. */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntitySteps1122Mixin {
    @Inject(method = "onChangedBlock", at = @At("TAIL"), require = 0)
    private void legacyconnector$frostWalk(BlockPos pos, CallbackInfo ci) {
        if (LegacyMods.hasFamily("1.12.2") && LivingSteps1122.walkHooked()) LivingSteps1122.walk((LivingEntity) (Object) this, pos);
    }

    @ModifyReturnValue(method = "getDamageAfterArmorAbsorb", at = @At("RETURN"), require = 0)
    private float legacyconnector$legacyArmour(float reduced, DamageSource source, float amount) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!LegacyMods.hasFamily("1.12.2") || !LivingSteps1122.armourHooked(self)) return reduced;
        legacyconnector.v1_12_2.net.minecraft.entity.Entity wrapped = EntityBridge1122.wrap(self);
        if (!(wrapped instanceof legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase view)) return reduced;
        return LivingSteps1122.armour(view, legacyconnector.v1_12_2.net.minecraft.util.DamageSource.mcc$of(source), amount, reduced);
    }

    @WrapOperation(method = "hurt", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;checkTotemDeathProtection(Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean legacyconnector$totem(LivingEntity self, DamageSource source, Operation<Boolean> original) {
        if (!LegacyMods.hasFamily("1.12.2") || !LivingSteps1122.totemHooked()) return original.call(self, source);
        return LivingSteps1122.savedFromDeath(self, source, () -> original.call(self, source));
    }
}
