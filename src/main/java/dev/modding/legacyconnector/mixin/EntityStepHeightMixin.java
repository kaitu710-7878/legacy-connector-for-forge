package dev.modding.legacyconnector.mixin;

import net.minecraft.world.entity.Entity;
import dev.modding.legacyconnector.core.LegacyStepHeight;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The step height a legacy mod set on an entity that is not living ({@link LegacyStepHeight}); unset, {@code Entity.maxUpStep()} answers as before. */
@Mixin(value = Entity.class, priority = 1500)
public abstract class EntityStepHeightMixin implements LegacyStepHeight.Holder {
    @Unique
    private float legacyconnector$stepHeight = Float.NaN;

    @Override
    public float legacyconnector$stepHeight() {
        return legacyconnector$stepHeight;
    }

    @Override
    public void legacyconnector$setStepHeight(float height) {
        legacyconnector$stepHeight = height;
    }

    @Inject(method = "maxUpStep", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$legacyStepHeight(CallbackInfoReturnable<Float> cir) {
        if (!Float.isNaN(legacyconnector$stepHeight)) cir.setReturnValue(legacyconnector$stepHeight);
    }
}
