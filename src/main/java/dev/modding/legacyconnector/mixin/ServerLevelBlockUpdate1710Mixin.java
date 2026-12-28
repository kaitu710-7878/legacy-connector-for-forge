package dev.modding.legacyconnector.mixin;

import legacyconnector.v1_7_10.net.minecraft.world.World;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ServerLevel.class, priority = 1500)
public abstract class ServerLevelBlockUpdate1710Mixin {
    @Inject(method = "sendBlockUpdated", at = @At("HEAD"), require = 0)
    private void legacyconnector$blockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags, CallbackInfo ci) {
        World.mcc$blockUpdated((Level) (Object) this, pos);
        dev.modding.legacyconnector.v1_12_2.bridge.WorldEvents1122.blockUpdated((Level) (Object) this, pos, oldState, newState, flags);
    }
}
