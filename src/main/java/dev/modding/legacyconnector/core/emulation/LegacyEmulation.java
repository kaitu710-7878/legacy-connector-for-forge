package dev.modding.legacyconnector.core.emulation;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.BlastingRecipe;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.structure.templatesystem.RuleTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.server.ServerLifecycleHooks;
import dev.modding.legacyconnector.core.LegacyConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Legacy emulation mode ({@code legacyEmulation.*} in legacyconnector.properties): vanilla 1.21 features that 1.7.10 and 1.12.2 did not
 * have, turned back the way those versions played. Everything is keyed on the game's own extension points and the common {@code c:} tags,
 * so it covers modern mods' ores and world generation the same way as vanilla's:
 * <ul>
 * <li>{@code noRawOres}: an ore that drops a raw material ({@code c:raw_materials}) drops itself instead (one, as the old iron and gold ores),
 * and smelts into what its raw material smelted into when no recipe already smelts it ({@code c:ores/<m>} paired with
 * {@code c:raw_materials/<m>}). The raw ore blocks of ore veins become ore.</li>
 * <li>{@code noDeepslate}: world generation makes stone where it made deepslate (the overworld's surface rule, features, ore veins) and the
 * ore of the stone layer where it made a deepslate ore. An ore that only exists as a deepslate ore keeps it, now in stone. Structures
 * (ancient cities, trial chambers) are left as they are.</li>
 * <li>{@code noTuff}: no tuff blobs or tuff in ore veins.</li>
 * <li>{@code noCopper}: the game's copper: no copper ores or veins, no recipes that make or use its copper items, no copper in loot, none
 * in the creative tabs. Mods' own copper stays.</li>
 * </ul>
 * Read once per session (changes need a restart); new chunks only.
 */
public final class LegacyEmulation {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/LegacyEmulation");

    public static final boolean ENABLED = LegacyConfig.legacyEmulation();
    public static final boolean NO_RAW_ORES = ENABLED && LegacyConfig.legacyEmulation("noRawOres");
    public static final boolean NO_DEEPSLATE = ENABLED && LegacyConfig.legacyEmulation("noDeepslate");
    public static final boolean NO_TUFF = ENABLED && LegacyConfig.legacyEmulation("noTuff");
    public static final boolean NO_COPPER = ENABLED && LegacyConfig.legacyEmulation("noCopper");
    /** Something of world generation changes. */
    public static final boolean WORLDGEN = NO_RAW_ORES || NO_DEEPSLATE || NO_TUFF || NO_COPPER;

    private LegacyEmulation() {}

    public static void init() {
        // the ore texture pass also serves Programmer Art without the mode
        if (net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) OreTextureSweep.register();
        if (!ENABLED) return;
        LOG.info("Legacy emulation: raw ores {}, deepslate {}, tuff {}, vanilla copper {}", NO_RAW_ORES ? "off" : "on",
                NO_DEEPSLATE ? "off" : "on", NO_TUFF ? "off" : "on", NO_COPPER ? "off" : "on");
        if (NO_RAW_ORES) {
            MinecraftForge.EVENT_BUS.addListener((ServerAboutToStartEvent e) -> addOreSmelting(e.getServer()));
            MinecraftForge.EVENT_BUS.addListener((TagsUpdatedEvent e) -> {
                if (e.getUpdateCause() != TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) return;
                MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
                if (server != null) addOreSmelting(server);
            });
        }
    }

    // ---------------------------------------------------------------- structures

    private static final ThreadLocal<int[]> STRUCTURE_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    /** Around a structure's placement in a chunk: what structures place is never changed. */
    public static void enterStructure() {
        STRUCTURE_DEPTH.get()[0]++;
    }

    public static void exitStructure() {
        int[] d = STRUCTURE_DEPTH.get();
        if (d[0] > 0) d[0]--;
    }

    public static boolean inStructure() {
        return STRUCTURE_DEPTH.get()[0] > 0;
    }

    // ---------------------------------------------------------------- block states of world generation

    /** Marker: the block is not placed (the block already there stays). */
    public static final BlockState SKIP = Blocks.VOID_AIR.defaultBlockState();

    /**
     * What world generation places instead of {@code s} outside structures: {@code s} itself, another state, or {@link #SKIP}.
     * {@code noise}: the state comes from the terrain noise (ore veins), where nothing can be skipped.
     */
    public static BlockState generated(BlockState s, boolean noise) {
        if (s == null) return null;
        Block b = s.getBlock();
        if (b == Blocks.STONE || b == Blocks.AIR || b == Blocks.WATER || b == Blocks.LAVA) return s;
        if (NO_RAW_ORES) {
            if (b == Blocks.RAW_IRON_BLOCK) s = Blocks.DEEPSLATE_IRON_ORE.defaultBlockState();
            else if (b == Blocks.RAW_COPPER_BLOCK) s = Blocks.COPPER_ORE.defaultBlockState();
            else if (b == Blocks.RAW_GOLD_BLOCK) s = Blocks.GOLD_ORE.defaultBlockState();
            b = s.getBlock();
        }
        if (NO_COPPER && isVanillaCopperGen(b)) return noise ? Blocks.GRANITE.defaultBlockState() : SKIP;
        if (NO_TUFF && b == Blocks.TUFF) return noise ? Blocks.STONE.defaultBlockState() : SKIP;
        if (NO_DEEPSLATE) {
            if (b == Blocks.DEEPSLATE) return Blocks.STONE.defaultBlockState();
            Block c = stoneCounterpart(b);
            if (c != null) return c.withPropertiesOf(s);
        }
        return s;
    }

    /** The surface rule's state: only the deepslate layer (and deepslate ores) change, biome surfaces stay. */
    public static BlockState surface(BlockState s) {
        if (!NO_DEEPSLATE || s == null) return s;
        Block b = s.getBlock();
        if (b == Blocks.DEEPSLATE) return Blocks.STONE.defaultBlockState();
        if (b == Blocks.STONE || b == Blocks.AIR || b == Blocks.WATER) return s;
        Block c = stoneCounterpart(b);
        return c != null ? c.withPropertiesOf(s) : s;
    }

    private static boolean isVanillaCopperGen(Block b) {
        return b == Blocks.COPPER_ORE || b == Blocks.DEEPSLATE_COPPER_ORE || b == Blocks.RAW_COPPER_BLOCK;
    }

    private static final Map<Block, Block> COUNTERPARTS = new ConcurrentHashMap<>();

    /**
     * The stone-layer ore of a deepslate ore (any mod): {@code ns:deepslate_x} / {@code ns:x_deepslate...} without the deepslate part, if
     * that block exists. Null for blocks that are no deepslate ore or have no stone-layer ore.
     */
    public static Block stoneCounterpart(Block b) {
        Block c = COUNTERPARTS.get(b);
        if (c == null) {
            c = findCounterpart(b);
            COUNTERPARTS.put(b, c == null ? Blocks.AIR : c);
        }
        return c == Blocks.AIR ? null : c;
    }

    private static Block findCounterpart(Block b) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(b);
        String p = id.getPath();
        if (!p.contains("deepslate") || b == Blocks.DEEPSLATE) return null;
        boolean ore = b.builtInRegistryHolder().is(Tags.Blocks.ORES) || b.builtInRegistryHolder().is(Tags.Blocks.ORES_IN_GROUND_DEEPSLATE)
                || p.contains("ore");
        if (!ore) return null;
        for (String candidate : new String[] {p.replace("deepslate_", ""), p.replace("_deepslate", ""), p.replace("deepslate", "stone")}) {
            if (candidate.equals(p) || candidate.isEmpty()) continue;
            Optional<Block> found = BuiltInRegistries.BLOCK.getOptional(new ResourceLocation(id.getNamespace(), candidate));
            if (found.isPresent() && found.get() != b && found.get() != Blocks.AIR) return found.get();
        }
        return null;
    }

    // ---------------------------------------------------------------- ore features

    private static final Map<OreConfiguration, List<OreConfiguration.TargetBlockState>> TARGETS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final RuleTest STONE_REPLACEABLES = new TagMatchTest(BlockTags.STONE_ORE_REPLACEABLES);

    /**
     * The targets an ore feature uses: tuff and vanilla copper dropped, and an ore with only a deepslate target also placed in stone (as its
     * stone-layer ore, else as the deepslate ore itself).
     */
    public static List<OreConfiguration.TargetBlockState> targets(OreConfiguration config) {
        return targets(config, config.targetStates);
    }

    public static List<OreConfiguration.TargetBlockState> targets(OreConfiguration config, List<OreConfiguration.TargetBlockState> in) {
        if (!WORLDGEN || in == null || in.isEmpty()) return in;
        if (in != config.targetStates) return adjust(in);
        List<OreConfiguration.TargetBlockState> cached = TARGETS.get(config);
        if (cached == null) {
            cached = adjust(in);
            TARGETS.put(config, cached);
        }
        return cached;
    }

    private static List<OreConfiguration.TargetBlockState> adjust(List<OreConfiguration.TargetBlockState> in) {
        RandomSource random = RandomSource.create(0);
        List<OreConfiguration.TargetBlockState> out = new ArrayList<>(in.size() + 2);
        List<OreConfiguration.TargetBlockState> deepOnly = new ArrayList<>();
        boolean stone = false;
        boolean changed = false;
        for (OreConfiguration.TargetBlockState t : in) {
            Block b = t.state.getBlock();
            if ((NO_TUFF && b == Blocks.TUFF) || (NO_COPPER && isVanillaCopperGen(b))) {
                changed = true;
                continue;
            }
            out.add(t);
            if (!NO_DEEPSLATE) continue;
            try {
                if (t.target.test(Blocks.STONE.defaultBlockState(), random)) stone = true;
                else if (t.target.test(Blocks.DEEPSLATE.defaultBlockState(), random)) deepOnly.add(t);
            } catch (RuntimeException e) {
                stone = true; // a rule test that needs more than a state: leave the feature as it is
            }
        }
        if (NO_DEEPSLATE && !stone) {
            for (OreConfiguration.TargetBlockState t : deepOnly) {
                Block c = stoneCounterpart(t.state.getBlock());
                out.add(OreConfiguration.target(STONE_REPLACEABLES, c != null ? c.withPropertiesOf(t.state) : t.state));
                changed = true;
            }
        }
        return changed ? List.copyOf(out) : in;
    }

    // ---------------------------------------------------------------- items

    private static volatile Set<Item> copperItems;

    /** The game's own copper items (minecraft:*copper*: ingot, raw copper, ores, blocks, bulbs, doors, ...). */
    public static boolean isVanillaCopper(Item item) {
        Set<Item> set = copperItems;
        if (set == null) {
            Set<Item> s = new HashSet<>();
            for (var e : BuiltInRegistries.ITEM.entrySet()) {
                ResourceLocation id = e.getKey().location();
                if (id.getNamespace().equals("minecraft") && id.getPath().contains("copper")) s.add(e.getValue());
            }
            copperItems = set = s;
        }
        return set.contains(item);
    }

    private static volatile Set<String> copperIds;

    private static Set<String> copperIds() {
        Set<String> ids = copperIds;
        if (ids == null) {
            Set<String> s = new HashSet<>();
            for (ResourceLocation id : BuiltInRegistries.ITEM.keySet()) {
                if (id.getNamespace().equals("minecraft") && id.getPath().contains("copper")) {
                    s.add(id.toString());
                }
            }
            copperIds = ids = s;
        }
        return ids;
    }

    /** A raw material an ore drops instead of itself. */
    public static boolean isRawOre(ItemStack stack) {
        if (stack.is(Tags.Items.RAW_MATERIALS)) return true;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id.getPath().startsWith("raw_") && !(stack.getItem() instanceof net.minecraft.world.item.BlockItem);
    }

    /** Creative tabs: no vanilla copper; no raw materials (and the game's raw ore blocks) without raw ores. */
    public static void onBuildTab(BuildCreativeModeTabContentsEvent event) {
        if (!NO_COPPER && !NO_RAW_ORES) return;
        List<ItemStack> toRemove = new ArrayList<>();
        for (var entry : event.getEntries()) if (hidden(entry.getKey())) toRemove.add(entry.getKey());
        for (ItemStack s : toRemove) {
            try {
                event.getEntries().remove(s);
            } catch (RuntimeException e) {
                LOG.debug("creative tab {}: {} not removed", event.getTabKey().location(), s);
            }
        }
    }

    private static boolean hidden(ItemStack stack) {
        if (NO_COPPER && isVanillaCopper(stack.getItem())) return true;
        if (!NO_RAW_ORES) return false;
        Item i = stack.getItem();
        return i == Items.RAW_IRON_BLOCK || i == Items.RAW_GOLD_BLOCK || i == Items.RAW_COPPER_BLOCK || stack.is(Tags.Items.RAW_MATERIALS);
    }

    // ---------------------------------------------------------------- recipes

    /** The game's copper items that have a common tag, and that tag: an ingredient naming the item takes the tag instead. */
    private static final Map<String, String> COPPER_TAGS = Map.of(
            "minecraft:copper_ingot", "c:ingots/copper",
            "minecraft:raw_copper", "c:raw_materials/copper",
            "minecraft:copper_block", "c:storage_blocks/copper",
            "minecraft:raw_copper_block", "c:storage_blocks/raw_copper",
            "minecraft:copper_ore", "c:ores/copper",
            "minecraft:deepslate_copper_ore", "c:ores/copper");
    /** Keys whose value is what a recipe makes, not what it takes. */
    private static final Set<String> RESULT_KEYS = Set.of("result", "results", "output", "outputs");

    /**
     * The recipe files of a reload without the game's copper: a recipe that makes one of its copper items is left out; one that takes copper
     * takes the common tag instead ({@code c:ingots/copper}, ...), so the spyglass, lightning rod, brush and mods' recipes work with any
     * mod's copper. A recipe that takes a copper item without a common tag (cut copper, bulbs) is left out.
     */
    public static Map<ResourceLocation, JsonElement> filterRecipes(Map<ResourceLocation, JsonElement> recipes) {
        if (!NO_COPPER || recipes == null) return recipes;
        Set<String> ids = copperIds();
        Map<ResourceLocation, JsonElement> out = new LinkedHashMap<>(recipes.size());
        int dropped = 0, converted = 0;
        for (var e : recipes.entrySet()) {
            JsonElement json = e.getValue();
            if (!mentions(json, ids, false)) {
                out.put(e.getKey(), json);
                continue;
            }
            if (makesCopper(json, ids)) {
                dropped++;
                continue;
            }
            JsonElement copy = json.deepCopy();
            boolean[] unusable = {false};
            JsonElement rewritten = toTags(copy, ids, unusable);
            if (unusable[0]) {
                dropped++;
            } else {
                out.put(e.getKey(), rewritten);
                converted++;
            }
        }
        if (dropped + converted > 0) {
            LOG.info("Legacy emulation: {} recipe(s) take the copper tags instead of the game's copper, {} with the game's copper left out", converted, dropped);
        }
        return out;
    }

    /** Whether the recipe's result names one of the game's copper items. */
    private static boolean makesCopper(JsonElement json, Set<String> ids) {
        if (!(json instanceof JsonObject o)) return false;
        for (String key : RESULT_KEYS) if (o.has(key) && mentions(o.get(key), ids, false)) return true;
        return false;
    }

    /** The ingredients with copper items as their common tags; flags {@code unusable} for copper it cannot express as a tag. */
    private static JsonElement toTags(JsonElement json, Set<String> ids, boolean[] unusable) {
        if (json instanceof JsonPrimitive p) {
            if (p.isString() && ids.contains(p.getAsString())) {
                // a bare id in a format we do not know (a custom serializer's field): cannot tell how to name a tag there
                unusable[0] = true;
            }
            return json;
        }
        if (json instanceof JsonArray a) {
            for (int i = 0; i < a.size(); i++) a.set(i, toTags(a.get(i), ids, unusable));
            return a;
        }
        if (json instanceof JsonObject o) {
            if (o.has("item") && o.get("item").isJsonPrimitive()) {
                String item = o.get("item").getAsString();
                if (ids.contains(item)) {
                    String tag = COPPER_TAGS.get(item);
                    if (tag == null) {
                        unusable[0] = true;
                        return o;
                    }
                    o.remove("item");
                    o.addProperty("tag", tag);
                }
            }
            for (var e : o.entrySet()) {
                if (e.getKey().equals("neoforge:conditions") || e.getKey().equals("conditions") || e.getKey().equals("item")) continue;
                e.setValue(toTags(e.getValue(), ids, unusable));
            }
        }
        return json;
    }

    private static boolean mentions(JsonElement json, Set<String> ids, boolean unused) {
        if (json == null) return false;
        if (json instanceof JsonPrimitive p) return p.isString() && ids.contains(p.getAsString());
        if (json instanceof JsonArray a) {
            for (JsonElement x : a) if (mentions(x, ids, unused)) return true;
            return false;
        }
        if (json instanceof JsonObject o) {
            for (var e : o.entrySet()) {
                // a conditional recipe's conditions name mods and items they test, not ingredients
                if (e.getKey().equals("neoforge:conditions") || e.getKey().equals("conditions")) continue;
                if (mentions(e.getValue(), ids, unused)) return true;
            }
        }
        return false;
    }

    private static final String SMELT_PREFIX = "legacy_emulation/";

    /** Ores that now drop themselves smelt into what their raw material smelts into, where no recipe smelts them yet. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void addOreSmelting(MinecraftServer server) {
        try {
            RecipeManager rm = server.getRecipeManager();
            List<Recipe<?>> keep = new ArrayList<>();
            for (Recipe<?> h : rm.getRecipes()) {
                if (!(h.getId().getNamespace().equals("legacyconnector") && h.getId().getPath().startsWith(SMELT_PREFIX))) keep.add(h);
            }
            List<Recipe<?>> added = new ArrayList<>();
            for (TagKey<Item> rawTag : BuiltInRegistries.ITEM.getTagNames().toList()) {
                ResourceLocation tid = rawTag.location();
                if ((!tid.getNamespace().equals("forge") && !tid.getNamespace().equals("c")) || !tid.getPath().startsWith("raw_materials/")) continue;
                String metal = tid.getPath().substring("raw_materials/".length());
                TagKey<Item> oreTag = ItemTags.create(new ResourceLocation(tid.getNamespace(), "ores/" + metal));
                List<Item> raws = items(rawTag), ores = items(oreTag);
                if (raws.isEmpty() || ores.isEmpty()) continue;
                for (RecipeType<?> type : List.of(RecipeType.SMELTING, RecipeType.BLASTING)) {
                    AbstractCookingRecipe model = null;
                    for (Recipe<?> h : (List<Recipe<?>>) (List) rm.getAllRecipesFor((RecipeType) type)) {
                        if (h instanceof AbstractCookingRecipe r && accepts(r, raws)) {
                            model = r;
                            break;
                        }
                    }
                    if (model == null) continue;
                    ItemStack result = model.getResultItem(server.registryAccess());
                    if (result.isEmpty()) continue;
                    for (Item ore : ores) {
                        if (acceptedBy(rm, type, ore)) continue;
                        ResourceLocation oid = BuiltInRegistries.ITEM.getKey(ore);
                        String typeName = type == RecipeType.SMELTING ? "smelting" : "blasting";
                        ResourceLocation id = new ResourceLocation("legacyconnector",
                                SMELT_PREFIX + typeName + "/" + oid.getNamespace() + "/" + oid.getPath());
                        AbstractCookingRecipe recipe = type == RecipeType.SMELTING
                                ? new SmeltingRecipe(id, "", CookingBookCategory.MISC, Ingredient.of(ore), result.copy(), model.getExperience(), model.getCookingTime())
                                : new BlastingRecipe(id, "", CookingBookCategory.MISC, Ingredient.of(ore), result.copy(), model.getExperience(), model.getCookingTime());
                        added.add(recipe);
                    }
                }
            }
            if (added.isEmpty()) return;
            keep.addAll(added);
            rm.replaceRecipes(keep);
            LOG.info("Legacy emulation: {} smelting/blasting recipe(s) added for ores that drop themselves", added.size());
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Legacy emulation: ore smelting recipes not added", e);
        }
    }

    private static List<Item> items(TagKey<Item> tag) {
        List<Item> out = new ArrayList<>();
        BuiltInRegistries.ITEM.getTag(tag).ifPresent(set -> {
            for (Holder<Item> h : set) out.add(h.value());
        });
        return out;
    }

    private static boolean accepts(AbstractCookingRecipe r, List<Item> items) {
        if (r.getIngredients().isEmpty()) return false;
        Ingredient in = r.getIngredients().get(0);
        for (Item i : items) if (in.test(new ItemStack(i))) return true;
        return false;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean acceptedBy(RecipeManager rm, RecipeType<?> type, Item item) {
        ItemStack stack = new ItemStack(item);
        for (Recipe<?> h : (List<Recipe<?>>) (List) rm.getAllRecipesFor((RecipeType) type)) {
            if (h instanceof AbstractCookingRecipe r && !r.getIngredients().isEmpty() && r.getIngredients().get(0).test(stack)) return true;
        }
        return false;
    }
}
