package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import dev.modding.legacyconnector.v1_7_10.bridge.CoremodSites;
import org.spongepowered.asm.mixin.Mixin;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;

/**
 * Coremod hook site (generic, {@code CoremodSites.FIREWORK_LIFT}): 1.7.10 coremods replaced the 0.04 blocks per tick a firework rocket rises with.
 * A no-op without such a hook.
 */
@CoremodHook
@Mixin(value = FireworkRocketEntity.class, priority = 1500)
public abstract class FireworkRocketLiftHookMixin {
    @ModifyExpressionValue(method = "tick", at = @At(value = "CONSTANT", args = "doubleValue=0.04"), require = 0)
    private double legacyconnector$coremodFireworkLift(double lift) {
        return CoremodSites.FIREWORK_LIFT.listed() ? CoremodSites.fireworkLift((FireworkRocketEntity) (Object) this, lift) : lift;
    }
}
