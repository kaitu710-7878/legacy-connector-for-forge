package dev.modding.legacyconnector.core;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.OnDatapackSyncEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Drops any recipe whose serializer fails network encoding before recipes are synced to clients.
 */
public final class RecipeSyncGuard {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/Recipes");
    private static boolean registered;

    private RecipeSyncGuard() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        MinecraftForge.EVENT_BUS.addListener((OnDatapackSyncEvent e) -> clean(
                e.getPlayerList().getServer().getRecipeManager(),
                e.getPlayerList().getServer().registryAccess()));
    }

    private static final java.util.Set<Recipe<?>> KNOWN_VALID =
            java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    private static void clean(RecipeManager manager, RegistryAccess access) {
        java.util.Collection<Recipe<?>> all = manager.getRecipes();
        if (all.isEmpty()) return;
        List<Recipe<?>> keep = new ArrayList<>(all.size());
        List<String> dropped = new ArrayList<>();
        FriendlyByteBuf sharedBuf = new FriendlyByteBuf(Unpooled.buffer(4096));
        try {
            for (Recipe<?> recipe : all) {
                if (KNOWN_VALID.contains(recipe)) {
                    keep.add(recipe);
                    continue;
                }
                sharedBuf.clear();
                RuntimeException failure = failure(recipe, access, sharedBuf);
                if (failure == null) {
                    KNOWN_VALID.add(recipe);
                    keep.add(recipe);
                } else {
                    if (dropped.size() < 20) {
                        LOG.warn("Recipe {} (serializer {}) cannot be encoded: {}", recipe.getId(), serializerName(recipe), failure.toString());
                    }
                    dropped.add(recipe.getId().toString());
                }
            }
        } finally {
            sharedBuf.release();
        }
        if (dropped.isEmpty()) return;
        manager.replaceRecipes(keep);
        LOG.warn("Dropped {} recipe(s) that cannot be encoded: {}", dropped.size(), dropped);
    }

    static boolean sendable(Recipe<?> recipe, RegistryAccess access) {
        return failure(recipe, access) == null;
    }

    private static String serializerName(Recipe<?> recipe) {
        try {
            return String.valueOf(BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer()));
        } catch (RuntimeException e) {
            return "?";
        }
    }

    static RuntimeException failure(Recipe<?> recipe, RegistryAccess access) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(256));
        try {
            return failure(recipe, access, buf);
        } finally {
            buf.release();
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static RuntimeException failure(Recipe<?> recipe, RegistryAccess access, FriendlyByteBuf buf) {
        try {
            ((RecipeSerializer) recipe.getSerializer()).toNetwork(buf, recipe);
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }
}
