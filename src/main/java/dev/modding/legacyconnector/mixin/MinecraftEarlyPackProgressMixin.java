package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.PackRepository;
import dev.modding.legacyconnector.v1_12_2.client.EarlyPackProgress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The initial pack open runs before NeoForge creates its loading overlay. */
@Mixin(value = Minecraft.class, priority = 1500)
public abstract class MinecraftEarlyPackProgressMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/packs/repository/PackRepository;openAllSelected()Ljava/util/List;"), require = 0)
    private List<PackResources> legacyconnector$openInitialPacks(PackRepository repository, Operation<List<PackResources>> original) {
        EarlyPackProgress.begin();
        try {
            return original.call(repository);
        } finally {
            EarlyPackProgress.end();
        }
    }
}
