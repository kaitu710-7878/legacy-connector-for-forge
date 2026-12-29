package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.level.dimension.DimensionType;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.client.CoremodLightmap1122;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Coremod hook sites (generic, {@code CoremodLightmap1122}): 1.12.2 coremods replace the numbers of {@code EntityRenderer.updateLightmap}, the gamma it
 * reads, the End's bright lightmap and the Nether's brightness table, and see the finished colours. 1.21's lightmap is built in the same steps. A no-op
 * without such a hook.
 */
@CoremodHook
@Mixin(value = LightTexture.class, priority = 1500)
public abstract class LightTextureHook1122Mixin {
    @Shadow @Final private NativeImage lightPixels;
    @Shadow private float blockLightRedFlicker;
    @Unique private float[] legacyconnector$colourLerp;

    @Inject(method = "updateLightTexture", at = @At("HEAD"), require = 0)
    private void legacyconnector$coremodLightmapStart(float partialTicks, CallbackInfo ci) {
        legacyconnector$colourLerp = CoremodLightmap1122.any() ? CoremodLightmap1122.colourLerp() : null;
    }

    @ModifyExpressionValue(method = "updateLightTexture", at = @At(value = "CONSTANT", args = "floatValue=0.95"), require = 0)
    private float legacyconnector$coremodLightmapSkyFactor(float value) {
        return CoremodLightmap1122.any() ? CoremodLightmap1122.constant(CoremodLightmap1122.SKY_FACTOR, value) : value;
    }

    @ModifyExpressionValue(method = "updateLightTexture", at = @At(value = "CONSTANT", args = "floatValue=0.05"), require = 0)
    private float legacyconnector$coremodLightmapSkyBase(float value) {
        return CoremodLightmap1122.any() ? CoremodLightmap1122.constant(CoremodLightmap1122.SKY_BASE, value) : value;
    }

    @ModifyExpressionValue(method = "updateLightTexture", at = @At(value = "CONSTANT", args = "floatValue=0.04"), require = 0)
    private float legacyconnector$coremodLightmapColourFactor(float value) {
        return legacyconnector$colourLerp != null ? legacyconnector$colourLerp[0] : value;
    }

    @ModifyExpressionValue(method = "updateLightTexture", at = @At(value = "CONSTANT", args = "floatValue=0.75"), require = 0)
    private float legacyconnector$coremodLightmapColourBase(float value) {
        return legacyconnector$colourLerp != null ? legacyconnector$colourLerp[1] : value;
    }

    @WrapOperation(method = "updateLightTexture", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/OptionInstance;get()Ljava/lang/Object;"), require = 0)
    private Object legacyconnector$coremodLightmapGamma(OptionInstance<?> option, Operation<Object> original) {
        Object value = original.call(option);
        if (!CoremodLightmap1122.GAMMA.listed() || option != Minecraft.getInstance().options.gamma() || !(value instanceof Double d)) return value;
        return Double.valueOf(CoremodLightmap1122.gamma(d.floatValue()));
    }

    @WrapOperation(method = "updateLightTexture", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/DimensionSpecialEffects;forceBrightLightmap()Z"),
            require = 0)
    private boolean legacyconnector$coremodLightmapEnd(DimensionSpecialEffects effects, Operation<Boolean> original) {
        boolean forced = original.call(effects);
        return CoremodLightmap1122.NO_END_LIGHT.listed() ? CoremodLightmap1122.endLight(forced) : forced;
    }

    @WrapOperation(method = "updateLightTexture", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LightTexture;getBrightness(Lnet/minecraft/world/level/dimension/DimensionType;I)F"), require = 0)
    private float legacyconnector$coremodLightmapNether(DimensionType type, int level, Operation<Float> original) {
        float value = original.call(type, level);
        return CoremodLightmap1122.NO_NETHER_LIGHT.listed() ? CoremodLightmap1122.brightness(value, level) : value;
    }

    @Inject(method = "updateLightTexture", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/DynamicTexture;upload()V"), require = 0)
    private void legacyconnector$coremodLightmapFinished(float partialTicks, CallbackInfo ci) {
        if (CoremodLightmap1122.any()) CoremodLightmap1122.finished(lightPixels, blockLightRedFlicker);
    }
}
