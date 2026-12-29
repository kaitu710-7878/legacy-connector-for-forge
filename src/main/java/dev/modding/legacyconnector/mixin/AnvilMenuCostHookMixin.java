package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.world.inventory.AnvilMenu;
import dev.modding.legacyconnector.v1_7_10.bridge.CoremodSites;
import org.spongepowered.asm.mixin.Mixin;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;

/**
 * Coremod hook site (generic, {@code CoremodSites.ANVIL_MAX_COST}): 1.7.10 coremods replaced the 40 levels above which {@code ContainerRepair.updateRepairOutput}
 * refuses a repair. A no-op without such a hook.
 */
@CoremodHook
@Mixin(value = AnvilMenu.class, priority = 1500)
public abstract class AnvilMenuCostHookMixin {
    @ModifyExpressionValue(method = "createResult", at = @At(value = "CONSTANT", args = "intValue=40"), require = 0)
    private int legacyconnector$coremodMaxCost(int cost) {
        return CoremodSites.ANVIL_MAX_COST.listed() ? CoremodSites.anvilMaxCost(cost) : cost;
    }
}
