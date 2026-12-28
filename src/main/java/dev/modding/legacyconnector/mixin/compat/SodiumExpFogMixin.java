package dev.modding.legacyconnector.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import dev.modding.legacyconnector.core.glsl.ExpFogSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * PACK COMPAT (Sodium 0.8, checked against 0.8.13; mod id "sodium"; not legacy code): Sodium draws terrain with its own shaders, whose fog is its own copy of the
 * game's linear fog ({@code sodium:include/fog.glsl}, {@code _linearFog(fragColor, fragDistance, fogColor, fogStart, fogEnd)}) fed with the game's
 * shader fog. Rewritten as Sodium reads the file, so terrain draws legacy exponential fog as exactly as the game's shaders do ({@link ExpFogSource});
 * without the rewrite it would keep the linear look-alike while everything else draws the exponential fog. Does nothing without Sodium.
 */
@Pseudo
@Mixin(targets = {
        "net.caffeinemc.mods.sodium.client.gl.shader.ShaderLoader",
        "me.jellysquid.mods.sodium.client.gl.shader.ShaderLoader"
}, remap = false)
public abstract class SodiumExpFogMixin {
    private static final List<ExpFogSource.FogFunction> SODIUM = List.of(new ExpFogSource.FogFunction("_linearFog", 0, 1, 2, 3, 4));

    @ModifyReturnValue(method = "getShaderSource(Lnet/minecraft/resources/ResourceLocation;)Ljava/lang/String;", at = @At("RETURN"), remap = false,
            require = 0)
    private static String legacyconnector$expFog(String source, ResourceLocation name) {
        return ExpFogSource.transform(source, SODIUM);
    }
}
