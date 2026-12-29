package dev.modding.legacyconnector.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesModern1122b;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Coremod hook site (generic, {@code CoremodSitesModern1122b.Client.PARTY_RANGE}): 1.12.2 coremods answer the range around a playing jukebox in which
 * mobs dance ({@code RenderGlobal.setPartying}, 1.21's {@code LevelRenderer.notifyNearbyEntities}, its 3.0). A no-op without such a hook.
 */
@CoremodHook
@Mixin(value = LevelRenderer.class, priority = 1500)
public abstract class LevelRendererPartyHookModern1122bMixin {
    @ModifyConstant(method = "notifyNearbyEntities", constant = @Constant(doubleValue = 3.0D), require = 0)
    private double legacyconnector$coremodModernPartyRange(double value) {
        return CoremodSitesModern1122b.Client.PARTY_RANGE.listed() ? CoremodSitesModern1122b.Client.partyRange(value) : value;
    }
}
