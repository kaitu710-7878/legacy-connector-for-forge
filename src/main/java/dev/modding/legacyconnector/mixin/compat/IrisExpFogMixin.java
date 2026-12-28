package dev.modding.legacyconnector.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.modding.legacyconnector.core.glsl.ExpFogSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * PACK COMPAT (Iris 1.8, checked against 1.8.14; mod id "iris"; not legacy code): a shader pack reads the fog equation as OptiFine's uniforms
 * {@code fogMode} and {@code fogDensity}, which Iris computes from one captured density ({@code CapturedRenderingState.getFogDensity}: below 0
 * {@code GL_LINEAR}, else {@code GL_EXP2} of that density; its fallback programs read it the same way), set by Iris at the start of each vanilla fog
 * setup. Under OptiFine a legacy mod's {@code fogMode(GL_EXP2)} + {@code fogDensity(d)} reached the pack as exactly that, so while the shader fog
 * carries a legacy GL_EXP2 fog ({@link ExpFogSource#exp2Density}) the captured density answers it. Iris's uniforms have no GL_EXP, so a legacy
 * GL_EXP fog stays the linear look-alike in {@code fogStart}/{@code fogEnd}. Does nothing without Iris.
 */
@Pseudo
@Mixin(targets = {
        "net.irisshaders.iris.uniforms.CapturedRenderingState",
        "net.coderbot.iris.uniforms.CapturedRenderingState"
}, remap = false)
public abstract class IrisExpFogMixin {
    @ModifyReturnValue(method = "getFogDensity()F", at = @At("RETURN"), remap = false, require = 0)
    private float legacyconnector$exp2Density(float density) {
        float legacy = ExpFogSource.exp2Density(RenderSystem.getShaderFogStart(), RenderSystem.getShaderFogEnd());
        return Float.isNaN(legacy) ? density : legacy;
    }
}
