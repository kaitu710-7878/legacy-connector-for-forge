package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Coremod hook sites (generic, {@code CoremodSitesRender1122}): 1.12.2 coremods drew item entities themselves, spaced a flat stack's copies and
 * counted them (RenderEntityItem.doRender, getModelCount). Here the same hooks reach vanilla's item entity renderer; the legacy RenderEntityItem draws
 * through it too. A no-op without such hooks.
 */
@CoremodHook
@Mixin(value = ItemEntityRenderer.class, priority = 1500)
public abstract class ItemEntityRendererRender1122Mixin {
    private static final String RENDER = "render(Lnet/minecraft/world/entity/item/ItemEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V";
    private static final String COPIES = "renderMultipleFromCount(Lnet/minecraft/client/renderer/entity/ItemRenderer;Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/item/ItemStack;Lnet/minecraft/client/resources/model/BakedModel;Z"
            + "Lnet/minecraft/util/RandomSource;)V";

    @Inject(method = RENDER, at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$coremodRender1122ItemEntity(ItemEntity entity, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light,
            CallbackInfo ci) {
        if (!CoremodSitesRender1122.ITEM_ENTITY_TAKEN.listed() && !CoremodSitesRender1122.ITEM_ENTITY_SPREAD.listed()
                && !CoremodSitesRender1122.ITEM_ENTITY_SPREAD_START.listed()) return;
        if (CoremodSitesRender1122.itemEntityDraw(entity, yaw, partialTick, pose, buffers, light)) {
            CoremodSitesRender1122.itemEntityDrawn();
            ci.cancel();
        }
    }

    @Inject(method = RENDER, at = @At("RETURN"), require = 0)
    private void legacyconnector$coremodRender1122ItemEntityEnd(ItemEntity entity, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light,
            CallbackInfo ci) {
        CoremodSitesRender1122.itemEntityDrawn();
    }
}
