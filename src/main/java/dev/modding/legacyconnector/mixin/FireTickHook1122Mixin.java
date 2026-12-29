package dev.modding.legacyconnector.mixin;

import net.minecraft.world.level.block.FireBlock;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesMore1122;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Coremod hook sites (generic, {@code CoremodSitesMore1122.FIRE_TICK}): 1.12.2 coremods answer the base delay of fire's scheduled tick ({@code BlockFire.tickRate}, 30) with a hook. A no-op without such a hook.
 */
@CoremodHook
@Mixin(value = FireBlock.class, priority = 1500)
public abstract class FireTickHook1122Mixin {
    @ModifyConstant(method = "getFireTickDelay", constant = @Constant(intValue = 30), require = 0)
    private static int legacyconnector$coremodFireTick(int value) {
        return CoremodSitesMore1122.FIRE_TICK.listed() ? CoremodSitesMore1122.fireTick(value) : value;
    }
}
