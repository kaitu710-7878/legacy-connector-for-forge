package dev.modding.legacyconnector.mixin;

import legacyconnector.v1_12_2.net.minecraft.item.ItemStack.CapabilityHolder;
import legacyconnector.v1_12_2.net.minecraft.item.ItemStack.CapabilityState;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemStack.class)
public abstract class ItemStackCapabilities1122Mixin implements CapabilityHolder {
    @Unique private CapabilityState legacyconnector$caps1122;
    @Unique private Object legacyconnector$view1122;

    @Override
    public CapabilityState legacyconnector$getCaps1122() {
        return legacyconnector$caps1122;
    }

    @Override
    public void legacyconnector$setCaps1122(CapabilityState state) {
        legacyconnector$caps1122 = state;
    }

    @Override
    public Object legacyconnector$getView1122() {
        return legacyconnector$view1122;
    }

    @Override
    public void legacyconnector$setView1122(Object view) {
        legacyconnector$view1122 = view;
    }

    @Inject(method = "copy", at = @At("RETURN"))
    private void legacyconnector$copyCaps1122(CallbackInfoReturnable<ItemStack> cir) {
        if (legacyconnector$caps1122 != null && !cir.getReturnValue().isEmpty()) {
            ((CapabilityHolder) (Object) cir.getReturnValue()).legacyconnector$setCaps1122(legacyconnector$caps1122.snapshot());
        }
    }
}
