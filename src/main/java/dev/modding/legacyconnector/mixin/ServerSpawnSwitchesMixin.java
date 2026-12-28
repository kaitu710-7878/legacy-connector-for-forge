package dev.modding.legacyconnector.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import dev.modding.legacyconnector.core.ServerSpawnSwitches;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The animals and villagers switches a legacy mod set on the server ({@link ServerSpawnSwitches}); a dedicated server answers from its properties itself. */
@Mixin(value = {MinecraftServer.class, DedicatedServer.class}, priority = 1500)
public abstract class ServerSpawnSwitchesMixin {
    @Inject(method = "isSpawningAnimals", at = @At("RETURN"), cancellable = true, require = 0)
    private void legacyconnector$animals(CallbackInfoReturnable<Boolean> cir) {
        boolean own = cir.getReturnValueZ(), now = ServerSpawnSwitches.animals((MinecraftServer) (Object) this, own);
        if (now != own) cir.setReturnValue(now);
    }

    @Inject(method = "areNpcsEnabled", at = @At("RETURN"), cancellable = true, require = 0)
    private void legacyconnector$npcs(CallbackInfoReturnable<Boolean> cir) {
        boolean own = cir.getReturnValueZ(), now = ServerSpawnSwitches.npcs((MinecraftServer) (Object) this, own);
        if (now != own) cir.setReturnValue(now);
    }
}
