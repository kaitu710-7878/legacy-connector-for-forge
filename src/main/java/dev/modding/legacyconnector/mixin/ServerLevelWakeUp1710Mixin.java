package dev.modding.legacyconnector.mixin;

import net.minecraft.server.level.ServerLevel;
import dev.modding.legacyconnector.v1_7_10.dimension.DimensionTime1710;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** After a night slept through, a 1.7.10 dimension's provider resets the weather and may move its own clock (DimensionTime1710). */
@Mixin(value = ServerLevel.class, priority = 1500)
public abstract class ServerLevelWakeUp1710Mixin {
    @Inject(method = "wakeUpAllPlayers", at = @At("TAIL"), require = 0)
    private void legacyconnector$providerWakeUp(CallbackInfo callback) {
        DimensionTime1710.wokeUp((ServerLevel) (Object) this);
    }
}
