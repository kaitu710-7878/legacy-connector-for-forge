package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/** 1.12's second-hit test: inside the window past half of the entity's maxHurtResistantTime (the modern hurt uses half of 20). */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityHurtWindow1122Mixin {
    @ModifyExpressionValue(method = "hurt", at = @At(value = "CONSTANT", args = "floatValue=10.0", ordinal = 0), require = 0)
    private float legacyconnector$halfWindow(float half) {
        return legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase.mcc$hurtWindowHalf((LivingEntity) (Object) this, half);
    }
}
