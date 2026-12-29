package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesModern1122;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Coremod hook sites (generic, {@code CoremodSitesModern1122.Client.VIEW_DISTANCE}, {@code CAMERA_CLIP}): 1.12.2 coremods answer the third person camera
 * distance (4.0) and the ray of its wall check in {@code EntityRenderer.orientCamera}; 1.21's {@code Camera.setup} and {@code getMaxZoom} keep both.
 * A no-op without such a hook.
 */
@CoremodHook
@Mixin(value = Camera.class, priority = 1500)
public abstract class CameraHookModern1122Mixin {
    @Shadow private Entity entity;

    @ModifyConstant(method = "setup", constant = @Constant(doubleValue = 4.0D), require = 0)
    private double legacyconnector$coremodModernViewDistance(double value, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) float partialTick) {
        return CoremodSitesModern1122.Client.VIEW_DISTANCE.listed()
                ? CoremodSitesModern1122.Client.viewDistance(entity, partialTick, (float) value) : value;
    }

    @WrapOperation(method = "getMaxZoom(D)D", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/BlockGetter;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"), require = 0)
    private BlockHitResult legacyconnector$coremodModernCameraClip(BlockGetter level, ClipContext context, Operation<BlockHitResult> original) {
        if (CoremodSitesModern1122.Client.CAMERA_CLIP.listed()) {
            BlockHitResult hit = CoremodSitesModern1122.Client.cameraClip(context);
            if (hit != null) return hit;
        }
        return original.call(level, context);
    }
}
