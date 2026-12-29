package dev.modding.legacyconnector.mixin;

import net.minecraft.server.level.ServerPlayer;
import dev.modding.legacyconnector.v1_12_2.bridge.CoremodSites1122;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;

/**
 * Coremod hook sites (generic, {@code CoremodSites1122.EXHAUSTION_DIVE/SWIM/SPRINT/CROUCH/WALK}): 1.12.2 coremods that rework hunger put a hook at each
 * exhaustion call of {@code EntityPlayer.addMovementStat}; the hook answers the amount and is told which movement it is by the place. The modern method
 * has the same calls in another order (swimming, diving, in water, sprinting, crouching, walking). No-ops without hooks.
 */
@CoremodHook
@Mixin(value = net.minecraft.world.entity.player.Player.class, priority = 1500)
public abstract class PlayerMovementExhaustionHookMixin {
    private static final String CAUSE = "Lnet/minecraft/world/entity/player/Player;causeFoodExhaustion(F)V";

    @ModifyArg(method = "checkMovementStatistics", at = @At(value = "INVOKE", target = CAUSE, ordinal = 0), index = 0, require = 0)
    private float legacyconnector$coremodSwimming(float amount) {
        return legacyconnector$exhaust(CoremodSites1122.EXHAUSTION_SWIM, amount);
    }

    @ModifyArg(method = "checkMovementStatistics", at = @At(value = "INVOKE", target = CAUSE, ordinal = 1), index = 0, require = 0)
    private float legacyconnector$coremodDiving(float amount) {
        return legacyconnector$exhaust(CoremodSites1122.EXHAUSTION_DIVE, amount);
    }

    @ModifyArg(method = "checkMovementStatistics", at = @At(value = "INVOKE", target = CAUSE, ordinal = 2), index = 0, require = 0)
    private float legacyconnector$coremodInWater(float amount) {
        return legacyconnector$exhaust(CoremodSites1122.EXHAUSTION_SWIM, amount);
    }

    @ModifyArg(method = "checkMovementStatistics", at = @At(value = "INVOKE", target = CAUSE, ordinal = 3), index = 0, require = 0)
    private float legacyconnector$coremodSprinting(float amount) {
        return legacyconnector$exhaust(CoremodSites1122.EXHAUSTION_SPRINT, amount);
    }

    @ModifyArg(method = "checkMovementStatistics", at = @At(value = "INVOKE", target = CAUSE, ordinal = 4), index = 0, require = 0)
    private float legacyconnector$coremodCrouching(float amount) {
        return legacyconnector$exhaust(CoremodSites1122.EXHAUSTION_CROUCH, amount);
    }

    @ModifyArg(method = "checkMovementStatistics", at = @At(value = "INVOKE", target = CAUSE, ordinal = 5), index = 0, require = 0)
    private float legacyconnector$coremodWalking(float amount) {
        return legacyconnector$exhaust(CoremodSites1122.EXHAUSTION_WALK, amount);
    }

    private float legacyconnector$exhaust(dev.modding.legacyconnector.v1_7_10.bridge.CoremodSites.Site site, float amount) {
        return site.listed() && (Object) this instanceof ServerPlayer sp ? CoremodSites1122.exhaustion(site, sp, amount) : amount;
    }

    /** Coremod hook site (generic, {@code CoremodSitesGame1122.FLOWN}): the airborne branch's 25 cm test; the hooks see the move first. */
    @org.spongepowered.asm.mixin.injection.ModifyConstant(method = "checkMovementStatistics",
            constant = @org.spongepowered.asm.mixin.injection.Constant(intValue = 25), require = 0)
    private int legacyconnector$coremodFlown(int threshold, double dx, double dy, double dz) {
        if (dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesGame1122.FLOWN.listed() && (Object) this instanceof ServerPlayer sp) {
            dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesGame1122.flown(sp, dx, dy, dz);
        }
        return threshold;
    }
}
