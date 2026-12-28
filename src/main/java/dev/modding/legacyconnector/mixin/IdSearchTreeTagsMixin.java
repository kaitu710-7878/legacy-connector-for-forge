package dev.modding.legacyconnector.mixin;

import dev.modding.legacyconnector.core.client.SearchTags;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.client.searchtree.IdSearchTree;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** The creative search's tag index: a legacy item with thousands of subtypes and tags is indexed by each subtype's own names ({@link SearchTags}). */
@Mixin(value = IdSearchTree.class, priority = 1500)
public abstract class IdSearchTreeTagsMixin {
    @ModifyArg(method = "<init>", index = 1, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/searchtree/ResourceLocationSearchTree;create(Ljava/util/List;Ljava/util/function/Function;)Lnet/minecraft/client/searchtree/ResourceLocationSearchTree;"))
    private Function<Object, Stream<ResourceLocation>> legacyconnector$ownTags(Function<Object, Stream<ResourceLocation>> tags) {
        return SearchTags.limit(tags);
    }
}
