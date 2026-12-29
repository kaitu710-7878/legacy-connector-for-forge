package dev.modding.legacyconnector.mixin;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesModern1122;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Coremod hook sites (generic, {@code CoremodSitesModern1122}): 1.12.2 coremods answer the numbers of the server's vehicle move checks (the 100 of
 * "moved too quickly", the 0.0625 of the collision boxes, "moved wrongly" and the floating check) and the stack size a creative slot may hold. 1.21's
 * handleMoveVehicle keeps those numbers. A no-op without such a hook.
 */
@CoremodHook
@Mixin(value = ServerGamePacketListenerImpl.class, priority = 1500)
public abstract class ServerGamePacketListenerHookModern1122Mixin {
    @Shadow public ServerPlayer player;
    /** True while handleMoveVehicle asks noBlocksAround (the player's own floating check uses it too, with the game's number). */
    @Unique private boolean legacyconnector$vehicleFloatCheck;

    @ModifyExpressionValue(method = "handleMoveVehicle", at = @At(value = "CONSTANT", args = "doubleValue=100.0"), require = 0)
    private double legacyconnector$coremodModernVehicleSpeed(double value) {
        return CoremodSitesModern1122.VEHICLE_SPEED.listed() ? CoremodSitesModern1122.vehicleConstant(CoremodSitesModern1122.VEHICLE_SPEED, player, value) : value;
    }

    @ModifyExpressionValue(method = "handleMoveVehicle", at = @At(value = "CONSTANT", args = "doubleValue=0.0625"), require = 0)
    private double legacyconnector$coremodModernVehicleThreshold(double value) {
        return CoremodSitesModern1122.VEHICLE_THRESHOLD.listed() ? CoremodSitesModern1122.vehicleConstant(CoremodSitesModern1122.VEHICLE_THRESHOLD, player, value) : value;
    }

    @WrapOperation(method = "handleMoveVehicle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;noBlocksAround(Lnet/minecraft/world/entity/Entity;)Z"), require = 0)
    private boolean legacyconnector$coremodModernVehicleFloating(ServerGamePacketListenerImpl self, Entity entity, Operation<Boolean> original) {
        if (!CoremodSitesModern1122.VEHICLE_THRESHOLD.listed()) return original.call(self, entity);
        legacyconnector$vehicleFloatCheck = true;
        try {
            return original.call(self, entity);
        } finally {
            legacyconnector$vehicleFloatCheck = false;
        }
    }

    @ModifyExpressionValue(method = "noBlocksAround", at = @At(value = "CONSTANT", args = "doubleValue=0.0625"), require = 0)
    private double legacyconnector$coremodModernVehicleFloatBox(double value) {
        return legacyconnector$vehicleFloatCheck ? CoremodSitesModern1122.vehicleConstant(CoremodSitesModern1122.VEHICLE_THRESHOLD, player, value) : value;
    }

    @WrapOperation(method = "handleSetCreativeModeSlot", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;getMaxStackSize()I"), require = 0)
    private int legacyconnector$coremodModernCreativeLimit(ItemStack stack, Operation<Integer> original) {
        int value = original.call(stack);
        return CoremodSitesModern1122.CREATIVE_STACK_LIMIT.listed() ? CoremodSitesModern1122.creativeStackLimit(value) : value;
    }
}
