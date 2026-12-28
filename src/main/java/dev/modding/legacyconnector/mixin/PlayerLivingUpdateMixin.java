package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import dev.modding.legacyconnector.core.PlayerLivingUpdate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A player's legacy {@code LivingUpdateEvent} (1.7.10, 1.12.2), posted where they posted it: after the player's own start of tick
 * (noPhysics = isSpectator()) and before the living tick. A cancelled event skips only the living tick, as there. In {@code Player.tick},
 * not {@code LocalPlayer.tick}: a coremod's swapped onUpdate re-enters Player.tick for its super path, so this still runs once a tick.
 * See {@link PlayerLivingUpdate}.
 */
@Mixin(value = Player.class, priority = 1500)
public abstract class PlayerLivingUpdateMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;tick()V"), require = 0)
    private void legacyconnector$livingUpdate(Player self, Operation<Void> original) {
        if (PlayerLivingUpdate.post(self)) return;
        original.call(self);
    }
}
