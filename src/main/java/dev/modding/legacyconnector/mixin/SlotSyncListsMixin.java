package dev.modding.legacyconnector.mixin;

import net.minecraft.core.NonNullList;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A legacy menu that overrides {@code addSlot} without calling super (1.16's {@code Container.addSlot} only numbered the slot and put it in
 * {@code inventorySlots}; a mod that synced its slots itself did the same) leaves 1.21.1's per-slot sync lists {@code lastSlots} and
 * {@code remoteSlots} shorter than {@code slots}, and opening the menu fails in {@code sendAllDataToRemote} (index out of bounds). The lists are
 * grown to the slot count, with empty stacks as {@code addSlot} would have put there, before vanilla indexes them. A menu whose slots all came
 * through {@code addSlot} costs one size compare.
 */
@Mixin(value = AbstractContainerMenu.class, priority = 1500)
abstract class SlotSyncListsMixin {
    @Shadow @Final public NonNullList<Slot> slots;
    @Shadow @Final private NonNullList<ItemStack> lastSlots;
    @Shadow @Final private NonNullList<ItemStack> remoteSlots;

    @Unique
    private void mcc$growSyncLists() {
        int n = slots.size();
        while (lastSlots.size() < n) lastSlots.add(ItemStack.EMPTY);
        while (remoteSlots.size() < n) remoteSlots.add(ItemStack.EMPTY);
    }

    @Inject(method = {"sendAllDataToRemote", "broadcastChanges", "broadcastFullState"}, at = @At("HEAD"), require = 0)
    private void mcc$growBeforeSync(CallbackInfo ci) {
        mcc$growSyncLists();
    }

    @Inject(method = {"setRemoteSlot", "setRemoteSlotNoCopy"}, at = @At("HEAD"), require = 0)
    private void mcc$growBeforeRemoteSlot(int slot, ItemStack stack, CallbackInfo ci) {
        mcc$growSyncLists();
    }
}
