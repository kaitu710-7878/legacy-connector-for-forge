package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.modding.legacyconnector.v1_12_2.bridge.EntityBridge1122;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesMore1122;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Coremod hook sites (generic, {@code CoremodSitesMore1122.ELYTRA_FLAG}, {@code ELYTRA_STACK}, {@code ELYTRA_UPDATE}, {@code TELEPORT_ALLOWED}, {@code ITEM_USE_FINISHED}, {@code ARMOR_PIECE_HIDDEN}): 1.12.2 coremods answer the elytra flag and the stack worn as an elytra, call a hook before the elytra update and when an item use finishes, send a random teleport back, and leave worn armour pieces out of the armour cover. A no-op without such a hook.
 */
@CoremodHook
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityHook1122Mixin {
    // The effect has already been installed or merged. Apply duration changes before sending the update packet.
    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;onEffectAdded(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)V"), require = 0)
    private void legacyconnector$effectAdded(MobEffectInstance effect, Entity source, CallbackInfoReturnable<Boolean> cir) {
        CoremodSitesMore1122.effectApplied((LivingEntity) (Object) this, effect, false);
    }

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;onEffectUpdated(Lnet/minecraft/world/effect/MobEffectInstance;ZLnet/minecraft/world/entity/Entity;)V"), require = 0)
    private void legacyconnector$effectMerged(MobEffectInstance effect, Entity source, CallbackInfoReturnable<Boolean> cir) {
        CoremodSitesMore1122.effectApplied((LivingEntity) (Object) this, effect, true);
    }

    @ModifyReturnValue(method = "getWaterSlowDown", at = @At("RETURN"), require = 0)
    private float legacyconnector$waterDrag(float value) {
        var hook = CoremodSitesMore1122.WATER_DRAG;
        if (!hook.active()) return value;
        var entity = EntityBridge1122.wrap((LivingEntity) (Object) this);
        return entity == null ? value : (float) hook.modify(0, value, entity);
    }

    @Inject(method = "updateFallFlying", at = @At("HEAD"), require = 0)
    private void legacyconnector$beforeFlight(CallbackInfo ci) {
        CoremodSitesMore1122.entityFires(CoremodSitesMore1122.ELYTRA_PRE, (LivingEntity) (Object) this);
    }

    @Inject(method = "updateFallFlying", at = @At("RETURN"), require = 0)
    private void legacyconnector$afterFlight(CallbackInfo ci) {
        CoremodSitesMore1122.entityFires(CoremodSitesMore1122.ELYTRA_POST, (LivingEntity) (Object) this);
    }

    @ModifyArg(method = "updateFallFlying", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setSharedFlag(IZ)V"), index = 1, require = 0)
    private boolean legacyconnector$coremodElytraFlag(boolean flag) {
        return CoremodSitesMore1122.ELYTRA_FLAG.listed() ? CoremodSitesMore1122.elytraFlag((LivingEntity) (Object) this, flag) : flag;
    }

    @WrapOperation(method = "updateFallFlying", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;getItemBySlot(Lnet/minecraft/world/entity/EquipmentSlot;)Lnet/minecraft/world/item/ItemStack;"), require = 0)
    private ItemStack legacyconnector$coremodElytraStack(LivingEntity self, EquipmentSlot slot, Operation<ItemStack> original) {
        ItemStack stack = original.call(self, slot);
        return CoremodSitesMore1122.ELYTRA_STACK.listed() && slot == EquipmentSlot.CHEST ? CoremodSitesMore1122.elytraStack(self, stack) : stack;
    }

    @Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;updateFallFlying()V"), require = 0)
    private void legacyconnector$coremodElytraUpdate(CallbackInfo ci) {
        if (CoremodSitesMore1122.ELYTRA_UPDATE.listed()) CoremodSitesMore1122.entityFires(CoremodSitesMore1122.ELYTRA_UPDATE, (LivingEntity) (Object) this);
    }

    @Inject(method = "randomTeleport", at = @At("HEAD"), require = 0)
    private void legacyconnector$coremodTeleportStart(double x, double y, double z, boolean particles, CallbackInfoReturnable<Boolean> cir) {
        if (CoremodSitesMore1122.TELEPORT_ALLOWED.listed()) CoremodSitesMore1122.teleportStart((LivingEntity) (Object) this);
    }

    @Inject(method = "randomTeleport", at = @At("RETURN"), require = 0)
    private void legacyconnector$coremodTeleportEnd(double x, double y, double z, boolean particles, CallbackInfoReturnable<Boolean> cir) {
        if (CoremodSitesMore1122.TELEPORT_ALLOWED.listed()) CoremodSitesMore1122.teleportEnd();
    }

    @WrapOperation(method = "randomTeleport", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;containsAnyLiquid(Lnet/minecraft/world/phys/AABB;)Z"), require = 0)
    private boolean legacyconnector$coremodTeleportAllowed(Level level, AABB box, Operation<Boolean> original) {
        // a hook that says no counts as a landing spot in liquid: the entity goes back to where it stood
        return original.call(level, box) || CoremodSitesMore1122.TELEPORT_ALLOWED.listed() && !CoremodSitesMore1122.teleportAllowed((LivingEntity) (Object) this);
    }

    @Inject(method = "completeUsingItem", at = @At("HEAD"), require = 0)
    private void legacyconnector$coremodItemUseFinished(CallbackInfo ci) {
        if (CoremodSitesMore1122.ITEM_USE_FINISHED.listed()) CoremodSitesMore1122.itemUseFinished((LivingEntity) (Object) this);
    }

    @WrapOperation(method = "getArmorCoverPercentage", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;isEmpty()Z"), require = 0)
    private boolean legacyconnector$coremodArmorPieceHidden(ItemStack stack, Operation<Boolean> original) {
        // 1.12.2's getArmorVisibility is a player method
        return original.call(stack) || CoremodSitesMore1122.ARMOR_PIECE_HIDDEN.listed() && (Object) this instanceof Player
                && CoremodSitesMore1122.armorPieceHidden((LivingEntity) (Object) this, stack);
    }
}
