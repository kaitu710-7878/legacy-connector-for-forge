package dev.modding.legacyconnector.mixin;

import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.item.CreativeModeTab;
import dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesClientGui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.7.10's creative inventory listed a tab again each time it was selected, by a click or by opening the screen ({@code setCurrentCreativeTab} ->
 * {@code displayAllReleventItems}); a legacy tab selected on the modern screen is built again before the screen reads its items
 * ({@link CoremodSitesClientGui#relistIfLegacyTab}). Modern tabs keep their cached contents.
 */
@Mixin(value = CreativeModeInventoryScreen.class, priority = 1500)
public abstract class CreativeTabRelistMixin {
    @Inject(method = "selectTab(Lnet/minecraft/world/item/CreativeModeTab;)V", at = @At("HEAD"), require = 0)
    private void legacyconnector$relistLegacyTab(CreativeModeTab tab, CallbackInfo ci) {
        CoremodSitesClientGui.relistIfLegacyTab(tab);
    }
}
