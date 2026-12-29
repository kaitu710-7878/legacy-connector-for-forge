package dev.modding.legacyconnector.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** 1.12's second-hit test: inside the window past half of the entity's maxHurtResistantTime (the modern hurt uses half of 20). */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityHurtWindow1122Mixin {
    @ModifyConstant(method = "hurt", constant = @Constant(floatValue = 10.0F, ordinal = 0), require = 0)
    private float legacyconnector$halfWindow(float half) {
        return legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase.mcc$hurtWindowHalf((LivingEntity) (Object) this, half);
    }
}
