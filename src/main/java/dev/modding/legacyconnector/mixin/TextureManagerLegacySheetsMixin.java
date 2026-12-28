package dev.modding.legacyconnector.mixin;

import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import dev.modding.legacyconnector.v1_7_10.client.LegacyGuiSheets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A legacy vanilla GUI sheet asked for by name is composed before the lookup finds nothing ({@link LegacyGuiSheets}). */
@Mixin(value = TextureManager.class, priority = 1500)
public abstract class TextureManagerLegacySheetsMixin {
    @Inject(method = "getTexture(Lnet/minecraft/resources/ResourceLocation;)Lnet/minecraft/client/renderer/texture/AbstractTexture;", at = @At("HEAD"), require = 0)
    private void legacyconnector$composeLegacySheet(ResourceLocation location, CallbackInfoReturnable<?> cir) {
        LegacyGuiSheets.ensure(location);
    }
}
