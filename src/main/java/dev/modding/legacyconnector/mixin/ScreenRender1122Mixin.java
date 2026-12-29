package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.client.gui.screens.Screen;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Coremod hook site (generic, {@code CoremodSitesRender1122.SCREEN_BACKGROUND}): 1.12.2 coremods answered the gradient colours of the darkened background
 * behind screens in a world (GuiScreen.drawWorldBackground). Here the same hooks answer vanilla's. A no-op without such hooks.
 */
@CoremodHook
@Mixin(value = Screen.class, priority = 1500)
public abstract class ScreenRender1122Mixin {
    @ModifyExpressionValue(method = "renderBackground(Lnet/minecraft/client/gui/GuiGraphics;)V", at = @At(value = "CONSTANT", args = "intValue=-1072689136"), require = 0)
    private int legacyconnector$coremodRender1122BackgroundTop(int value) {
        return CoremodSitesRender1122.SCREEN_BACKGROUND.listed() ? CoremodSitesRender1122.screenBackground(value, false) : value;
    }

    @ModifyExpressionValue(method = "renderBackground(Lnet/minecraft/client/gui/GuiGraphics;)V", at = @At(value = "CONSTANT", args = "intValue=-804253680"), require = 0)
    private int legacyconnector$coremodRender1122BackgroundBottom(int value) {
        return CoremodSitesRender1122.SCREEN_BACKGROUND.listed() ? CoremodSitesRender1122.screenBackground(value, true) : value;
    }
}
