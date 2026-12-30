package dev.modding.legacyconnector.v1_12_2.bridge;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import legacyconnector.v1_12_2.net.minecraft.block.Block;
import legacyconnector.v1_12_2.net.minecraft.creativetab.CreativeTabs;
import legacyconnector.v1_12_2.net.minecraft.item.Item;
import legacyconnector.v1_12_2.net.minecraft.item.ItemBlock;
import legacyconnector.v1_12_2.net.minecraft.util.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import dev.modding.legacyconnector.core.registry.LegacyRegistrar;
import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122BlockItem;
import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Item;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns 1.12.2 items into modern items. Subtypes (an item's metadata values, as its {@code getSubItems} lists them) become one
 * modern item each, as the 1.13 flattening did: {@code mod:gem}, {@code mod:gem_1}, ...
 */
public final class ItemBridge1122 {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/Items");
    private static final Map<Item, Map<Integer, net.minecraft.world.item.Item>> VARIANTS = new IdentityHashMap<>();
    private static final Map<Block, Item> BLOCK_ITEMS = new IdentityHashMap<>();
    private static final List<Item> MOD_ITEMS = new ArrayList<>();
    private static final java.util.Set<Item> SUBTYPE_FAILURES = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    /** Incomplete listings may depend on mod state that is populated only after item registration. */
    private static final java.util.Set<Item> DEFERRED_ENUMERATION = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    /** True only while Connector is asking a legacy item for speculative registration subtypes. */
    private static final ThreadLocal<Integer> SUBTYPE_DISCOVERY_DEPTH = ThreadLocal.withInitial(() -> 0);

    public static boolean mcc$discoveringSubtypes() { return SUBTYPE_DISCOVERY_DEPTH.get() > 0; }

    // Creative-stack samples for name diagnostics: one per item/meta, bounded both by count and estimated size.
    // These are populated from the subtype enumeration already performed at registration, never by an extra mod callback.
    private static final int MAX_NAME_SAMPLES = 16384;
    private static final int MAX_NAME_SAMPLE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_NAME_SAMPLE_TAG_BYTES = 8192;
    private record NameSample(legacyconnector.v1_12_2.net.minecraft.item.ItemStack stack, int bytes) {}
    private static final Map<Item, Map<Integer, NameSample>> NAME_SAMPLES = new IdentityHashMap<>();
    private static int nameSampleCount;
    private static int nameSampleBytes;

    /** Releases retained creative-stack name samples once the post-bake diagnostic scan has consumed them. */
    public static synchronized void clearNameSamples() {
        NAME_SAMPLES.clear();
        nameSampleCount = 0;
        nameSampleBytes = 0;
    }

    /** One actual creative stack for this precise modern variant, or null when no safe sample was retained. */
    public static synchronized net.minecraft.world.item.ItemStack nameSample(Item item, int meta, net.minecraft.world.item.Item modern) {
        Map<Integer, NameSample> byMeta = NAME_SAMPLES.get(item);
        NameSample sample = byMeta == null ? null : byMeta.get(meta);
        if (sample == null) return null;
        try {
            var copy = sample.stack().mcc$diagnosticCopy(MAX_NAME_SAMPLE_TAG_BYTES);
            if (copy == null) return null;
            var stack = Stacks1122.toModern(copy);
            return !stack.isEmpty() && stack.getItem() == modern ? stack : null;
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static synchronized void rememberNameSamples(Item item, List<legacyconnector.v1_12_2.net.minecraft.item.ItemStack> stacks) {
        if (!net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) return;
        Map<Integer, NameSample> previous = NAME_SAMPLES.get(item);
        int previousBytes = 0;
        if (previous != null) for (NameSample sample : previous.values()) previousBytes += sample.bytes();
        int baseCount = nameSampleCount - (previous == null ? 0 : previous.size());
        int baseBytes = nameSampleBytes - previousBytes;
        int stagedBytes = 0;
        Map<Integer, NameSample> samples = new LinkedHashMap<>();
        for (var stack : stacks) {
            try {
                if (stack == null || stack.isEmpty() || stack.getItem() != item || stack.getMetadata() < 0) continue;
                int meta = stack.getMetadata();
                NameSample old = samples.get(meta);
                if (old != null && (old.stack().hasTagCompound() || !stack.hasTagCompound())) continue;
                if (old == null && baseCount + samples.size() >= MAX_NAME_SAMPLES) break;
                var snapshot = stack.mcc$diagnosticCopy(MAX_NAME_SAMPLE_TAG_BYTES);
                if (snapshot == null) continue;
                int bytes = 128 + (snapshot.hasTagCompound() ? snapshot.getTagCompound().mcc$modern().sizeInBytes() : 0);
                int replacedBytes = old == null ? 0 : old.bytes();
                if (baseBytes + stagedBytes - replacedBytes + bytes > MAX_NAME_SAMPLE_BYTES) continue;
                samples.put(meta, new NameSample(snapshot, bytes));
                stagedBytes += bytes - replacedBytes;
            } catch (RuntimeException | LinkageError ignored) {
                // A diagnostic sample must never prevent subtype registration.
            }
        }
        if (samples.isEmpty()) NAME_SAMPLES.remove(item);
        else NAME_SAMPLES.put(item, samples);
        nameSampleCount = baseCount + samples.size();
        nameSampleBytes = baseBytes + stagedBytes;
    }

    private ItemBridge1122() {}

    public static synchronized Item itemOf(Block block) {
        Item item = BLOCK_ITEMS.get(block);
        if (item == null && block != null && block.getRegistryName() != null && "minecraft".equals(block.getRegistryName().getNamespace())) {
            // a vanilla block (Blocks.LOG): its item is the vanilla item of the same name
            Item vanilla = Registries1122.ITEMS.getValue(block.getRegistryName());
            if (vanilla != null && vanilla.mcc$vanillaModern != null) item = vanilla;
            else if (block.mcc$modern instanceof net.minecraft.world.level.block.Block mb && mb.asItem() != net.minecraft.world.item.Items.AIR) item = Vanilla1122.itemForModern(mb.asItem());
        }
        // Native block stand-ins have their own item registration (which may have a different ID).
        if (item == null && block != null && block.mcc$modern instanceof net.minecraft.world.level.block.Block nativeBlock
                && !(nativeBlock instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block)
                && nativeBlock.asItem() != net.minecraft.world.item.Items.AIR) {
            item = Vanilla1122.itemForModern(nativeBlock.asItem());
        }
        // an ItemBlock a mod already created (IC2 Classic's ItemBlockFluid for Blocks.WATER) is known before the registry event adds it
        if (item == null && block != null) {
            synchronized (legacyconnector.v1_12_2.net.minecraftforge.registries.GameData.getBlockItemMap()) {
                item = legacyconnector.v1_12_2.net.minecraftforge.registries.GameData.getBlockItemMap().get(block);
            }
        }
        return item;
    }

    public static synchronized List<Item> modItems() {
        return new ArrayList<>(MOD_ITEMS);
    }

    /** The modern item of a legacy item and metadata (the base variant when that subtype was never listed). */
    /** Whether this metadata is one of the item's registered subtypes. */
    public static boolean hasVariant(Item item, int meta) {
        if (item == null) return false;
        Map<Integer, net.minecraft.world.item.Item> fast = item.mcc$variants;
        if (fast != null) return fast.containsKey(meta);
        synchronized (ItemBridge1122.class) {
            Map<Integer, net.minecraft.world.item.Item> v = VARIANTS.get(item);
            return v != null && v.containsKey(meta);
        }
    }

    /** The modern items of an item, by subtype (metadata). */
    public static synchronized Map<Integer, net.minecraft.world.item.Item> variants(Item item) {
        Map<Integer, net.minecraft.world.item.Item> v = VARIANTS.get(item);
        return v == null ? Map.of() : new java.util.LinkedHashMap<>(v);
    }

    /**
     * The metadata values to look at for an item's subtypes: every registered variant (they go past 15: Techguns' shared item has well over a
     * hundred), plus 0-15 for an item without listed variants (a vanilla item, whose subtypes are found per metadata).
     */
    public static synchronized java.util.SortedSet<Integer> subtypeMetas(Item item) {
        java.util.SortedSet<Integer> out = new java.util.TreeSet<>();
        Map<Integer, net.minecraft.world.item.Item> v = VARIANTS.get(item);
        if (v != null) out.addAll(v.keySet());
        for (int meta = 0; meta < 16; meta++) out.add(meta);
        return out;
    }

    public static net.minecraft.world.item.Item modern(Item item, int meta) {
        if (item == null) return null;
        Map<Integer, net.minecraft.world.item.Item> fast = item.mcc$variants;
        if (fast != null) {
            net.minecraft.world.item.Item i = fast.get(meta);
            return i != null ? i : (net.minecraft.world.item.Item) item.mcc$modern;
        }
        synchronized (ItemBridge1122.class) {
            Map<Integer, net.minecraft.world.item.Item> v = VARIANTS.get(item);
            if (v == null) return item.mcc$vanillaModern == null ? null : Vanilla1122.modernVariant(item, meta);
            net.minecraft.world.item.Item i = v.get(meta);
            return i != null ? i : v.values().iterator().next();
        }
    }

    private static void publishVariants(Item item, Map<Integer, net.minecraft.world.item.Item> v) {
        item.mcc$variants = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(v));
    }

    /** Every distinct modern item a 1.12.2 item split into (e.g. golden_apple -> golden_apple + enchanted_golden_apple). */
    public static synchronized java.util.List<net.minecraft.world.item.Item> allModern(Item item) {
        if (item == null) return java.util.List.of();
        java.util.LinkedHashSet<net.minecraft.world.item.Item> out = new java.util.LinkedHashSet<>();
        Map<Integer, net.minecraft.world.item.Item> v = VARIANTS.get(item);
        if (v != null) {
            for (var m : v.values()) if (m != null) out.add(m);
            return new java.util.ArrayList<>(out);
        }
        if (item.mcc$vanillaModern != null) {
            out.add(item.mcc$vanillaModern);
            for (int meta = 0; meta < 16; meta++) {
                var variant = Vanilla1122.modernVariant(item, meta);
                if (variant != null) out.add(variant);
            }
        }
        return new java.util.ArrayList<>(out);
    }

    /** ItemBlocks whose block is not registered yet (a mod that registers its items before its blocks), by block: registered once the block is. */
    private static final Map<Object, List<Item>> PENDING_BLOCK_ITEMS = new java.util.IdentityHashMap<>();
    private static boolean flushingPending;

    static synchronized void register(Item item) {
        if (!flushingPending && item instanceof ItemBlock ib && ib.getBlock() != null && BlockBridge1122.modern(ib.getBlock()) == null
                && Registries1122.BLOCKS.getKey(ib.getBlock()) == null) {
            PENDING_BLOCK_ITEMS.computeIfAbsent(ib.getBlock(), k -> new java.util.ArrayList<>()).add(item);
            return;
        }
        registerNow(item);
    }

    /**
     * After a block registry override ({@link BlockBridge1122#adoptOverride}): the original block's item becomes the replacement's, as Forge's
     * BlockCallbacks.onAdd did ({@code blockToItem.forcePut(newBlock, oldItem)}), and ItemBlocks waiting for the replacement are registered.
     */
    static synchronized void adoptBlock(Block original, Block replacement) {
        Item item = BLOCK_ITEMS.remove(original);
        if (item != null && !BLOCK_ITEMS.containsKey(replacement)) BLOCK_ITEMS.put(replacement, item);
        var map = legacyconnector.v1_12_2.net.minecraftforge.registries.GameData.getBlockItemMap();
        synchronized (map) {
            Item known = map.get(original);
            if (known != null && !map.containsKey(replacement)) map.forcePut(replacement, known);
        }
        blockRegistered(replacement);
    }

    /**
     * An item registry override (Forge 1.12's ForgeRegistry on a registry that allows overrides): {@code replacement} was registered under the
     * name of {@code original}. As in 1.12 the replacement becomes the item of that name: the modern items made for the original (ids,
     * subtypes, saved stacks) now run the replacement's code; the original's block loses its item and the replacement's block gets it
     * (Forge's ItemCallbacks.onAdd). Stacks of the original object still convert to the same modern items.
     */
    static synchronized void adoptOverride(Item original, Item replacement) {
        String by = legacyconnector.v1_12_2.net.minecraftforge.registries.IForgeRegistryEntry.Impl.mcc$activeModId();
        Map<Integer, net.minecraft.world.item.Item> v = VARIANTS.get(original);
        if (v == null) {
            // the original never became a modern item (an ItemBlock still waiting for its block): the replacement registers as a new item
            for (var waiting : PENDING_BLOCK_ITEMS.values()) waiting.removeIf(i -> i == original);
            LOG.info("Registry override: {} of {} replaces {} under {}; the first had no modern item, so it is registered as a new one",
                    replacement.getClass().getName(), by, original.getClass().getName(), replacement.getRegistryName());
            register(replacement);
            return;
        }
        for (var modern : v.values()) {
            if (modern instanceof Legacy1122Item li) li.mcc$rebind(replacement);
            else if (modern instanceof Legacy1122BlockItem bi) bi.mcc$rebind(replacement);
        }
        VARIANTS.put(replacement, v); // the original's entry stays: stacks of the original object convert to the same modern items
        for (int i = 0; i < MOD_ITEMS.size(); i++) if (MOD_ITEMS.get(i) == original) MOD_ITEMS.set(i, replacement);
        replacement.mcc$modern = original.mcc$modern;
        publishVariants(original, v);
        publishVariants(replacement, v);
        var map = legacyconnector.v1_12_2.net.minecraftforge.registries.GameData.getBlockItemMap();
        if (original instanceof ItemBlock ob && ob.getBlock() != null) {
            if (BLOCK_ITEMS.get(ob.getBlock()) == original) BLOCK_ITEMS.remove(ob.getBlock());
            synchronized (map) {
                if (map.get(ob.getBlock()) == original) map.remove(ob.getBlock());
            }
        }
        if (replacement instanceof ItemBlock rb && rb.getBlock() != null) {
            BLOCK_ITEMS.put(rb.getBlock(), replacement);
            synchronized (map) {
                map.forcePut(rb.getBlock(), replacement);
            }
        }
        Dispensers1122.onItemRegistered(replacement);
        var first = v.values().iterator().next();
        LOG.info("Registry override: {} now runs {} in place of {} (by {}; {} modern item(s))", BuiltInRegistries.ITEM.getKey(first),
                replacement.getClass().getName(), original.getClass().getName(), by, v.size());
        String limits = itemLimits(first, replacement);
        if (limits != null) LOG.warn("Registry override of {}: the modern item was made for {}, so {}", BuiltInRegistries.ITEM.getKey(first),
                original.getClass().getName(), limits);
    }

    /** What a modern item made for another legacy item cannot do for {@code replacement}: null when nothing. */
    static String itemLimits(net.minecraft.world.item.Item modern, Item replacement) {
        boolean placesBlock = modern instanceof net.minecraft.world.item.BlockItem;
        if (replacement instanceof ItemBlock rb && rb.getBlock() != null) {
            if (!placesBlock) return "it places no block (the first item was no block item)";
            var block = BlockBridge1122.modern(rb.getBlock());
            if (block != null && block != ((net.minecraft.world.item.BlockItem) modern).getBlock()) return "it places the first item's block";
            return null;
        }
        return placesBlock ? "it stays a block item of the first item's block" : null;
    }

    /** Registers the ItemBlocks that waited for this block. */
    static synchronized void blockRegistered(Object block) {
        var items = PENDING_BLOCK_ITEMS.remove(block);
        if (items != null) for (Item i : items) registerNow(i);
    }

    /** End of the registry events: ItemBlocks whose block never came are registered as they are (plain items). */
    public static synchronized void flushPendingBlockItems() {
        flushingPending = true;
        try {
            var all = new java.util.ArrayList<>(PENDING_BLOCK_ITEMS.values());
            PENDING_BLOCK_ITEMS.clear();
            for (var l : all) for (Item i : l) registerNow(i);
        } finally {
            flushingPending = false;
        }
    }

    private static void registerNow(Item item) {
        ResourceLocation base = BlockBridge1122.modernId(item.getRegistryName());
        if (item instanceof ItemBlock ib && ib.getBlock() != null && BlockBridge1122.modern(ib.getBlock()) != null) {
            var block = BlockBridge1122.modern(ib.getBlock());
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
            // an ItemBlock registered under its own name keeps it (BuildCraft's pipes: one pipe_holder block, an item per pipe type);
            // under the block's id they all collided and every one but the first was dropped, leaving unregistered items in the tabs
            ResourceLocation itemId = base != null && !base.equals(blockId) ? base : blockId;
            // known before the subtypes are listed: a block's getSubBlocks builds stacks of the block (new ItemStack(block, 1, meta)), which resolve to
            // this item only through here (BuildCraft's engines listed nothing but the first)
            if (itemId.equals(blockId) || !BLOCK_ITEMS.containsKey(ib.getBlock())) BLOCK_ITEMS.put(ib.getBlock(), item);
            // an ItemBlock with subtypes (Candy World's gummy, chocolate and candy cane blocks) is one modern item per metadata, as other items are
            Map<Integer, net.minecraft.world.item.Item> v = new LinkedHashMap<>();
            List<Integer> metas = hasSubtypes(item) ? metas(item) : List.of(0);
            for (int meta : metas) {
                ResourceLocation id = v.isEmpty() ? itemId : subtypeId(item, itemId, meta);
                v.put(meta, registerVariant(id, new Legacy1122BlockItem(item, meta, block, properties(item))));
            }
            var modern = v.values().iterator().next();
            // the block's own item is its first subtype (the last one registered won Item.byBlock)
            net.minecraft.world.item.Item.BY_BLOCK.put(block, modern);
            item.mcc$modern = modern;
            VARIANTS.put(item, v);
            publishVariants(item, v);
            MOD_ITEMS.add(item);
            Dispensers1122.onItemRegistered(item);
            return;
        }
        Map<Integer, net.minecraft.world.item.Item> variants = new LinkedHashMap<>();
        for (int meta : metas(item)) {
            ResourceLocation id = meta == 0 ? base : subtypeId(item, base, meta);
            variants.put(meta, registerVariant(id, new Legacy1122Item(item, meta, properties(item))));
        }
        item.mcc$modern = variants.values().iterator().next();
        VARIANTS.put(item, variants);
        publishVariants(item, variants);
        MOD_ITEMS.add(item);
        Dispensers1122.onItemRegistered(item);
        // a plain item of later vanilla (a mod's own copper ingot) stands for the vanilla item in stack conversions
        LaterVanilla1122.consider(item);
    }

    /**
     * Items are registered (and their subtypes listed) when Forge posts the item registry event, before mods' own registries: an item
     * whose {@code getSubItems} reads one (Electroblob's Wizardry spell books: one subtype per registered spell) listed nothing but meta 0
     * then. After postInit (when mods have filled their registries) the subtypes are listed again and the missing variants registered.
     * Also retry failed or empty listings, even for an item that did not set the subtype flag; some mods still list metadata variants.
     */
    /**
     * The id of an item subtype: its own name (English name, else name key; core/NameMappings), {@code <base>_<meta>} only for a subtype with
     * no name of its own. The numbered id stays an alias, so worlds that hold it keep their items.
     */
    /**
     * Registers a variant; when the id is taken (a mod registered two items under one name, which FML warned about and kept the first of), the
     * stacks of the dropped one resolve to the item registered there. Keeping the unregistered copy left items with an unbound registry holder,
     * which vanilla code that reads it (advancement inventory triggers, tags) fails on.
     */
    private static net.minecraft.world.item.Item registerVariant(ResourceLocation id, net.minecraft.world.item.Item variant) {
        net.minecraft.world.item.Item kept = LegacyRegistrar.register(BuiltInRegistries.ITEM, id, variant);
        return kept != null ? kept : variant;
    }

    private static ResourceLocation subtypeId(Item item, ResourceLocation base, int meta) {
        java.util.function.Supplier<String> key = () -> {
            try {
                return item.getUnlocalizedName(new legacyconnector.v1_12_2.net.minecraft.item.ItemStack(item, 1, meta));
            } catch (RuntimeException | LinkageError e) {
                return null;
            }
        };
        ResourceLocation id = dev.modding.legacyconnector.core.NameMappings.subtype(dev.modding.legacyconnector.core.NameMappings.Kind.BLOCK_ITEM,
                base, meta, null, () -> {
                    String k = key.get();
                    if (k == null) return null;
                    String english = dev.modding.legacyconnector.core.pack.GeneratedTranslations.get("en_US", k + ".name");
                    String path = dev.modding.legacyconnector.core.NameMappings.ownPath(english);
                    return path != null ? path : k;
                }, key, c -> BuiltInRegistries.ITEM.containsKey(c) || BuiltInRegistries.BLOCK.containsKey(c));
        return id;
    }

    public static Item legacyOf(net.minecraft.world.item.Item modern) {
        if (modern instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Item li) return li.legacy();
        if (modern instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122BlockItem bi) return bi.legacy();
        return null;
    }
    private static boolean completingSubtypes;

    public static synchronized void completeSubtypes() {
        completingSubtypes = true;
        try {
            completeSubtypes0();
        } finally {
            completingSubtypes = false;
        }
        dev.modding.legacyconnector.core.NameMappings.aliasRenamedSubtypes();
    }


    private static void completeSubtypes0() {
        int added = 0;
        for (Item item : new ArrayList<>(MOD_ITEMS)) {
            if (!hasSubtypes(item) && !SUBTYPE_FAILURES.contains(item) && !DEFERRED_ENUMERATION.contains(item)) continue;
            Map<Integer, net.minecraft.world.item.Item> variants = VARIANTS.get(item);
            if (variants == null || item.getRegistryName() == null) continue;
            ResourceLocation base = BlockBridge1122.modernId(item.getRegistryName());
            var listed = metas(item);
            boolean itemAdded = false;
            for (int meta : listed) {
                if (variants.containsKey(meta)) continue;
                net.minecraft.world.item.Item modern;
                ResourceLocation id;
                if (item instanceof ItemBlock) {
                    var first = variants.values().iterator().next();
                    if (!(first instanceof Legacy1122BlockItem firstItem)) continue;
                    ResourceLocation firstId = BuiltInRegistries.ITEM.getKey(first);
                    modern = new Legacy1122BlockItem(item, meta, firstItem.getBlock(), properties(item));
                    id = subtypeId(item, firstId, meta);
                } else {
                    modern = new Legacy1122Item(item, meta, properties(item));
                    id = meta == 0 ? base : subtypeId(item, base, meta);
                }
                variants.put(meta, registerVariant(id, modern));
                added++;
                itemAdded = true;
            }
            if (itemAdded) publishVariants(item, variants);
        }
        DEFERRED_ENUMERATION.clear();
        if (added > 0) LOG.info("{} item subtype(s) that depend on mod registries registered after them", added);
    }

    /** Call mod code defensively; retry on the post-init subtype pass when its dependencies may be ready. */
    static boolean hasSubtypes(Item item) {
        try {
            return item.getHasSubtypes();
        } catch (RuntimeException | LinkageError e) {
            if (SUBTYPE_FAILURES.add(item)) LOG.warn("Could not inspect subtypes of {} (will retry after initialization): {}", item.getRegistryName(), e.toString());
            return item.mcc$rawHasSubtypes();
        }
    }

    private static final java.util.Set<String> PROPERTY_FAILURES = new java.util.HashSet<>();

    private static void propertyFailure(Item item, String property, Throwable error) {
        String key = item.getClass().getName() + "." + property;
        if (PROPERTY_FAILURES.add(key)) LOG.warn("Could not inspect {} of {} (using its stored default): {}", property, item.getRegistryName(), error.toString());
    }

    static int maxDamage(Item item) {
        try { return item.getMaxDamage(); }
        catch (RuntimeException | LinkageError e) { propertyFailure(item, "maxDamage", e); return item.mcc$rawMaxDamage(); }
    }

    static boolean damageable(Item item) {
        try { return item.isDamageable(); }
        catch (RuntimeException | LinkageError e) { propertyFailure(item, "damageable", e); return item.mcc$rawDamageable(); }
    }

    /**
     * An item whose durability depends on the stack (1.12 Forge's {@code getMaxDamage(ItemStack)}): it says it is damageable, has no subtypes and
     * no fixed maximum (Tinkers' Construct's tools read theirs from the tool's stats). The modern item has no durability component then, so the
     * damage stays in the stack's damage value unclamped ({@code Legacy1122Item}) and the legacy item answers the maximum per stack.
     */
    public static boolean stackDurability(Item item) {
        try {
            return item != null && item.mcc$vanillaModern == null && item.isDamageable() && item.getMaxDamage() <= 0 && !item.getHasSubtypes();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    static int stackLimit(Item item) {
        try { return item.getItemStackLimit(); }
        catch (RuntimeException | LinkageError e) { propertyFailure(item, "stackLimit", e); return item.mcc$rawStackLimit(); }
    }

    /** The metadata values the creative inventory lists for this item (at least 0). */
    private static boolean listsItself(List<legacyconnector.v1_12_2.net.minecraft.item.ItemStack> list, Item item) {
        for (var s : list) if (!s.isEmpty() && s.getItem() == item) return true;
        return false;
    }

    static List<Integer> metas(Item item) {
        List<Integer> out = new ArrayList<>();
        // an item that never called setHasSubtypes but lists stacks of several metadata values in the creative inventory is still one item per
        // value in 1.12 (Galacticraft's buggy: 0 to 3 are the storage sizes); an item with durability uses its damage as damage instead
        boolean subtypes = hasSubtypes(item);
        boolean listingWorked = false;
        if (subtypes || (maxDamage(item) <= 0 && !damageable(item))) {
            try {
                NonNullList<legacyconnector.v1_12_2.net.minecraft.item.ItemStack> list = NonNullList.create();
                int depth = SUBTYPE_DISCOVERY_DEPTH.get();
                SUBTYPE_DISCOVERY_DEPTH.set(depth + 1);
                try {
                    item.getSubItems(CreativeTabs.SEARCH, list);
                    // many items list their subtypes only for their own tab (Electroblob's Wizardry spell books: `if (tab == WizardryTabs.SPELLS)`)
                    var own = item.getCreativeTab();
                    if (own != null && own != CreativeTabs.SEARCH) item.getSubItems(own, list);
                    // an item with no tab of its own that lists its stacks only for a given mod tab (1.12's inventory asked every item for every tab)
                    if (!listsItself(list, item)) {
                        for (CreativeTabs tab : CreativeTabs.mcc$get$CREATIVE_TAB_ARRAY()) {
                            if (tab == null || tab == CreativeTabs.SEARCH || tab == own) continue;
                            item.getSubItems(tab, list);
                            if (listsItself(list, item)) break;
                        }
                    }
                } finally {
                    if (depth == 0) SUBTYPE_DISCOVERY_DEPTH.remove(); else SUBTYPE_DISCOVERY_DEPTH.set(depth);
                }
                // an item without setHasSubtypes whose listed stacks carry NBT (Forestry's cans: meta 1 plus the fluid in the tag) is one item with data, not subtypes
                boolean tagged = false;
                if (!subtypes) for (var s : list) if (!s.isEmpty() && s.getItem() == item && s.hasTagCompound()) tagged = true;
                if (!tagged) for (var s : list) if (!s.isEmpty() && s.getItem() == item && s.getMetadata() >= 0 && !out.contains(s.getMetadata())) out.add(s.getMetadata());
                // Empty listings may be waiting for a mod registry; an NBT-only item intentionally has no metadata variants.
                if (out.isEmpty() && !tagged) DEFERRED_ENUMERATION.add(item);
                else DEFERRED_ENUMERATION.remove(item);
                listingWorked = !tagged;
                try {
                    rememberNameSamples(item, list);
                } catch (RuntimeException | LinkageError ignored) {
                    // Diagnostics cannot change the result of mod subtype discovery.
                }
            } catch (RuntimeException | LinkageError e) {
                DEFERRED_ENUMERATION.add(item);
                // an item registered from inside its own constructor (IC2 registers in ItemIC2's, before ItemMulti sets the property getSubItems reads) is
                // listed again once the mods are initialised: only that second listing is worth a warning
                if (completingSubtypes) LOG.warn("Could not list the subtypes of {}: {}", item.getRegistryName(), e.toString());
                else LOG.debug("Could not list the subtypes of {} yet (listed again after initialization): {}", item.getRegistryName(), e.toString());
            }
        }
        // only beside a listing that worked: a first empty one may wait for its mod's registries (listed again after initialization); an item that
        // lists nothing at all (hidden machines) is filled on that pass
        if (subtypes && listingWorked && (!out.isEmpty() || completingSubtypes)) {
            var itemName = item.getRegistryName();
            var named = itemName == null ? java.util.Set.<Integer>of()
                    : dev.modding.legacyconnector.v1_12_2.advancement.Advancements1122.namedSubtypes(itemName.toString());
            for (int meta : unlistedBlockMetas(item)) {
                // only values the mod's own advancements or recipes name: a block's other values (fill levels, double slabs) were never stacks of it
                if (out.contains(meta) || !named.contains(meta)) continue;
                out.add(meta);
                var known = VARIANTS.get(item);
                var name = item.getRegistryName();
                if (name != null && (known == null || !known.containsKey(meta))) UNLISTED_ADDED.computeIfAbsent(name.getNamespace(), k -> new java.util.TreeSet<>()).add(name.getPath() + "." + meta);
            }
        }
        if (out.isEmpty() || (!subtypes && !out.contains(0))) out.add(0, 0);
        return out;
    }

    /**
     * The metadata values of a subtype block item that the creative inventory leaves out but that name a block state of their own (Immersive
     * Engineering's multiblock machines and blast furnaces: hidden from the tabs, yet each a stack of its own meta that advancements, manuals and
     * recipes show). In 1.12 every such stack drew its own model; as one modern item they all drew meta 0. A value counts when the item places that
     * very meta, the block reads it back unchanged ({@code getMetaFromState(getStateFromMeta(m)) == m}) and drops it ({@code damageDropped}), and its
     * state is not one an earlier value already gave.
     */
    /** Per mod, the "item.meta" subtypes {@link #unlistedBlockMetas} added (for the load summary). */
    private static final Map<String, java.util.SortedSet<String>> UNLISTED_ADDED = new java.util.concurrent.ConcurrentHashMap<>();

    /** A summary of the subtypes added that no creative tab listed, or an empty string. */
    public static String unlistedSummary() {
        StringBuilder sb = new StringBuilder();
        for (var e : new java.util.TreeMap<>(UNLISTED_ADDED).entrySet()) {
            // per item: how many of its values were added ("metal_multiblock x12")
            var perItem = new java.util.TreeMap<String, Integer>();
            for (String s : e.getValue()) perItem.merge(s.substring(0, s.lastIndexOf('.')), 1, Integer::sum);
            sb.append(' ').append(e.getKey()).append('=').append(e.getValue().size()).append(' ')
                    .append(perItem.entrySet().stream().map(p -> p.getKey() + " x" + p.getValue()).toList());
        }
        return sb.toString();
    }

    static List<Integer> unlistedBlockMetas(Item item) {
        List<Integer> out = new ArrayList<>();
        if (!(item instanceof legacyconnector.v1_12_2.net.minecraft.item.ItemBlock ib)) return out;
        legacyconnector.v1_12_2.net.minecraft.block.Block block;
        try {
            block = ib.getBlock();
        } catch (RuntimeException | LinkageError e) {
            return out;
        }
        if (block == null) return out;
        java.util.Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (int m = 0; m < 16; m++) {
            try {
                if (ib.getMetadata(m) != m) continue;
                var state = block.getStateFromMeta(m);
                // the block also drops that meta (1.12's subtype contract): a log's higher values only turn it (its drop is the wood type)
                if (state == null || block.getMetaFromState(state) != m || block.damageDropped(state) != m || !seen.add(state)) continue;
                out.add(m);
            } catch (RuntimeException | LinkageError e) {
                // a value the block can not read is no subtype
            }
        }
        return out;
    }

    static net.minecraft.world.item.Item.Properties properties(Item item) {
        var p = dev.modding.legacyconnector.core.host.HostProperties.item();
        int maxDamage = maxDamage(item);
        if (damageable(item) && maxDamage > 0) p.durability(maxDamage + 1); // 1.12 broke at damage > max (max + 1 uses), the modern game at damage >= max
        else p.stacksTo(Math.max(1, Math.min(99, stackLimit(item))));
        var songKey = Records1122.songKey(item);
        // 1.20.1 records use RecordItem instead of jukeboxPlayable
        if (item instanceof legacyconnector.v1_12_2.net.minecraft.item.ItemFood food) {
            // Construction can precede a mod's other registrations; never query subclass callbacks with an empty stack here.
            var b = new net.minecraft.world.food.FoodProperties.Builder()
                    .nutrition(food.mcc$rawHealAmount())
                    .saturationMod(food.mcc$rawSaturationModifier());
            if (food.mcc$alwaysEdible()) b.alwaysEat();
            // 1.20.1 FoodProperties has no usingConvertsTo
            try {
                var effect = food.mcc$potionEffect() == null ? null : food.mcc$potionEffect().mcc$toModern();
                if (effect != null) b.effect(() -> new net.minecraft.world.effect.MobEffectInstance(effect), food.mcc$potionEffectProbability());
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Could not read the food effect of {}: {}", item.getRegistryName(), e.toString());
            }
            p.food(b.build());
        }
        return p;
    }
}
