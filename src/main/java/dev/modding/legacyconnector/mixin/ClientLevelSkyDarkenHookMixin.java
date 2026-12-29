package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122;
import org.spongepowered.asm.mixin.injection.At;
import net.minecraft.client.multiplayer.ClientLevel;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.bridge.CoremodSites1122;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Coremod hook sites (generic, {@code CoremodSites1122.SKY_BRIGHTNESS_SCALE}, {@code SKY_BRIGHTNESS_FLOOR}): 1.12.2 coremods replace the constants of
 * {@code f * 0.8 + 0.2}, the result of Forge's {@code World.getSunBrightnessBody}; 1.21's {@code ClientLevel.getSkyDarken} ends the same way. The first
 * 0.2 of the method (in {@code cos * 2 + 0.2}) stays. A no-op without such a hook. Client only.
 */
@CoremodHook
@Mixin(value = ClientLevel.class, priority = 1500)
public abstract class ClientLevelSkyDarkenHookMixin {
    @ModifyReturnValue(method = "getSkyDarken", at = @At("RETURN"))
    private float legacyconnector$skyBrightness(float value) {
        var hook = CoremodSites1122.SKY_BRIGHTNESS;
        return hook.active() ? (float) hook.modify(0, value, WorldBridge1122.wrap((ClientLevel) (Object) this)) : value;
    }
    @ModifyConstant(method = "getSkyDarken", constant = @Constant(floatValue = 0.8F), require = 0)
    private float legacyconnector$coremodSkyScale(float value) {
        return CoremodSites1122.SKY_BRIGHTNESS_SCALE.listed() ? CoremodSites1122.skyBrightnessConstant(CoremodSites1122.SKY_BRIGHTNESS_SCALE, value) : value;
    }

    @ModifyConstant(method = "getSkyDarken", constant = @Constant(floatValue = 0.2F, ordinal = 1), require = 0)
    private float legacyconnector$coremodSkyFloor(float value) {
        return CoremodSites1122.SKY_BRIGHTNESS_FLOOR.listed() ? CoremodSites1122.skyBrightnessConstant(CoremodSites1122.SKY_BRIGHTNESS_FLOOR, value) : value;
    }
}
