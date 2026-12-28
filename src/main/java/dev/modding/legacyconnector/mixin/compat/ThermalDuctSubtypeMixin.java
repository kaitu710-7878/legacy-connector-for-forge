package dev.modding.legacyconnector.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import legacyconnector.v1_12_2.net.minecraft.item.ItemStack;
import dev.modding.legacyconnector.compat.thermaldynamics.DuctSubtype1122;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Prevent a premature registration probe from adding NBT to the shared empty stack. */
@Pseudo
@Mixin(targets = "cofh.thermaldynamics.duct.DuctItem", remap = false)
public abstract class ThermalDuctSubtypeMixin {
    @WrapOperation(method = {"getDenseItemStack", "getVacuumItemStack"},
            at = @At(value = "INVOKE", target = "Llegacyconnector/v1_12_2/net/minecraft/item/ItemStack;copy()Llegacyconnector/v1_12_2/net/minecraft/item/ItemStack;", remap = false),
            require = 0, remap = false)
    private ItemStack legacyconnector$copyForSubtypeProbe(ItemStack stack, Operation<ItemStack> original) {
        return stack.isEmpty() ? DuctSubtype1122.copy(stack) : original.call(stack);
    }
}
