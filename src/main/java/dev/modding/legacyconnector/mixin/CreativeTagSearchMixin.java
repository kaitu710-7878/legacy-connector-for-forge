package dev.modding.legacyconnector.mixin;

import java.util.HashSet;
import java.util.LinkedHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.searchtree.SearchRegistry;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.CreativeModeTabSearchRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Thousands of metadata variants share thousands of ore tags. Indexing every pair exhausts the heap. */
@Mixin(value = Minecraft.class, priority = 1500)
public abstract class CreativeTagSearchMixin {
    @ModifyArg(method = "createSearchTrees", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/searchtree/SearchRegistry;register(Lnet/minecraft/client/searchtree/SearchRegistry$Key;Lnet/minecraft/client/searchtree/SearchRegistry$TreeBuilderSupplier;)V"), index = 1, require = 0)
    private SearchRegistry.TreeBuilderSupplier<ItemStack> legacyconnector$indexTagsByItem(
            SearchRegistry.Key<ItemStack> key, SearchRegistry.TreeBuilderSupplier<ItemStack> builder) {
        if (!CreativeModeTabSearchRegistry.getTagSearchKeys().containsValue(key)) return builder;
        return stacks -> {
            var first = new LinkedHashMap<Item, ItemStack>();
            for (ItemStack stack : stacks) first.putIfAbsent(stack.getItem(), stack);
            if (first.size() == stacks.size()) return builder.apply(stacks);
            var index = builder.apply(java.util.List.copyOf(first.values()));
            return query -> {
                var matches = new HashSet<Item>();
                for (ItemStack stack : index.search(query)) matches.add(stack.getItem());
                if (matches.isEmpty()) return java.util.List.of();
                return stacks.stream().filter(stack -> matches.contains(stack.getItem())).toList();
            };
        };
    }
}
