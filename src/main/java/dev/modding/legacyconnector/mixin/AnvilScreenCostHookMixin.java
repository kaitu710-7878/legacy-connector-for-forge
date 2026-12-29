package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import dev.modding.legacyconnector.v1_7_10.bridge.CoremodSites;
import org.spongepowered.asm.mixin.Mixin;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;

/**
 * Coremod hook site (generic, {@code CoremodSites.ANVIL_MAX_COST}): the "Too Expensive!" limit of the anvil screen ({@code GuiRepair}), which 1.7.10 coremods
 * replaced together with the container's. A no-op without such a hook.
 */
@CoremodHook
@Mixin(value = AnvilScreen.class, priority = 1500)
public abstract class AnvilScreenCostHookMixin {
    @ModifyExpressionValue(method = "renderLabels", at = @At(value = "CONSTANT", args = "intValue=40"), require = 0)
    private int legacyconnector$coremodMaxCost(int cost) {
        return CoremodSites.ANVIL_MAX_COST.listed() ? CoremodSites.anvilMaxCost(cost) : cost;
    }
}
