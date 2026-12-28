package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import dev.modding.legacyconnector.core.client.TranslatedRenderGuard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A translated mod's block entity renderer that throws is left out instead of crashing the game ({@link TranslatedRenderGuard}). */
@Mixin(value = BlockEntityRenderDispatcher.class, priority = 1500)
public abstract class BlockEntityRenderGuardMixin {
    @WrapOperation(method = "setupAndRender", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V"))
    private static void legacyconnector$guardTranslatedRenderer(BlockEntityRenderer<?> renderer, BlockEntity be, float partialTick, PoseStack pose,
            MultiBufferSource buffers, int light, int overlay, Operation<Void> original) {
        TranslatedRenderGuard.render(renderer, pose, () -> original.call(renderer, be, partialTick, pose, buffers, light, overlay));
    }
}
