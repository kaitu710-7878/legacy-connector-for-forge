package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.Input;
import net.minecraft.client.tutorial.Tutorial;
import net.minecraft.client.tutorial.TutorialStepInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import dev.modding.legacyconnector.v1_12_2.client.Tutorials1122;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A 1.12.2 mod's own tutorial step ({@code Tutorial.tutorialStep} set by the mod) is the tutorial's step, as in 1.12.2: while it is in place
 * the modern tutorial ticks it and hands it the player's input instead of its own step. Without one (or without a 1.12.2 mod asking for the
 * tutorial) the modern tutorial runs as it is.
 */
@Mixin(value = Tutorial.class, priority = 1500)
public abstract class TutorialLegacyStep1122Mixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/tutorial/TutorialStepInstance;tick()V"), require = 0)
    private void legacyconnector$tickStep(TutorialStepInstance step, Operation<Void> original) {
        if (Tutorials1122.modStep() != null) Tutorials1122.tick();
        else original.call(step);
    }

    @Inject(method = "onInput", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$input(Input input, CallbackInfo ci) {
        if (Tutorials1122.modStep() == null) return;
        Tutorials1122.input(input);
        ci.cancel();
    }

    @Inject(method = "onMouse", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$mouse(double dx, double dy, CallbackInfo ci) {
        if (Tutorials1122.modStep() == null) return;
        Tutorials1122.mouse(dx, dy);
        ci.cancel();
    }

    @Inject(method = "onLookAt", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$lookAt(ClientLevel level, HitResult hit, CallbackInfo ci) {
        if (Tutorials1122.modStep() == null) return;
        Tutorials1122.lookAt(level, hit);
        ci.cancel();
    }

    @Inject(method = "onDestroyBlock", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$destroyBlock(ClientLevel level, BlockPos pos, BlockState state, float stage, CallbackInfo ci) {
        if (Tutorials1122.modStep() == null) return;
        Tutorials1122.destroyBlock(level, pos, state, stage);
        ci.cancel();
    }

    @Inject(method = "onOpenInventory", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$openInventory(CallbackInfo ci) {
        if (Tutorials1122.modStep() == null) return;
        Tutorials1122.openedInventory();
        ci.cancel();
    }

    @Inject(method = "onGetItem", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$getItem(ItemStack stack, CallbackInfo ci) {
        if (Tutorials1122.modStep() == null) return;
        Tutorials1122.gotItem(stack);
        ci.cancel();
    }
}
