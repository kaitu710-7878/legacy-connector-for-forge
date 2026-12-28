package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.modding.legacyconnector.v1_12_2.bridge.EnchantmentGetters1122;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = EnchantmentHelper.class, priority = 1500)
public abstract class LivingEnchantmentGetters1122Mixin {
    @ModifyReturnValue(method = "getKnockbackBonus", at = @At("RETURN"), require = 0)
    private static int legacyconnector$knockback(int level, LivingEntity entity) {
        return EnchantmentGetters1122.level(entity, "knockback", level);
    }

    @ModifyReturnValue(method = "getMobLooting", at = @At("RETURN"), require = 0)
    private static int legacyconnector$looting(int level, LivingEntity entity) {
        return EnchantmentGetters1122.level(entity, "looting", level);
    }

    @ModifyReturnValue(method = "getFireAspect", at = @At("RETURN"), require = 0)
    private static int legacyconnector$fireAspect(int level, LivingEntity entity) {
        return EnchantmentGetters1122.level(entity, "fire_aspect", level);
    }

    @ModifyReturnValue(method = "getBlockEfficiency", at = @At("RETURN"), require = 0)
    private static int legacyconnector$efficiency(int level, LivingEntity entity) {
        return EnchantmentGetters1122.level(entity, "efficiency", level);
    }

    @ModifyReturnValue(method = "getFishingSpeedBonus", at = @At("RETURN"), require = 0)
    private static int legacyconnector$lure(int level, ItemStack rod) {
        return EnchantmentGetters1122.lure(rod, level);
    }

    @ModifyReturnValue(method = "getFishingLuckBonus", at = @At("RETURN"), require = 0)
    private static int legacyconnector$luck(int level, ItemStack rod) {
        return EnchantmentGetters1122.fishingLuck(rod, level);
    }
}
