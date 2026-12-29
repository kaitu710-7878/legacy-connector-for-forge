package legacyconnector.v1_12_2.net.minecraft.item.crafting;

import legacyconnector.v1_12_2.net.minecraft.block.Block;
import legacyconnector.v1_12_2.net.minecraft.item.Item;
import legacyconnector.v1_12_2.net.minecraft.item.ItemStack;
import dev.modding.legacyconnector.v1_12_2.bridge.RecipeBridge1122;

/** Legacy smelting registry: registrations become modern smelting recipes; one removed from {@link #getSmeltingList()} is left out. */
public class FurnaceRecipes {
    private static final FurnaceRecipes INSTANCE = new FurnaceRecipes();
    /** Input -> output of the registrations, vanilla's included (keys compare by identity, as legacy ItemStacks do). */
    private final java.util.Map<ItemStack, ItemStack> smeltingList = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>());

    /** Output -> experience of the mod registrations (the private vanilla map some mods reach by reflection or access transformer). */
    public final java.util.Map<ItemStack, Float> experienceList = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>());

    /** The input keys of the vanilla entries: modern recipes already, so never translated again. */
    private final java.util.Set<ItemStack> vanilla = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private final java.util.concurrent.atomic.AtomicBoolean seeded = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile int synced1710Count = -1;
    private static volatile Object mcc$cacheOwner;
    private static final java.util.Map<net.minecraft.world.item.Item, ModernSmelt> MCC$MODERN = new java.util.concurrent.ConcurrentHashMap<>();

    private record ModernSmelt(net.minecraft.world.item.ItemStack result, float experience) {
        static final ModernSmelt NONE = new ModernSmelt(net.minecraft.world.item.ItemStack.EMPTY, 0.0F);
    }

    public static FurnaceRecipes instance() {
        return INSTANCE;
    }

    public void addSmeltingRecipe(ItemStack input, ItemStack stack, float experience) {
        smeltingList.put(input, stack);
        experienceList.put(stack, experience);
        RecipeBridge1122.addSmelting(input, stack, experience);
    }

    public void addSmeltingRecipeForBlock(Block input, ItemStack stack, float experience) {
        addSmeltingRecipe(new ItemStack(input, 1, 32767), stack, experience);
    }

    public void addSmelting(Item input, ItemStack stack, float experience) {
        addSmeltingRecipe(new ItemStack(input, 1, 32767), stack, experience);
    }

    public ItemStack getSmeltingResult(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return ItemStack.EMPTY;
        Object[] s = RecipeBridge1122.smeltingFor(stack);
        if (s != null) return (ItemStack) s[1];
        seedVanilla();
        syncCrossVersion1710();
        synchronized (smeltingList) {
            for (var e : smeltingList.entrySet()) {
                ItemStack in = e.getKey();
                if (vanilla.contains(in) && in.getItem() == stack.getItem() && (in.getMetadata() == 32767 || in.getMetadata() == stack.getMetadata())) {
                    return e.getValue();
                }
            }
        }
        ModernSmelt modern = mcc$modernSmelting(stack);
        return modern.result().isEmpty() ? ItemStack.EMPTY : dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.fromModern(modern.result().copy());
    }

    public float getSmeltingExperience(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0.0F;
        Object[] s = RecipeBridge1122.smeltingFor(stack);
        if (s != null) return (Float) s[2];
        ItemStack r = getSmeltingResult(stack);
        Float xp = r.isEmpty() ? null : experienceList.get(r);
        if (xp != null) return xp;
        return mcc$modernSmelting(stack).experience();
    }

    public java.util.Map<ItemStack, ItemStack> getSmeltingList() {
        seedVanilla();
        syncCrossVersion1710();
        return smeltingList;
    }

    /**
     * Looks up smelting recipes in the active modern {@code RecipeManager} (covering 1.7.10 mods such as HBM, modern 1.20.1 mods,
     * data packs, and KubeJS) so 1.12.2 powered furnaces (e.g. IC2 Electric Furnace) can smelt any item smelt-able in a vanilla furnace.
     */
    private static ModernSmelt mcc$modernSmelting(ItemStack input) {
        if (input == null || input.isEmpty()) return ModernSmelt.NONE;
        net.minecraft.world.level.Level level = null;
        net.minecraft.world.item.crafting.RecipeManager manager = null;
        var server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            level = server.overworld();
            manager = server.getRecipeManager();
        } else if (net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) {
            level = ClientRecipeAccess.level();
            if (level != null) manager = level.getRecipeManager();
        }
        if (level == null || manager == null) return ModernSmelt.NONE;
        if (mcc$cacheOwner != manager) {
            MCC$MODERN.clear();
            mcc$cacheOwner = manager;
        }
        net.minecraft.world.item.ItemStack modern = dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.toModern(input);
        if (modern.isEmpty()) return ModernSmelt.NONE;
        final net.minecraft.world.level.Level queryLevel = level;
        final net.minecraft.world.item.crafting.RecipeManager queryManager = manager;
        return MCC$MODERN.computeIfAbsent(modern.getItem(), item -> {
            try {
                var in = new net.minecraft.world.SimpleContainer(new net.minecraft.world.item.ItemStack(item));
                return queryManager.getRecipeFor(net.minecraft.world.item.crafting.RecipeType.SMELTING, in, queryLevel)
                        .map(r -> new ModernSmelt(r.getResultItem(queryLevel.registryAccess()).copy(), r.getExperience()))
                        .orElse(ModernSmelt.NONE);
            } catch (RuntimeException e) {
                return ModernSmelt.NONE;
            }
        });
    }

    private static final class ClientRecipeAccess {
        static net.minecraft.world.level.Level level() {
            return net.minecraft.client.Minecraft.getInstance().level;
        }
    }

    /**
     * Mirrors 1.7.10 {@code FurnaceRecipes} entries (such as HBM ores) into this 1.12.2 smelting table as external entries
     * (marked in {@code vanilla} so {@link RecipeBridge1122} never re-emits duplicate data pack JSONs).
     */
    private void syncCrossVersion1710() {
        try {
            var recipes1710 = legacyconnector.v1_7_10.net.minecraft.item.crafting.FurnaceRecipes.smelting();
            java.util.Map<?, ?> list1710 = recipes1710.getSmeltingList();
            int size = list1710.size();
            if (size == synced1710Count) return;
            synced1710Count = size;
            for (var entry : list1710.entrySet()) {
                if (!(entry.getKey() instanceof legacyconnector.v1_7_10.net.minecraft.item.ItemStack in17)
                        || !(entry.getValue() instanceof legacyconnector.v1_7_10.net.minecraft.item.ItemStack out17)) continue;
                net.minecraft.world.item.ItemStack modernIn = legacyconnector.v1_7_10.net.minecraft.item.ItemStack.mcc$toModern(in17);
                net.minecraft.world.item.ItemStack modernOut = legacyconnector.v1_7_10.net.minecraft.item.ItemStack.mcc$toModern(out17);
                if (modernIn.isEmpty() || modernOut.isEmpty()) continue;
                ItemStack in112 = dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.fromModern(modernIn);
                if (in112.isEmpty() || listed(in112)) continue;
                ItemStack out112 = dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.fromModern(modernOut);
                if (out112.isEmpty()) continue;
                float xp = 0.0F;
                try {
                    xp = recipes1710.getSmeltingExperience(out17);
                } catch (RuntimeException ignored) {
                }
                smeltingList.put(in112, out112);
                experienceList.put(out112, xp);
                vanilla.add(in112);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // 1.7.10 runtime not initialized yet or unavailable
        }
    }

    /**
     * 1.12.2's table held the vanilla smelting recipes and mods copy it into their own machines (a powered furnace). Here those live in
     * the modern recipe manager, which does not exist while mods load, so the list is seeded with the 1.12.2 set on first use. The
     * entries only go into the map; they are not translated to recipes (vanilla has them).
     */
    private void seedVanilla() {
        // claimed without a lock: resolving the Blocks and Items fields may wait for another thread's class initialisation, which may
        // itself be reading this list (a lock here deadlocked chunk generation)
        if (!seeded.compareAndSet(false, true)) return;
        for (String[] r : new String[][] {
            // input kind, input field, input meta, output kind, output field, output meta, experience
            {"B", "SAND", "32767", "B", "GLASS", "0", "0.1"}, {"B", "IRON_ORE", "32767", "I", "IRON_INGOT", "0", "0.7"},
            {"B", "GOLD_ORE", "32767", "I", "GOLD_INGOT", "0", "1.0"}, {"B", "DIAMOND_ORE", "32767", "I", "DIAMOND", "0", "1.0"},
            {"B", "EMERALD_ORE", "32767", "I", "EMERALD", "0", "1.0"}, {"B", "LAPIS_ORE", "32767", "I", "DYE", "4", "0.2"},
            {"B", "COAL_ORE", "32767", "I", "COAL", "0", "0.1"}, {"B", "REDSTONE_ORE", "32767", "I", "REDSTONE", "0", "0.7"},
            {"B", "QUARTZ_ORE", "32767", "I", "QUARTZ", "0", "0.2"}, {"B", "LOG", "32767", "I", "COAL", "1", "0.15"},
            {"B", "LOG2", "32767", "I", "COAL", "1", "0.15"}, {"B", "NETHERRACK", "32767", "I", "NETHERBRICK", "0", "0.1"},
            {"B", "CLAY", "32767", "B", "HARDENED_CLAY", "0", "0.35"}, {"B", "CACTUS", "32767", "I", "DYE", "2", "0.2"},
            {"B", "COBBLESTONE", "32767", "B", "STONE", "0", "0.1"}, {"B", "STONEBRICK", "0", "B", "STONEBRICK", "2", "0.1"},
            {"B", "SPONGE", "1", "B", "SPONGE", "0", "0.15"}, {"I", "CLAY_BALL", "32767", "I", "BRICK", "0", "0.3"},
            {"I", "PORKCHOP", "32767", "I", "COOKED_PORKCHOP", "0", "0.35"}, {"I", "BEEF", "32767", "I", "COOKED_BEEF", "0", "0.35"},
            {"I", "CHICKEN", "32767", "I", "COOKED_CHICKEN", "0", "0.35"}, {"I", "MUTTON", "32767", "I", "COOKED_MUTTON", "0", "0.35"},
            {"I", "RABBIT", "32767", "I", "COOKED_RABBIT", "0", "0.35"}, {"I", "FISH", "0", "I", "COOKED_FISH", "0", "0.35"},
            {"I", "FISH", "1", "I", "COOKED_FISH", "1", "0.35"}, {"I", "POTATO", "32767", "I", "BAKED_POTATO", "0", "0.35"},
            {"I", "CHORUS_FRUIT", "32767", "I", "CHORUS_FRUIT_POPPED", "0", "0.1"},
        }) {
            try {
                ItemStack in = stack(r[0], r[1], Integer.parseInt(r[2]));
                ItemStack out = stack(r[3], r[4], Integer.parseInt(r[5]));
                if (in.isEmpty() || out.isEmpty()) continue;
                smeltingList.put(in, out);
                experienceList.put(out, Float.parseFloat(r[6]));
                vanilla.add(in);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // an entry the host cannot resolve is left out
            }
        }
        seedModern();
    }

    /**
     * The game's own smelting recipes for what 1.12 did not have (deepslate and copper ores, raw ores, wood, ancient debris...), from the
     * shared vanilla-pack reader (tag ingredients expanded): a mod's powered furnace copies this list once, while mods load.
     */
    private void seedModern() {
        try {
            for (var e : dev.modding.legacyconnector.core.ModernSmelting.entries()) {
                ItemStack in = modern(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.input()).toString());
                if (in.isEmpty() || listed(in)) continue;
                ItemStack out = modern(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.result().getItem()).toString());
                if (out.isEmpty()) continue;
                out.setCount(e.result().getCount());
                smeltingList.put(in, out);
                experienceList.put(out, e.experience());
                vanilla.add(in);
            }
        } catch (RuntimeException | LinkageError e) {
            // without the vanilla pack the 1.12 entries stay
        }
    }

    /** The legacy stack of a modern item id (empty for none). */
    private static ItemStack modern(String id) {
        if (id == null) return ItemStack.EMPTY;
        var rl = net.minecraft.resources.ResourceLocation.tryParse(id);
        if (rl == null) return ItemStack.EMPTY;
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(rl);
        if (item == net.minecraft.world.item.Items.AIR) return ItemStack.EMPTY;
        return dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.fromModern(new net.minecraft.world.item.ItemStack(item));
    }

    /** Whether an input of the list already takes this stack. */
    private boolean listed(ItemStack stack) {
        synchronized (smeltingList) {
            for (ItemStack in : smeltingList.keySet()) {
                if (in.getItem() == stack.getItem() && (in.getMetadata() == 32767 || in.getMetadata() == stack.getMetadata())) return true;
            }
        }
        return false;
    }

    private static ItemStack stack(String kind, String field, int meta) throws ReflectiveOperationException {
        if (kind.equals("B")) {
            return new ItemStack((Block) legacyconnector.v1_12_2.net.minecraft.init.Blocks.class.getField(field).get(null), 1, meta);
        }
        return new ItemStack((Item) legacyconnector.v1_12_2.net.minecraft.init.Items.class.getField(field).get(null), 1, meta);
    }
}
