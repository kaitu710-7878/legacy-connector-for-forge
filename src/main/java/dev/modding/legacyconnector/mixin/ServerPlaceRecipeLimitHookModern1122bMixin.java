package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.recipebook.ServerPlaceRecipe;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesModern1122b;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Coremod hook site (generic, {@code CoremodSitesModern1122b.RECIPE_STACK_LIMIT}): 1.12.2 coremods answer the most items the recipe book puts in a grid
 * slot ({@code ServerRecipeBookHelper}'s 64, 1.21's {@code ServerPlaceRecipe.getStackSize}, both its {@link Integer#MAX_VALUE} constants). A no-op
 * without such a hook.
 */
@CoremodHook
@Mixin(value = ServerPlaceRecipe.class, priority = 1500)
public abstract class ServerPlaceRecipeLimitHookModern1122bMixin {
    @ModifyExpressionValue(method = "getStackSize", at = @At(value = "CONSTANT", args = "intValue=2147483647"), require = 0)
    private int legacyconnector$coremodModernRecipeStackLimit(int value) {
        return CoremodSitesModern1122b.RECIPE_STACK_LIMIT.listed() ? CoremodSitesModern1122b.recipeStackLimit(value) : value;
    }
}
