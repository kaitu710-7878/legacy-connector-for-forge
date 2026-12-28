package dev.modding.legacyconnector.mixin;

import com.google.gson.JsonElement;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;
import dev.modding.legacyconnector.core.emulation.LegacyEmulation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Legacy emulation (noCopper): recipes that make or use the game's copper items are left out of every reload. Recipes legacy pack
 * scripts removed (core/scripts/LegacyScripts) are left out too.
 */
@Mixin(value = RecipeManager.class, priority = 1500)
public abstract class RecipeManagerEmulationMixin {
    @Inject(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V", at = @At("RETURN"), require = 0)
    private void legacyconnector$recipesApplied(CallbackInfo ci) {
        dev.modding.legacyconnector.core.ReloadRecipes.applied((RecipeManager) (Object) this);
    }

    @ModifyVariable(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private Map<ResourceLocation, JsonElement> legacyconnector$filter(Map<ResourceLocation, JsonElement> recipes) {
        Map<ResourceLocation, JsonElement> kept = LegacyEmulation.NO_COPPER ? LegacyEmulation.filterRecipes(recipes) : recipes;
        return dev.modding.legacyconnector.core.scripts.LegacyScripts.filterRecipes(kept);
    }
}
