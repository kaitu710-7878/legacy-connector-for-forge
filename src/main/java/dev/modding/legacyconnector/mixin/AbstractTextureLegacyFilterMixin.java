package dev.modding.legacyconnector.mixin;

import net.minecraft.client.renderer.texture.AbstractTexture;
import dev.modding.legacyconnector.v1_7_10.client.LegacyTextureFilters;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A filter legacy code set on a texture survives the render type's {@code setFilter} (see {@link LegacyTextureFilters}). */
@Mixin(value = AbstractTexture.class, priority = 1500)
public abstract class AbstractTextureLegacyFilterMixin {
    @Inject(method = "setFilter", at = @At("TAIL"), require = 0)
    private void legacyconnector$keepLegacyFilter(boolean blur, boolean mipmap, CallbackInfo ci) {
        LegacyTextureFilters.reapply((AbstractTexture) (Object) this);
    }
}
