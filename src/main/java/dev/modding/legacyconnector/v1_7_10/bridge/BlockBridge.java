package dev.modding.legacyconnector.v1_7_10.bridge;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;
import java.util.Map;
import legacyconnector.v1_7_10.net.minecraft.block.Block;
import legacyconnector.v1_7_10.net.minecraft.block.material.Material;
import legacyconnector.v1_7_10.net.minecraft.item.Item;
import legacyconnector.v1_7_10.net.minecraft.item.ItemBlock;
import legacyconnector.v1_7_10.net.minecraft.util.RegistryNamespaced;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import dev.modding.legacyconnector.core.Ids;
import dev.modding.legacyconnector.core.flatten.VanillaFlattening;
import dev.modding.legacyconnector.core.registry.LegacyRegistrar;
import dev.modding.legacyconnector.v1_7_10.LegacyModContainer1710;
import dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Identity and state translation between legacy blocks and modern blocks.
 *
 * <ul>
 *     <li>Mod blocks: one modern {@link LegacyBlockAdapter} per legacy block; legacy metadata is the adapter's
 *     {@code meta} property, so {@code (block, meta)} maps 1:1 to a block state. A metadata value that has a subtype item of its
 *     own lives in a flattened subtype block ({@code mod:name_N}, see {@link BlockFlattening1710}) whose default state it is.</li>
 *     <li>Vanilla blocks: wrappers whose metadata is translated through {@link VanillaFlattening}.</li>
 *     <li>Modern-only blocks (new vanilla blocks, other modern mods): wrappers with a single metadata value.</li>
 * </ul>
 */
public final class BlockBridge {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/Blocks");
    /**
     * First numeric id handed to mod blocks (vanilla 1.7.10 used 0-197 for blocks). Blocks and items shared one id space in 1.7.10 (an ItemBlock had
     * its block's id), so mods look an item up by Block.getIdFromBlock (Thaumcraft's Thaumometer shows a scanned node that way): a block id inside
     * the vanilla item ids 256-422 and the records 2256-2267 resolved to that vanilla item (an aura node scanned as a golden sword).
     */
    private static final int FIRST_MOD_ID = 423;
    /** Ids of modern-only blocks that cannot share their item's id: this plus the modern block registry id (see ItemBridge.modernOnlyBlockId). */
    /**
     * Above every modern-only item id (ItemBridge's 20000 + item registry id): ATM10 has more than 20,000 items, and with a base of
     * 40000 the two ranges overlapped, so Thaumcraft's scans (block ids turned back into items) named unrelated blocks and items.
     */
    static final int MODERN_BLOCK_ID_BASE = 1_000_000;

    private static final CaseIndexedMap<Block> BY_NAME = new CaseIndexedMap<>();
    private static final Map<Block, String> NAMES = new IdentityHashMap<>();
    private static final Map<Integer, Block> BY_ID = new HashMap<>();
    private static final Map<Block, Integer> IDS = new IdentityHashMap<>();
    /** Wrappers for modern blocks without a legacy id, and vanilla wrappers by modern block. */
    private static final Map<net.minecraft.world.level.block.Block, Block> MODERN_WRAPPERS = new IdentityHashMap<>();
    private static final List<Block> MOD_BLOCKS = new ArrayList<>();
    private static int nextId = FIRST_MOD_ID;

    private BlockBridge() {}

    /** The registered objects, copied under the registry lock: other threads register items while a tab or JEI iterates. */
    private static synchronized List<Object> snapshot() {
        return new ArrayList<Object>(BY_NAME.values());
    }


    /** The layer's own wrappers of vanilla (and modern-only) blocks, without blocks a mod made. */
    public static synchronized List<Block> vanillaWrappers() {
        return vanillaEntries(false);
    }

    /**
     * Blocks a mod put in place of a vanilla singleton without registering them ({@code Blocks.leaves = new LOTRBlockLeavesVanilla1()}
     * set by reflection): they stand in the name and id tables but not in {@link #modBlocks()}.
     */
    public static synchronized List<Block> unregisteredReplacements() {
        return vanillaEntries(true);
    }

    private static List<Block> vanillaEntries(boolean modMade) {
        java.util.Set<Block> mods = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        mods.addAll(MOD_BLOCKS);
        List<Block> out = new ArrayList<>();
        for (Block b : BY_NAME.values()) {
            if (b.mcc$vanilla == null || mods.contains(b)) continue;
            boolean shim = b.getClass().getName().startsWith("legacyconnector.");
            if (shim != modMade) out.add(b);
        }
        return out;
    }

    public static RegistryNamespaced legacyRegistry() {
        return new legacyconnector.v1_7_10.cpw.mods.fml.common.registry.FMLControlledNamespacedRegistry<Block>(name -> byName(name), o -> o instanceof Block b0 ? nameOf(b0) : null, BlockBridge::byId, o -> o instanceof Block b1 ? idOf(b1) : -1,
                () -> all().iterator(), BlockBridge::addDirect);
    }

    /**
     * A mod's direct {@code Block.blockRegistry.addObject(id, name, block)} (MCreator mods) of a block nothing registered yet: registered as through
     * GameRegistry.registerBlock, an unprefixed name under the active mod's id. False for what stays the registry's own default (a swap of a held entry).
     */
    static synchronized boolean addDirect(String name, Object obj) {
        if (!(obj instanceof Block block) || name == null || nameOf(block) != null) return false;
        int colon = name.indexOf(':');
        String domain = colon < 0 ? null : name.substring(0, colon);
        if (domain != null && domain.equals("minecraft")) return false;
        if (domain == null && (LegacyModContainer1710.active() == null || byName("minecraft:" + name) != null)) return false; // a vanilla name is a swap
        try {
            register(block, ItemBlock.class, name.substring(colon + 1), domain, new Object[0]);
            return true;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Could not register {} written directly to the block registry: {}", name, e.toString());
            return false;
        }
    }

    /**
     * Every registered block, vanilla ones included: their wrappers are made when the legacy Blocks class first loads, so a
     * mod iterating the registry (MineTweaker's {@code <minecraft:...>} brackets) before anything touched them saw only mod blocks.
     */
    public static List<Object> all() {
        ensureVanilla();
        return snapshot();
    }

    public static List<Block> modBlocks() {
        return Collections.unmodifiableList(MOD_BLOCKS);
    }

    // ------------------------------------------------------------------ vanilla wrappers


    /** 1.7.10 runtime classes of vanilla blocks whose declared type is less specific (mods cast to these). */
    private static final Map<String, String> RUNTIME_CLASSES = Map.ofEntries(
            Map.entry("stone", "BlockStone"), Map.entry("dirt", "BlockDirt"), Map.entry("planks", "BlockWood"),
            Map.entry("sapling", "BlockSapling"), Map.entry("flowing_water", "BlockDynamicLiquid"), Map.entry("water", "BlockStaticLiquid"),
            Map.entry("flowing_lava", "BlockDynamicLiquid"), Map.entry("lava", "BlockStaticLiquid"), Map.entry("gravel", "BlockGravel"),
            Map.entry("gold_ore", "BlockOre"), Map.entry("iron_ore", "BlockOre"), Map.entry("coal_ore", "BlockOre"),
            Map.entry("log", "BlockOldLog"), Map.entry("log2", "BlockNewLog"), Map.entry("leaves", "BlockOldLeaf"), Map.entry("leaves2", "BlockNewLeaf"),
            Map.entry("sponge", "BlockSponge"), Map.entry("glass", "BlockGlass"), Map.entry("lapis_ore", "BlockOre"), Map.entry("lapis_block", "BlockCompressed"),
            Map.entry("dispenser", "BlockDispenser"), Map.entry("sandstone", "BlockSandStone"), Map.entry("noteblock", "BlockNote"),
            Map.entry("bed", "BlockBed"), Map.entry("golden_rail", "BlockRailPowered"), Map.entry("detector_rail", "BlockRailDetector"),
            Map.entry("web", "BlockWeb"), Map.entry("wool", "BlockColored"), Map.entry("brown_mushroom", "BlockMushroom"),
            Map.entry("red_mushroom", "BlockMushroom"), Map.entry("gold_block", "BlockCompressed"), Map.entry("iron_block", "BlockCompressed"),
            Map.entry("double_stone_slab", "BlockStoneSlab"), Map.entry("stone_slab", "BlockStoneSlab"), Map.entry("tnt", "BlockTNT"),
            Map.entry("bookshelf", "BlockBookshelf"), Map.entry("obsidian", "BlockObsidian"), Map.entry("torch", "BlockTorch"),
            Map.entry("mob_spawner", "BlockMobSpawner"), Map.entry("oak_stairs", "BlockStairs"), Map.entry("diamond_ore", "BlockOre"),
            Map.entry("diamond_block", "BlockCompressed"), Map.entry("crafting_table", "BlockWorkbench"), Map.entry("wheat", "BlockCrops"),
            Map.entry("farmland", "BlockFarmland"), Map.entry("furnace", "BlockFurnace"), Map.entry("lit_furnace", "BlockFurnace"),
            Map.entry("standing_sign", "BlockSign"), Map.entry("wooden_door", "BlockDoor"), Map.entry("ladder", "BlockLadder"),
            Map.entry("rail", "BlockRail"), Map.entry("stone_stairs", "BlockStairs"), Map.entry("wall_sign", "BlockSign"),
            Map.entry("lever", "BlockLever"), Map.entry("stone_pressure_plate", "BlockPressurePlate"), Map.entry("iron_door", "BlockDoor"),
            Map.entry("wooden_pressure_plate", "BlockPressurePlate"), Map.entry("redstone_ore", "BlockRedstoneOre"),
            Map.entry("lit_redstone_ore", "BlockRedstoneOre"), Map.entry("unlit_redstone_torch", "BlockRedstoneTorch"),
            Map.entry("redstone_torch", "BlockRedstoneTorch"), Map.entry("stone_button", "BlockButtonStone"), Map.entry("snow_layer", "BlockSnow"),
            Map.entry("ice", "BlockIce"), Map.entry("snow", "BlockSnowBlock"), Map.entry("cactus", "BlockCactus"), Map.entry("clay", "BlockClay"),
            Map.entry("reeds", "BlockReed"), Map.entry("jukebox", "BlockJukebox"), Map.entry("fence", "BlockFence"), Map.entry("pumpkin", "BlockPumpkin"),
            Map.entry("netherrack", "BlockNetherrack"), Map.entry("soul_sand", "BlockSoulSand"), Map.entry("glowstone", "BlockGlowstone"),
            Map.entry("lit_pumpkin", "BlockPumpkin"), Map.entry("cake", "BlockCake"), Map.entry("trapdoor", "BlockTrapDoor"),
            Map.entry("monster_egg", "BlockSilverfish"), Map.entry("stonebrick", "BlockStoneBrick"), Map.entry("brown_mushroom_block", "BlockHugeMushroom"),
            Map.entry("red_mushroom_block", "BlockHugeMushroom"), Map.entry("iron_bars", "BlockPane"), Map.entry("glass_pane", "BlockPane"),
            Map.entry("melon_block", "BlockMelon"), Map.entry("pumpkin_stem", "BlockStem"), Map.entry("melon_stem", "BlockStem"),
            Map.entry("vine", "BlockVine"), Map.entry("fence_gate", "BlockFenceGate"), Map.entry("brick_stairs", "BlockStairs"),
            Map.entry("stone_brick_stairs", "BlockStairs"), Map.entry("waterlily", "BlockLilyPad"), Map.entry("nether_brick_fence", "BlockFence"),
            Map.entry("nether_brick_stairs", "BlockStairs"), Map.entry("nether_wart", "BlockNetherWart"), Map.entry("enchanting_table", "BlockEnchantmentTable"),
            Map.entry("end_portal", "BlockEndPortal"), Map.entry("end_portal_frame", "BlockEndPortalFrame"), Map.entry("dragon_egg", "BlockDragonEgg"),
            Map.entry("redstone_lamp", "BlockRedstoneLight"), Map.entry("lit_redstone_lamp", "BlockRedstoneLight"),
            Map.entry("double_wooden_slab", "BlockWoodSlab"), Map.entry("wooden_slab", "BlockWoodSlab"), Map.entry("cocoa", "BlockCocoa"),
            Map.entry("sandstone_stairs", "BlockStairs"), Map.entry("emerald_ore", "BlockOre"), Map.entry("ender_chest", "BlockEnderChest"),
            Map.entry("tripwire", "BlockTripWire"), Map.entry("emerald_block", "BlockCompressed"), Map.entry("spruce_stairs", "BlockStairs"),
            Map.entry("birch_stairs", "BlockStairs"), Map.entry("jungle_stairs", "BlockStairs"), Map.entry("command_block", "BlockCommandBlock"),
            Map.entry("cobblestone_wall", "BlockWall"), Map.entry("flower_pot", "BlockFlowerPot"), Map.entry("carrots", "BlockCarrot"),
            Map.entry("potatoes", "BlockPotato"), Map.entry("wooden_button", "BlockButtonWood"), Map.entry("skull", "BlockSkull"),
            Map.entry("anvil", "BlockAnvil"), Map.entry("trapped_chest", "BlockChest"), Map.entry("light_weighted_pressure_plate", "BlockPressurePlateWeighted"),
            Map.entry("heavy_weighted_pressure_plate", "BlockPressurePlateWeighted"), Map.entry("redstone_block", "BlockCompressedPowered"),
            Map.entry("quartz_ore", "BlockOre"), Map.entry("quartz_block", "BlockQuartz"), Map.entry("quartz_stairs", "BlockStairs"),
            Map.entry("activator_rail", "BlockRailPowered"), Map.entry("dropper", "BlockDropper"), Map.entry("stained_hardened_clay", "BlockColored"),
            Map.entry("stained_glass_pane", "BlockStainedGlassPane"), Map.entry("acacia_stairs", "BlockStairs"), Map.entry("dark_oak_stairs", "BlockStairs"),
            Map.entry("hay_block", "BlockHay"), Map.entry("carpet", "BlockCarpet"), Map.entry("hardened_clay", "BlockHardenedClay"),
            Map.entry("packed_ice", "BlockPackedIce"), Map.entry("double_plant", "BlockDoublePlant"), Map.entry("stained_glass", "BlockStainedGlass"));

    /** The legacy runtime class for a vanilla block if it exists (hand-written or synthesized) and fits the declared type. */
    @SuppressWarnings("unchecked")
    private static <T extends Block> Class<? extends T> runtimeClass(String legacyName, Class<T> declared) {
        String simple = RUNTIME_CLASSES.get(legacyName);
        // the class itself, else its nearest 1.7.10 superclass this modset has: a class no mod names is not synthesized, and a plain Block
        // wrapper lost what the ancestor implements (nether wart as BlockBush is an IPlantable; Natura's wart bag casts it)
        for (; simple != null; simple = BLOCK_SUPERCLASSES.get(simple)) {
            for (String prefix : dev.modding.legacyconnector.compat.jdk.LegacyPrefixes.api1710("net.minecraft.block.")) {
                try {
                    Class<?> c = Class.forName(prefix + simple, false, Block.class.getClassLoader());
                    if (declared.isAssignableFrom(c) && !java.lang.reflect.Modifier.isAbstract(c.getModifiers()) && hasVanillaConstructor(c)) {
                        return (Class<? extends T>) c;
                    }
                } catch (ClassNotFoundException | LinkageError ignored) {
                    // not part of this modset's API
                }
            }
        }
        return declared;
    }

    private static boolean hasVanillaConstructor(Class<?> c) {
        try {
            c.getConstructor(VanillaInfo.class);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    /** Simple name -> simple name of the 1.7.10 superclass, for net/minecraft/block classes (from the legacy hierarchy table). */
    private static final Map<String, String> BLOCK_SUPERCLASSES = loadBlockSuperclasses();

    private static Map<String, String> loadBlockSuperclasses() {
        Map<String, String> out = new HashMap<>();
        String pkg = "net/minecraft/block/";
        try (var in = BlockBridge.class.getClassLoader().getResourceAsStream("legacyconnector/legacy/1.7.10/hierarchy.txt")) {
            if (in == null) return out;
            for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
                String[] p = line.split(" ");
                if (p.length < 2 || !p[0].startsWith(pkg) || !p[1].startsWith(pkg)) continue;
                String sub = p[0].substring(pkg.length()), sup = p[1].substring(pkg.length());
                if (sub.indexOf('/') < 0 && sup.indexOf('/') < 0 && !sup.equals("Block")) out.put(sub, sup);
            }
        } catch (java.io.IOException | RuntimeException e) {
            // no table: only the exact classes are tried
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static synchronized <T extends Block> T vanilla(String legacyName, Class<T> type) {
        String full = legacyName.indexOf(':') < 0 ? "minecraft:" + legacyName : legacyName;
        Block existing = BY_NAME.get(full);
        if (existing != null) return (T) existing;
        int id = VanillaFlattening.blockId(full);
        VanillaInfo info = new VanillaInfo(full, id, null);
        try {
            Class<? extends T> cls = runtimeClass(full.substring(full.indexOf(':') + 1), type);
            Constructor<? extends T> c;
            try {
                c = cls.getConstructor(VanillaInfo.class);
            } catch (NoSuchMethodException e) {
                c = type.getConstructor(VanillaInfo.class);
            }
            T block = c.newInstance(info);
            BY_NAME.put(full, block);
            NAMES.put(block, full);
            if (id >= 0) {
                BY_ID.putIfAbsent(id, block);
                IDS.put(block, id);
                block.mcc$registeredIdPlusOne = id + 1;
            }
            IdCache.invalidate();
            return block;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create vanilla wrapper " + type + " for " + legacyName, e);
        }
    }

    /** What every vanilla slot holds now: the vanilla wrapper, or the mod block that took the slot over. */
    public static synchronized java.util.List<Block> vanillaSlots() {
        java.util.List<Block> out = new ArrayList<>();
        for (Block b : BY_NAME.values()) if (b.mcc$vanilla != null) out.add(b);
        return out;
    }

    /** A mod-made block that replaced a vanilla singleton takes over the vanilla block's identity. */
    public static synchronized void adoptVanilla(Block replacement, Block original) {
        VanillaInfo info = original.mcc$vanilla;
        replacement.mcc$vanilla = info;
        BY_NAME.put(info.legacyName(), replacement);
        NAMES.put(replacement, info.legacyName());
        if (info.legacyId() >= 0) {
            BY_ID.put(info.legacyId(), replacement);
            IDS.put(replacement, info.legacyId());
            replacement.mcc$registeredIdPlusOne = info.legacyId() + 1;
        }
        IdCache.invalidate();
        // the world keeps the vanilla block; reading it back answers the replacement, as 1.7.10's id table did after the swap
        // (LOTR's structures compare world.getBlock(...) with Blocks.fence, which now holds its LOTRBlockFenceVanilla)
        MODERN_WRAPPERS.replaceAll((modern, legacy) -> legacy == original ? replacement : legacy);
        PER_STATE_BLOCKS.replaceAll((state, legacy) -> legacy == original ? replacement : legacy);
        java.util.Set<net.minecraft.world.level.block.Block> moderns = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (int meta = 0; meta < 16; meta++) {
            try {
                moderns.add(stateOfVanilla(info, meta).getBlock());
            } catch (RuntimeException ignored) {
                // a metadata the block never had
            }
        }
        if (!dev.modding.legacyconnector.core.perf.Perf.BLOCK_LOOKUP_CACHE) return;
        for (var modern : moderns) {
            if (modern instanceof dev.modding.legacyconnector.core.perf.LegacySlot slot && slot.legacyconnector$slot1710() == original) {
                slot.legacyconnector$setSlot1710(replacement);
            }
        }
    }

    /**
     * A mod put a block object of its own into another mod's block's registry slot (its id and name through the registry's tables, the
     * owner's static field, the item block's block field), as 1.7.10 add-ons did to extend another mod's block with a subclass: from now on
     * the original's modern blocks (base, flattened members, deepslate twin) run the replacement, and the replacement answers the original's
     * name, id and item. The modern blocks, their states, ids and items are unchanged; only the legacy code behind them changes. Works
     * after the registries are frozen (add-ons swap in postInit). A replacement that registered a modern block of its own stays a name/id
     * alias. Answers whether the block was adopted.
     */
    public static boolean adoptModBlock(Block replacement, Block original) {
        java.util.List<dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter> hosts;
        String name;
        synchronized (BlockBridge.class) {
            hosts = adoptModBlockLocked(replacement, original);
            if (hosts == null) return false;
            name = NAMES.get(original);
        }
        // outside this class's lock: ItemBridge's lock is taken before this one elsewhere, and the cache rebuild runs legacy code
        ItemBridge.adoptBlock(original, replacement);
        // what the replacement's constructor set (hardness, sound, light...), and the state caches built from the original's answers
        dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockCore.refreshSwapped(hosts);
        String by = swapOwner(replacement);
        LOG.info("Registry swap: {} now runs {} in place of {} (by {}; {} modern block(s){})", name != null ? name : "an unnamed block",
                replacement.getClass().getName(), original.getClass().getName(), by, hosts.size(),
                original.getClass().isInstance(replacement) ? "" : "; not a subclass: every hook was read again from its class");
        String lost = dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockCore.hostLimits(hosts.get(0), original, replacement);
        if (lost != null) LOG.warn("Registry swap of {}: {}", name != null ? name : original.getClass().getName(), lost);
        return true;
    }

    /** The table part of {@link #adoptModBlock}: the hosts rebound, or null when the swap is no adoption. */
    private static java.util.List<dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter> adoptModBlockLocked(Block replacement, Block original) {
        if (replacement == original || replacement.mcc$modern != null || original.mcc$modern == null) return null;
        var hosts = dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockCore.rebindAll(original, replacement);
        if (hosts.isEmpty()) return null;
        replacement.mcc$modern = original.mcc$modern;
        String name = NAMES.get(original);
        if (name != null) {
            BY_NAME.put(name, replacement);
            NAMES.put(replacement, name);
        }
        Integer id = IDS.get(original);
        if (id != null) {
            BY_ID.put(id, replacement);
            IDS.put(replacement, id);
            replacement.mcc$registeredIdPlusOne = id + 1;
        }
        int at = MOD_BLOCKS.indexOf(original);
        if (at >= 0) MOD_BLOCKS.set(at, replacement);
        IdCache.invalidate();
        MODERN_WRAPPERS.replaceAll((modern, legacy) -> legacy == original ? replacement : legacy);
        PER_STATE_BLOCKS.replaceAll((state, legacy) -> legacy == original ? replacement : legacy);
        if (dev.modding.legacyconnector.core.perf.Perf.BLOCK_LOOKUP_CACHE) {
            for (var modern : BuiltInRegistries.BLOCK) {
                if (modern instanceof dev.modding.legacyconnector.core.perf.LegacySlot slot && slot.legacyconnector$slot1710() == original) {
                    slot.legacyconnector$setSlot1710(replacement);
                }
            }
        }
        return hosts;
    }

    /** The legacy mod that swapped a block in: the one whose code is running, else the owner of the replacement's class. */
    private static String swapOwner(Block replacement) {
        var active = dev.modding.legacyconnector.v1_7_10.LegacyModContainer1710.active();
        if (active != null) return active.getModId();
        String owner = modIdOf(replacement.getClass());
        return owner != null ? owner : "an unknown mod";
    }

    /** Called from the wrapper constructor: copies modern properties into the legacy fields. */
    public static void initVanilla(Block block, VanillaInfo info) {
        BlockState state = stateOfVanilla(info, 0);
        float hardness = state.getBlock().defaultDestroyTime();
        float resistance = state.getBlock().getExplosionResistance();
        block.mcc$setVanillaProperties(hardness, resistance, state.getLightEmission(), state.canOcclude() ? 255 : 0, state.isRandomlyTicking());
        MODERN_WRAPPERS.putIfAbsent(state.getBlock(), block);
    }

    public static Material vanillaMaterial(VanillaInfo info) {
        BlockState s = stateOfVanilla(info, 0);
        if (s.isAir()) return Material.air;
        // Tags (fluid tags too) are not bound while mods load: lava is told by its fluid type. Mods compare materials by identity
        // (Thaumcraft's crucible heats only over Material.lava or Material.fire), so these must be the shared constants.
        if (s.liquid()) return s.getFluidState().getType().isSame(net.minecraft.world.level.material.Fluids.LAVA) ? Material.lava : Material.water;
        // Block tags are not bound while mods load, so the material comes from the block's class, sound and name.
        var block = s.getBlock();
        String path = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).getPath();
        if (block instanceof net.minecraft.world.level.block.BaseFireBlock) return Material.fire;
        if (block instanceof net.minecraft.world.level.block.NetherPortalBlock || block instanceof net.minecraft.world.level.block.EndPortalBlock) return Material.portal;
        if (block instanceof net.minecraft.world.level.block.TntBlock) return Material.tnt;
        if (block instanceof net.minecraft.world.level.block.CactusBlock) return Material.cactus;
        if (block instanceof net.minecraft.world.level.block.WebBlock) return Material.web;
        if (block instanceof net.minecraft.world.level.block.CakeBlock) return Material.cake;
        if (block instanceof net.minecraft.world.level.block.AnvilBlock) return Material.anvil;
        if (block instanceof net.minecraft.world.level.block.piston.PistonBaseBlock || block instanceof net.minecraft.world.level.block.piston.PistonHeadBlock) return Material.piston;
        if (block instanceof net.minecraft.world.level.block.CarpetBlock) return Material.carpet;
        if (block instanceof net.minecraft.world.level.block.SpongeBlock || block instanceof net.minecraft.world.level.block.WetSpongeBlock) return Material.sponge;
        if (block instanceof net.minecraft.world.level.block.DragonEggBlock) return Material.dragonEgg;
        if (path.equals("packed_ice") || path.equals("blue_ice")) return Material.packedIce;
        if (block instanceof net.minecraft.world.level.block.IceBlock || path.equals("ice")) return Material.ice;
        if (block instanceof net.minecraft.world.level.block.SnowLayerBlock) return Material.snow;
        if (path.equals("snow_block")) return Material.craftedSnow;
        if (path.equals("pumpkin") || path.equals("carved_pumpkin") || path.equals("jack_o_lantern") || path.equals("melon")) return Material.gourd;
        if (block instanceof net.minecraft.world.level.block.RedstoneLampBlock) return Material.redstoneLight;
        if (block instanceof net.minecraft.world.level.block.RedStoneWireBlock || block instanceof net.minecraft.world.level.block.DiodeBlock
                || block instanceof net.minecraft.world.level.block.LeverBlock || block instanceof net.minecraft.world.level.block.ButtonBlock
                || block instanceof net.minecraft.world.level.block.TorchBlock) {
            return Material.circuits;
        }
        var sound = s.getSoundType();
        if (block instanceof net.minecraft.world.level.block.LeavesBlock) return Material.leaves;
        if (block instanceof net.minecraft.world.level.block.SpreadingSnowyDirtBlock) return Material.grass;
        if (block instanceof net.minecraft.world.level.block.SandBlock || path.endsWith("sand") && !path.contains("stone")) return Material.sand;
        if (sound == net.minecraft.world.level.block.SoundType.WOOL) return Material.cloth;
        if (path.equals("dirt") || path.equals("coarse_dirt") || path.equals("podzol") || path.equals("farmland") || path.equals("dirt_path")
                || path.equals("rooted_dirt")) {
            return Material.ground;
        }
        if (path.equals("clay")) return Material.clay;
        if (path.equals("gravel")) return Material.sand;
        if (sound == net.minecraft.world.level.block.SoundType.WOOD && block.defaultBlockState().blocksMotion()) return Material.wood;
        if (s.canBeReplaced() && !s.blocksMotion()) return Material.vine;
        if (!s.blocksMotion()) return Material.plants;
        if (s.getSoundType() == net.minecraft.world.level.block.SoundType.GLASS) return Material.glass;
        if (s.getSoundType() == net.minecraft.world.level.block.SoundType.METAL) return Material.iron;
        if (s.getSoundType() == net.minecraft.world.level.block.SoundType.WOOD) return Material.wood;
        return Material.rock;
    }

    private static BlockState stateOfVanilla(VanillaInfo info, int meta) {
        if (info.modern() instanceof net.minecraft.world.level.block.Block b) return b.defaultBlockState();
        return info.legacyId() >= 0 ? VanillaFlattening.state(info.legacyId(), meta) : Blocks.AIR.defaultBlockState();
    }

    // ------------------------------------------------------------------ mod registration

    private static final java.util.Set<String> DERIVED_NAMES = new java.util.HashSet<>();

    /**
     * The registry name of a block a 1.4.7/1.5.2 mod registered without one: its unlocalized name, which the numeric-id versions never needed to be unique
     * (ExtrabiomesXL's four quarter logs are four blocks all named extrabiomes.log.quarter; the duplicates were dropped, so 2x2 trees were built of one block's
     * bark corner on every side, #357). A later block with a taken name gets its id appended.
     */
    public static synchronized String uniqueDerivedName(Block block, String name) {
        LegacyModContainer1710 owner = LegacyModContainer1710.active();
        if (DERIVED_NAMES.add((owner == null ? "" : owner.getModId()) + ":" + name)) return name;
        return name + "." + nextId;
    }

    /**
     * The own name of legacy content with the given name key ({@code tile.x}, {@code item.x}) for a numbered id (core/NameMappings): its English
     * name (the jar's en_US lang file, or a name registered in code before the content), else the key itself; NameMappings makes the path.
     */
    public static String ownName(String unlocalized) {
        if (unlocalized == null) return null;
        String english = dev.modding.legacyconnector.core.pack.GeneratedTranslations.get("en_US", unlocalized + ".name");
        String path = dev.modding.legacyconnector.core.NameMappings.ownPath(english);
        return path != null ? path : unlocalized;
    }

    /**
     * The own name of an item's damage value for its id: its English name when that tells it apart from damage 0; else its display name
     * (a mod that names its subtypes in {@code getItemStackDisplayName}, a colour or tier in front of one shared name key) when that does;
     * else the shared English name (the subtype then keeps a number: nothing names it).
     */
    public static String subtypeOwnName(legacyconnector.v1_7_10.net.minecraft.item.Item item, int meta) {
        String own = ownName(unlocalized(item, meta));
        if (own != null && !own.equals(ownName(unlocalized(item, 0)))) return own;
        String display = displayPath(item, meta);
        if (display != null && !display.equals(displayPath(item, 0))) return display;
        return own;
    }

    /** The name key of an item's damage value when it differs from damage 0's (null when every subtype shares one). */
    public static String subtypeKey(legacyconnector.v1_7_10.net.minecraft.item.Item item, int meta) {
        String key = unlocalized(item, meta);
        return key != null && !key.equals(unlocalized(item, 0)) ? key : null;
    }

    private static String unlocalized(legacyconnector.v1_7_10.net.minecraft.item.Item item, int meta) {
        try {
            return item.getUnlocalizedName(new legacyconnector.v1_7_10.net.minecraft.item.ItemStack(item, 1, meta));
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** The id path of an item stack's display name (formatting codes dropped), null when the mod cannot name it yet. */
    private static String displayPath(legacyconnector.v1_7_10.net.minecraft.item.Item item, int meta) {
        try {
            String name = item.getItemStackDisplayName(new legacyconnector.v1_7_10.net.minecraft.item.ItemStack(item, 1, meta));
            if (name == null) return null;
            return dev.modding.legacyconnector.core.NameMappings.ownPath(name.replaceAll("§.", ""));
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** An id a block or an item already has. */
    public static boolean idTaken(ResourceLocation id) {
        return BuiltInRegistries.BLOCK.containsKey(id) || BuiltInRegistries.ITEM.containsKey(id);
    }

    public static void register(Block block, Class<? extends ItemBlock> itemClass, String name, String modId, Object[] itemArgs) {
        // Forge ignores the id: the name is the active mod's, see ItemBridge.register
        if (LegacyModContainer1710.active() != null) modId = null;
        registerLocked(block, itemClass, name, modId, itemArgs);
    }

    private static synchronized void registerLocked(Block block, Class<? extends ItemBlock> itemClass, String name, String modId, Object[] itemArgs) {
        if (NAMES.containsKey(block)) {
            LOG.warn("Legacy block {} registered twice (as {})", block, name);
            return;
        }
        if (name == null) {
            String unlocalized = block.getUnlocalizedName();
            name = unlocalized != null && !unlocalized.isEmpty() ? unlocalized.replaceFirst("^tile\\.", "") : block.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
        }
        LegacyModContainer1710 owner = LegacyModContainer1710.active();
        // Immibis Core registers the blocks of every Immibis mod from its own code, so no mod is "active" then: the mod whose package holds the
        // block's class owns it (otherwise RedLogic's gates would be minecraft:redlogic.gates).
        dev.modding.legacyconnector.core.LegacyModRecord byPackage = owner == null && modId == null ? ownerByPackage(block.getClass()) : null;
        String legacyDomain = modId != null ? modId : owner != null ? owner.getModId() : byPackage != null ? byPackage.legacyId : "minecraft";
        // a mod passing its own id gets its own namespace too (a copy next to another version's copy has its own, LegacyModRecord.modernId)
        String namespace = owner != null && (modId == null || modId.equalsIgnoreCase(owner.record().legacyId)) ? owner.record().modernId
                : byPackage != null ? byPackage.modernId : Ids.modernModId(legacyDomain);
        ResourceLocation derivedId = new ResourceLocation(namespace, Ids.normalizePath(name).replace('/', '_'));
        // a mapping list may give an unreadable name a readable one (blocks.names, core/NameMappings); the derived id stays an alias
        ResourceLocation id = dev.modding.legacyconnector.core.NameMappings.mappedOrOwnName(dev.modding.legacyconnector.core.NameMappings.Kind.BLOCK_ITEM,
                derivedId, legacyDomain, () -> ownName(block.getUnlocalizedName()), BlockBridge::idTaken, derivedId.getPath(), name);
        String legacyName = legacyDomain + ":" + name;

        LegacyBlockAdapter adapter = (LegacyBlockAdapter) LegacyRegistrar.register(BuiltInRegistries.BLOCK, id, (net.minecraft.world.level.block.Block) LegacyBlockAdapter.create(block));
        if (!id.equals(derivedId)) {
            aliasRenamed(BuiltInRegistries.BLOCK, derivedId, id);
            aliasRenamed(BuiltInRegistries.ITEM, derivedId, id); // its item block keeps the block's id
        }
        block.mcc$modern = adapter.block();
        BY_NAME.put(legacyName, block);
        NAMES.put(block, legacyName);
        int numeric = nextId++;
        if (numeric >= 2256 && numeric <= 2267) {
            nextId = 2268;
            numeric = nextId++;
        }
        BY_ID.put(numeric, block);
        IDS.put(block, numeric);
        block.mcc$registeredIdPlusOne = numeric + 1;
        IdCache.invalidate();
        MOD_BLOCKS.add(block);
        VanillaEquivalents.consider(block, legacyName);
        registerDeepVariant(block, adapter, id);
        if (GENERATOR_MODS.contains(namespace)) considerHiddenOre(block, namespace);

        if (itemClass != null) {
            ItemBlock item = instantiateItemBlock(itemClass, block, itemArgs);
            if (item != null) ItemBridge.registerBlockItem(item, block, id, legacyName);
        }
    }

    /** Old id -> renamed id in a registry: a world saved with the old one loads with the new one (core/registry/RenamedIds). */
    static void aliasRenamed(net.minecraft.core.Registry<?> registry, ResourceLocation old, ResourceLocation now) {
        dev.modding.legacyconnector.core.registry.RenamedIds.add(registry.key(), old, now);
    }

    /**
     * Whether {@code old -> now} may be added: not a self alias, {@code old} is no registered entry, the alias is not there already
     * (a block item asks for the pair its block asked for before; NeoForge 21.1.222 reports that as a loop) and {@code now} does not lead back to {@code old}.
     */
    static boolean aliasable(ResourceLocation old, ResourceLocation now, java.util.function.Predicate<ResourceLocation> registered,
            java.util.function.UnaryOperator<ResourceLocation> resolve) {
        if (old.equals(now) || registered.test(old)) return false;
        if (now.equals(resolve.apply(old))) return false;
        return !old.equals(resolve.apply(now));
    }

    /**
     * Forge 1.5.2/1.6.4 blocks that a mod constructed (which put them in {@code Block.blocksList}) and never passed to
     * {@code GameRegistry.registerBlock}: the game still had them, with whatever item the mod wrote to {@code Item.itemsList}
     * (Forestry's ore block). They are registered under their unlocalized name, for the mod whose phase constructed them ({@link #implicitOwner}).
     */
    public static synchronized int registerImplicit() {
        implicitSweepDone = true;
        return 0;
    }

    public static synchronized int registerImplicitDeclared() {
        return 0;
    }

    /** Set once the end-of-loading sweep ran: registries are frozen after it, so nothing registers on demand any more. */
    private static boolean implicitSweepDone;

    public static synchronized boolean registerImplicitNow(Block block) {
        return false;
    }

    public static dev.modding.legacyconnector.core.LegacyModRecord implicitOwner(Object obj) {
        if (obj.getClass().getName().startsWith("legacyconnector.")) return null;
        return ownerOf(obj.getClass());
    }

    /** Id of the legacy mod that owns {@code cls} (its package, else the longest shared package prefix), or null. */
    public static String modIdOf(Class<?> cls) {
        dev.modding.legacyconnector.core.LegacyModRecord m = ownerByPackage(cls);
        if (m == null) m = ownerOf(cls);
        return m == null ? null : m.legacyId;
    }

    /** The legacy mod whose main class lives in the package of (or above) {@code cls}; null when no mod's own package contains it. */
    static dev.modding.legacyconnector.core.LegacyModRecord ownerByPackage(Class<?> cls) {
        String name = cls.getName();
        dev.modding.legacyconnector.core.LegacyModRecord best = null;
        int bestLen = 0;
        for (var m : dev.modding.legacyconnector.core.LegacyMods.all()) {
            String main = m.mainClassName;
            int dot = main == null ? -1 : main.lastIndexOf('.');
            if (dot <= 0) continue;
            String pkg = main.substring(0, dot + 1);
            if (pkg.indexOf('.') != pkg.lastIndexOf('.') && name.startsWith(pkg) && pkg.length() > bestLen) {
                best = m;
                bestLen = pkg.length();
            }
        }
        return best;
    }

    /** The legacy mod whose main class shares the longest package prefix with {@code cls}. */
    static dev.modding.legacyconnector.core.LegacyModRecord ownerOf(Class<?> cls) {
        dev.modding.legacyconnector.core.LegacyModRecord best = null;
        int bestLen = -1;
        String name = cls.getName();
        for (var m : dev.modding.legacyconnector.core.LegacyMods.all()) {
            String main = m.mainClassName == null ? "" : m.mainClassName;
            int i = 0;
            int n = Math.min(main.length(), name.length());
            int lastDot = 0;
            while (i < n && main.charAt(i) == name.charAt(i)) {
                if (main.charAt(i) == '.') lastDot = i;
                i++;
            }
            if (lastDot > bestLen) {
                bestLen = lastDot;
                best = m;
            }
        }
        return best;
    }

    /**
     * Ores that generate deep (legacy y=0 is modern y=-64) get a deepslate twin, placed instead of the ore where the rock is
     * deepslate. The twin is the same legacy block (drops, hardness, behaviour), without an item of its own.
     */
    private static void registerDeepVariant(Block block, LegacyBlockAdapter adapter, ResourceLocation id) {
        if (!isOre(block, id.getPath()) || adapter instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyEntityHost) return;
        // a twin only for stone ores: the registry name and the block's unlocalized name may say another ground (nether_, end_, sand...)
        if (groundByName(block, id.getPath()) != null) {
            NON_STONE.add(block);
            skippedTwin(id);
            return;
        }
        // decided after postInit, when the mod's generators have said what they replace (a nether ore the name does not betray)
        NAMED_CANDIDATES.add(new Object[] {block, adapter, id});
    }

    /** Ores a world generator puts into rock other than stone (or whose names say so): no deepslate twin unless a generator also uses stone. */
    private static final java.util.Set<Block> NON_STONE = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** Ores a generator puts into stone. */
    private static final java.util.Set<Block> STONE_GENERATED = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private static final List<Object[]> NAMED_CANDIDATES = new ArrayList<>();

    /** Whether the ore's host rock is known not to be stone (names or generator target). */
    public static boolean nonStoneHost(Block block) {
        return NON_STONE.contains(block) && !STONE_GENERATED.contains(block);
    }

    /** The ground the block's names say ({@link dev.modding.legacyconnector.v1_12_2.bridge.OreHost#of}), or null for stone. */
    static String groundByName(Block block, String path) {
        List<String> texts = new ArrayList<>();
        texts.add(path);
        try {
            String n = block.getUnlocalizedName();
            if (n != null) texts.add(n);
        } catch (RuntimeException | LinkageError e) {
            // the registry name alone
        }
        return dev.modding.legacyconnector.v1_12_2.bridge.OreHost.of(texts, null);
    }

    /** A block that gets no twin keeps saved worlds readable: a twin id of an earlier build reads as the plain ore. */
    private static void skippedTwin(ResourceLocation id) {
        aliasRenamed(BuiltInRegistries.BLOCK, new ResourceLocation(id.getNamespace(), id.getPath() + "_deepslate"), id);
    }

    /** After postInit, before the subtype blocks are made: the twins of the name-detected ores whose generators did not say another rock. */
    public static synchronized void registerNamedTwins() {
        List<Object[]> todo = new ArrayList<>(NAMED_CANDIDATES);
        NAMED_CANDIDATES.clear();
        for (Object[] c : todo) {
            Block block = (Block) c[0];
            ResourceLocation id = (ResourceLocation) c[2];
            if (nonStoneHost(block)) {
                skippedTwin(id);
                continue;
            }
            if (((LegacyBlockAdapter) c[1]).deepVariant() != null) continue;
            registerDeepVariantUnchecked(block, (LegacyBlockAdapter) c[1], id);
        }
    }

    private static void registerDeepVariantUnchecked(Block block, LegacyBlockAdapter adapter, ResourceLocation id) {
        try {
            LegacyBlockAdapter twin = LegacyBlockAdapter.create(block);
            LegacyRegistrar.register(BuiltInRegistries.BLOCK, new ResourceLocation(id.getNamespace(), id.getPath() + "_deepslate"),
                    (net.minecraft.world.level.block.Block) twin);
            adapter.linkDeepVariant(twin);
            DEEP_VARIANTS.add(block);
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("No deepslate variant for {}: {}", id, e.toString());
        }
    }

    /**
     * A legacy {@code WorldGenMinable} that puts {@code ore} into stone: the block is an ore whatever its name, material or render type
     * (Xycraft's ore block is not Material.rock and has its own render type), so it gets a deepslate twin too. Called when the generator is
     * built (preInit/init/postInit, while the registries are open); a twin that cannot be registered any more is skipped.
     */
    public static synchronized void oreGeneratedInStone(Block ore, Block target) {
        if (ore == null || target == null) return;
        if (target != legacyconnector.v1_7_10.net.minecraft.init.Blocks.stone) {
            NON_STONE.add(ore); // netherrack, end stone, sand, gravel, another mod's rock: the generator says where this ore sits
            return;
        }
        STONE_GENERATED.add(ore);
        if (!(ore.mcc$modern instanceof LegacyBlockAdapter adapter) || adapter.deepVariant() != null || adapter.isDeepVariant()
                || adapter instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyEntityHost) return;
        if (!dev.modding.legacyconnector.core.LegacyLifecycle.isRegistrationOpen()) return;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(adapter.block());
        if (id == null || BuiltInRegistries.BLOCK.containsKey(new ResourceLocation(id.getNamespace(), id.getPath() + "_deepslate"))) return;
        registerDeepVariantUnchecked(ore, adapter, id);
    }

    /**
     * A full rock (or iron) block registered under an {@code ore...} ore dictionary name: it gets its deepslate twin (the name need not say
     * "ore"). The ore can be one metadata value of a block that also holds machines, so the block may be a {@code BlockContainer} with a
     * renderer of its own as long as the registered value is a full opaque cube without a tile entity (Applied Energistics' Certus ore, #359).
     */
    public static synchronized void oreRegisteredInOreDict(ItemBlock item, int damage, String oreName) {
        Block block = item.mcc$block();
        if (block != null && dev.modding.legacyconnector.v1_12_2.bridge.OreHost.of(List.of(oreName), null) != null) {
            NON_STONE.add(block); // oreNetherCopper, oreEndTin, oreSand...: not a stone ore
            return;
        }
        if (block == null) return;
        // a shared multi-metadata ore block with both stone and non-stone subtypes still hosts stone ores
        STONE_GENERATED.add(block);
        if (!(block.mcc$modern instanceof LegacyBlockAdapter adapter) || adapter.deepVariant() != null || adapter.isDeepVariant()) return;
        if (!dev.modding.legacyconnector.core.LegacyLifecycle.isRegistrationOpen()) return;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(adapter.block());
        if (id == null || BuiltInRegistries.BLOCK.containsKey(new ResourceLocation(id.getNamespace(), id.getPath() + "_deepslate"))) return;
        try {
            int meta = damage == legacyconnector.v1_7_10.net.minecraftforge.oredict.OreDictionary.WILDCARD_VALUE ? 0 : item.getMetadata(damage) & 15;
            if (block.getMaterial() != Material.rock && block.getMaterial() != Material.iron) return;
            if (block.hasTileEntity(meta)) return;
            if (block.getRenderType() != 0 && !block.isOpaqueCube()) return;
        } catch (RuntimeException | LinkageError e) {
            return;
        }
        registerDeepVariantUnchecked(block, adapter, id);
    }

    private static final List<Supplier<Block>[]> PENDING_ORES = new ArrayList<>();

    /** An id-era {@code new WorldGenMinable(id, ...)} whose ore block is not constructed yet: retried by {@link #flushPendingOreTwins}. */
    @SuppressWarnings("unchecked")
    public static synchronized void oreGeneratedInStoneLater(Supplier<Block> ore, Supplier<Block> target) {
        PENDING_ORES.add(new Supplier[] {ore, target});
    }

    /** After postInit (registration still open): the ores of generators that were built before their block existed get their twin. */
    public static synchronized void flushPendingOreTwins() {
        List<Supplier<Block>[]> todo = new ArrayList<>(PENDING_ORES);
        PENDING_ORES.clear();
        for (Supplier<Block>[] pair : todo) {
            try {
                oreGeneratedInStone(pair[0].get(), pair[1].get());
            } catch (RuntimeException | LinkageError e) {
                // no twin for it
            }
        }
    }

    /**
     * A mod that registers a world generator and has full, ore-hard rock blocks that no name marks as ore (Forestry's one "resources" block with
     * apatite/copper/tin metas, generated by the mod's own vein generator that only builds when the first chunk generates, after the registries
     * closed): its rock blocks get a deepslate twin. A twin is inert where the block is never generated into deepslate. Called for every
     * registered generator while the registries are open.
     */
    public static synchronized void generatorRegistered() {
        LegacyModContainer1710 owner = LegacyModContainer1710.active();
        if (owner == null) return;
        String ns = owner.record().modernId;
        GENERATOR_MODS.add(ns);
        if (!dev.modding.legacyconnector.core.LegacyLifecycle.isRegistrationOpen()) return;
        for (Block block : new ArrayList<>(MOD_BLOCKS)) considerHiddenOre(block, ns);
    }

    /** Namespaces of the mods that registered a world generator. */
    private static final java.util.Set<String> GENERATOR_MODS = new java.util.HashSet<>();

    /** Storage-named rock blocks already logged (a block is considered again for each generator its mod registers). */
    private static final java.util.Set<ResourceLocation> STORAGE_NAMED_LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void considerHiddenOre(Block block, String ns) {
        if (!(block.mcc$modern instanceof LegacyBlockAdapter adapter) || adapter.deepVariant() != null || adapter.isDeepVariant()
                || adapter instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyEntityHost) return;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(adapter.block());
        if (id == null || !id.getNamespace().equals(ns)) return;
        if (nonStoneHost(block) || groundByName(block, id.getPath()) != null) return;
        try {
            if (block.hasTileEntity() || block.getMaterial() != Material.rock || block.getRenderType() != 0) return;
            float hardness = block.getHardness(0);
            if (hardness < 2.0F || hardness > 5.0F) return;
        } catch (RuntimeException | LinkageError e) {
            return;
        }
        if (BuiltInRegistries.BLOCK.containsKey(new ResourceLocation(id.getNamespace(), id.getPath() + "_deepslate"))) return;
        registerDeepVariantUnchecked(block, adapter, id);
    }

    private static final List<Block> DEEP_VARIANTS = new ArrayList<>();

    /** Blocks that have a deepslate twin. */
    public static synchronized List<Block> blocksWithDeepVariant() {
        return new ArrayList<>(DEEP_VARIANTS);
    }

    /**
     * A full rock block whose name has "ore" as a word ({@code oreCopper}, {@code copper_ore}, {@code tile.ore.tin}, not {@code core}).
     * The names are checked first: the block's own methods run during registration only for ore-named blocks (RotaryCraft's
     * getRenderType initialises its machine registry, which needs blocks not registered yet: the class failed for good and the mod with it).
     */
    static boolean isOre(Block block, String name) {
        if (!oreNamed(block, name)) return false;
        try {
            // a renderer of its own says renderAsNormalBlock false for a full cube too (one that adds a glow or an overlay, #721): the opaque cube decides
            return block.getMaterial() == Material.rock && (block.getRenderType() == 0 || block.isOpaqueCube());
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private static boolean oreNamed(Block block, String name) {
        for (Class<?> c = block.getClass(); c != null && c != Block.class; c = c.getSuperclass()) {
            String n = c.getSimpleName();
            if (n.endsWith("Ore") || n.endsWith("Ores") || n.startsWith("BlockOre")) return true;
        }
        for (String word : name.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT).split("[^a-z0-9]+")) {
            if (word.equals("ore") || word.equals("ores")) return true;
            // 1.4.7 to 1.6.4 names are one lowercase word ("copperore", "tinore"): a word ending in "ore" (as OreBackgrounds.isOreName)
            if (word.length() > 4 && word.endsWith("ore") && !word.endsWith("store") && !NOT_ORE_WORDS.contains(word)) return true;
        }
        return false;
    }

    /** Words that end in "ore" without being ores. */
    private static final java.util.Set<String> NOT_ORE_WORDS = java.util.Set.of("core", "more", "store", "score", "before", "ignore", "restore",
            "explore", "shore", "chore", "bore", "snore", "pore", "spore", "fore", "adore", "galore", "lore", "sore", "wore", "tore", "yore");

    private static ItemBlock instantiateItemBlock(Class<? extends ItemBlock> cls, Block block, Object[] args) {
        Object[] full = new Object[(args == null ? 0 : args.length) + 1];
        full[0] = block;
        if (args != null) System.arraycopy(args, 0, full, 1, args.length);
        outer:
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length != full.length) continue;
            for (int i = 0; i < p.length; i++) {
                if (full[i] != null && !box(p[i]).isInstance(full[i])) continue outer;
            }
            try {
                c.setAccessible(true);
                return (ItemBlock) c.newInstance(full);
            } catch (ReflectiveOperationException e) {
                LOG.error("Could not construct item block {} for {}", cls.getName(), block, e);
                return null;
            }
        }
        LOG.error("No matching constructor on {} for (Block{} extra args)", cls.getName(), args == null ? "" : ", " + args.length);
        return null;
    }

    private static Class<?> box(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == boolean.class) return Boolean.class;
        if (c == float.class) return Float.class;
        if (c == double.class) return Double.class;
        if (c == long.class) return Long.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        return Character.class;
    }

    // ------------------------------------------------------------------ lookups

    public static synchronized Block byName(String name) {
        String full = name.indexOf(':') < 0 ? "minecraft:" + name : name;
        Block b = BY_NAME.get(full);
        if (b != null) return b;
        // Case-insensitive legacy ids ("IC2:blockOre") and modern names of other mods.
        Block ci = BY_NAME.getIgnoreCase(full);
        if (ci != null) return ci;
        // Configs name blocks by their unlocalized name ("Railcraft:tile.railcraft.ore") where the block was registered as "ore".
        int colon = full.indexOf(':');
        String path = full.substring(colon + 1);
        if (path.startsWith("tile.")) {
            String ns = full.substring(0, colon + 1);
            String bare = path.substring("tile.".length());
            Block stripped = BY_NAME.getIgnoreCase(ns + bare);
            if (stripped == null) {
                int dot = bare.indexOf('.');
                if (dot > 0 && bare.substring(0, dot).equalsIgnoreCase(full.substring(0, colon))) stripped = BY_NAME.getIgnoreCase(ns + bare.substring(dot + 1));
            }
            if (stripped != null) return stripped;
        }
        ResourceLocation rl = ResourceLocation.tryParse(full.toLowerCase(java.util.Locale.ROOT));
        if (rl != null && BuiltInRegistries.BLOCK.containsKey(rl)) return rawLegacyBlock(dev.modding.legacyconnector.core.host.HostRegistries.get(BuiltInRegistries.BLOCK, rl).defaultBlockState());
        return null;
    }

    public static synchronized String nameOf(Block block) {
        String n = NAMES.get(block);
        if (n != null) return n;
        if (block != null && block.mcc$vanilla != null) return block.mcc$vanilla.legacyName();
        return block == null ? null : RegistryNamespaced.replacementName(block);
    }

    public static int idOf(Block block) {
        // 1.7.10's block registry numbered null (no block) as 0, the air block
        if (block == null) return 0;
        // registered ids live on the block too (written with IDS, never removed): no lock for the common case
        int registered = block.mcc$registeredIdPlusOne;
        if (registered != 0) return registered - 1;
        if (block.mcc$vanilla == null && RegistryNamespaced.replacedBy(block) instanceof Block original && original != block) return idOf(original);
        // A modern-only block (beehive, bee nest, other modern mods' blocks) gets an id that byId resolves back (its item's
        // where possible, as 1.7.10 ItemBlocks shared their block's id); -1 made Thaumcraft's scans look up a null item.
        // Looked up outside this class's lock (it takes ItemBridge's); remembered until ids or registries change (IdCache).
        if (block.mcc$vanilla == null || block.mcc$vanilla.legacyId() >= 0) return -1;
        int gen = IdCache.generation();
        int cached = IdCache.read(block.mcc$modernIdCache, gen);
        if (cached != Integer.MIN_VALUE) return cached;
        int id = ItemBridge.modernOnlyBlockId(block);
        block.mcc$modernIdCache = IdCache.pack(gen, id);
        return id;
    }

    /** The legacy id registered for a block, or -1 (no modern-only id: ItemBridge.idOf uses it and must not recurse). */
    static int registeredIdOf(Block block) {
        return block == null ? -1 : block.mcc$registeredIdPlusOne - 1;
    }

    /** The block registered under a numeric id, without resolving item ids (ItemBridge.byId uses it: the two must not call each other). */
    public static Block registeredById(int id) {
        Block b;
        synchronized (BlockBridge.class) {
            ensureVanilla();
            b = BY_ID.get(id);
        }
        return b != null ? b : modernById(id);
    }

    /** A modern-only block by an id in the {@link #MODERN_BLOCK_ID_BASE} range, or null. */
    private static Block modernById(int id) {
        if (id < MODERN_BLOCK_ID_BASE) return null;
        net.minecraft.world.level.block.Block modern = BuiltInRegistries.BLOCK.byId(id - MODERN_BLOCK_ID_BASE);
        if (modern == null || modern instanceof LegacyBlockAdapter) return null;
        Block b = rawLegacyBlock(modern.defaultBlockState());
        return idOf(b) == id ? b : null;
    }

    public static Block byId(int id) {
        Block b = registeredById(id);
        if (b != null) return b;
        // 1.7.10 ItemBlocks share their block's id, so mods probe Block.blockRegistry with item ids
        // (ForgeMultipart's IMC check); item ids here are separate, so resolve them through the item.
        return id >= 4096 ? ItemBridge.blockOf(ItemBridge.byId(id)) : null;
    }

    /** The generated Blocks class creates every vanilla wrapper; make sure it ran before any lookup. */
    private static void ensureVanilla() {
        if (vanillaReady) return;
        try {
            Class.forName("legacyconnector.v1_7_10.net.minecraft.init.Blocks", true, BlockBridge.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
        // Class.forName cost half of the render thread's time with a minimap mod reading every block of every section (Crafting Dead, #188).
        // Ready once the generated class's last constant is assigned (a call during its own static initializer returns early, before that).
        try {
            var c = Class.forName("legacyconnector.v1_7_10.net.minecraft.init.Blocks", false, BlockBridge.class.getClassLoader());
            var fields = c.getDeclaredFields();
            if (fields.length > 0 && fields[fields.length - 1].get(null) != null) vanillaReady = true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // stays on the slow path
        }
    }

    private static volatile boolean vanillaReady;

    /**
     * 1.7.10's {@code Block.getBlockFromItem} was {@code getBlockById(Item.getIdFromItem(item))} on FML's block registry, which
     * answers its default ({@code Blocks.air}) for an id without a block: an item that places no block (or null) gives air, never
     * null. Mods rely on it: DragonAPI's {@code BlockKey} throws on a null block, so its wood/ore lookups by item
     * ({@code ModWoodList.getModWood(ItemStack)}) failed for every plain item (ChromatiCraft's crystal furnace NEI handler).
     */
    public static Block fromItem(Item item) {
        Block b = item instanceof ItemBlock ib ? ib.mcc$block() : item == null ? null : ItemBridge.blockOf(item);
        if (b != null) return b;
        synchronized (BlockBridge.class) {
            ensureVanilla();
            return BY_ID.get(0);
        }
    }

    // ------------------------------------------------------------------ state translation

    /**
     * The legacy block of a modern state. Called for every legacy block read (World.getBlock) on the server thread and on every
     * world generation thread: the answer for a modern block never changes once made, so it is kept on the block itself
     * ({@code perf.blockLookupCache}) and only the first lookup per modern block takes the bridge's lock.
     */
    public static Block legacyBlock(BlockState state) {
        return rawLegacyBlock(dev.modding.legacyconnector.api.internal.BlockReadAs.as1710(state)); // an addon's read-as pairing (LegacyBlocks.readAs)
    }

    /**
     * The legacy block of a modern state as it is, without an addon's read-as pairing ({@code LegacyBlocks.readAs}): for writes, which must
     * keep the block that is there, and for conversions of a state that was already read through the pairing.
     */
    public static Block rawLegacyBlock(BlockState state) {
        var modern = state.getBlock();
        if (modern instanceof LegacyBlockAdapter a) return (Block) a.legacy();
        if (modern == net.minecraft.world.level.block.Blocks.LAVA || modern == net.minecraft.world.level.block.Blocks.WATER) {
            // A settled liquid of any level is the "still" block, as 1.7.10 worlds held it (Blocks.lava, Blocks.water; flowing_* only while it moved): legacy structure
            // checks compare against Blocks.lava (Thaumcraft's infernal furnace never formed, its middle lava was read as flowing_lava).
            Block still = stillLiquid(state);
            if (still != null) return still;
        }
        // (no slot: unit tests, which run without the mixins)
        if (dev.modding.legacyconnector.core.perf.Perf.BLOCK_LOOKUP_CACHE && modern instanceof dev.modding.legacyconnector.core.perf.LegacySlot slot) {
            Object known = slot.legacyconnector$slot1710();
            if (known == PER_STATE) return perStateBlock(state);
            if (known != null) return (Block) known;
            if (VanillaFlattening.splitsAcrossIds(modern)) {
                slot.legacyconnector$setSlot1710(PER_STATE);
                return perStateBlock(state);
            }
            Block made = legacyBlockLocked(state);
            slot.legacyconnector$setSlot1710(made);
            return made;
        }
        if (VanillaFlattening.splitsAcrossIds(modern)) return perStateBlock(state);
        return legacyBlockLocked(state);
    }

    /** Marker in a modern block's lookup slot: its legacy block depends on the state (slab or double slab, lit or unlit furnace). */
    private static final Object PER_STATE = new Object();
    private static final Map<BlockState, Block> PER_STATE_BLOCKS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The legacy block of a state of a modern block that several legacy ids flattened into. Thaumcraft's jar check compares
     * {@code Blocks.wooden_slab} by identity, and every slab used to read as the double slab (the lowest id), with metadata 0.
     */
    private static Block perStateBlock(BlockState state) {
        Block known = PER_STATE_BLOCKS.get(state);
        if (known != null) return known;
        int key = VanillaFlattening.nearestLegacyKey(state);
        Block b = null;
        if (key >= 0) {
            ensureVanilla();
            synchronized (BlockBridge.class) {
                b = BY_ID.get(key >> 4);
            }
        }
        if (b == null) b = legacyBlockLocked(state);
        PER_STATE_BLOCKS.put(state, b);
        return b;
    }

    private static Block stillLiquid(BlockState state) {
        if (!(state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock)) return null;
        ensureVanilla();
        synchronized (BlockBridge.class) {
            return BY_NAME.get(state.getBlock() == net.minecraft.world.level.block.Blocks.LAVA ? "minecraft:lava" : "minecraft:water");
        }
    }

    private static synchronized Block legacyBlockLocked(BlockState state) {
        if (state.getBlock() instanceof LegacyBlockAdapter a) return (Block) a.legacy();
        Block wrapper = MODERN_WRAPPERS.get(state.getBlock());
        if (wrapper != null) return wrapper;
        // void and cave air (above the build height, in caves) are 1.7.10's air: as wrappers they had a full collision box
        // (Mystcraft's linking raised the player through "solid" void air forever)
        if (state.isAir() && state.getBlock() != net.minecraft.world.level.block.Blocks.AIR) {
            ensureVanilla();
            Block air = BY_ID.get(0);
            if (air != null) {
                MODERN_WRAPPERS.put(state.getBlock(), air);
                return air;
            }
        }
        ensureVanilla();
        int key = VanillaFlattening.legacyKey(state);
        Block b = key >= 0 ? BY_ID.get(key >> 4) : null;
        if (b == null) {
            // Modern-only block (new vanilla content, other modern mods): a single-meta wrapper.
            ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            b = new Block(new VanillaInfo(rl.toString(), -1, state.getBlock()));
            BY_NAME.putIfAbsent(rl.toString(), b);
            NAMES.putIfAbsent(b, rl.toString());
        }
        MODERN_WRAPPERS.put(state.getBlock(), b);
        return b;
    }

    public static int legacyMeta(BlockState state) {
        state = dev.modding.legacyconnector.api.internal.BlockReadAs.as1710(state); // an addon's read-as pairing (LegacyBlocks.readAs)
        if (state.getBlock() instanceof LegacyBlockAdapter) return LegacyBlockAdapter.metaOf(state);
        if (!dev.modding.legacyconnector.core.perf.Perf.BLOCK_LOOKUP_CACHE
                || !((Object) state instanceof dev.modding.legacyconnector.core.perf.LegacyStateSlot slot)) return vanillaMeta(state);
        // a vanilla state's metadata depends on the state alone (the flattening table): remembered on the state, plus one
        int known = slot.legacyconnector$meta1710();
        if (known != 0) return known - 1;
        int meta = vanillaMeta(state);
        slot.legacyconnector$setMeta1710(meta + 1);
        return meta;
    }

    /** {@code state} was already read through the read-as pairing ({@link #legacyMeta}): converted as it is, so a pairing applies once. */
    private static int vanillaMeta(BlockState state) {
        Block wrapper = rawLegacyBlock(state);
        if (wrapper.mcc$vanilla == null || wrapper.mcc$vanilla.legacyId() < 0) return 0;
        // a chest (single, or either half of a pair) has no state table: its metadata is the facing, 2 north, 3 south, 4 west, 5 east, as in 1.7.10
        if (state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock && state.hasProperty(net.minecraft.world.level.block.ChestBlock.FACING)) {
            return state.getValue(net.minecraft.world.level.block.ChestBlock.FACING).get3DDataValue();
        }
        // nearest: a state 1.7.10 never had as such (a lower door half hinged right, a waterlogged stair) reads as the legacy state
        // sharing most of its properties, not as the block's first metadata (a door's facing would read as east)
        int key = VanillaFlattening.settledKey(VanillaFlattening.nearestLegacyKey(state));
        return key >= 0 && key >> 4 == wrapper.mcc$vanilla.legacyId() ? key & 15 : 0;
    }

    private static final java.util.Set<Block> UNREGISTERED_WARNED = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    /**
     * Forge 1.7.10's {@code Block.rotateBlock} default for the game's own blocks ({@code RotationHelper.rotateVanillaBlock}): wrenches rotate stairs,
     * pistons, furnaces, dispensers, logs and the like about {@code axis}. A facing the block has turns by Forge's rotation matrix; any other block of
     * a vertical axis takes the modern quarter turn ({@code BlockState.rotate}: logs, stairs, chests...). Done on the server only; the client call answers
     * whether the block would turn, so the wrench swings.
     */
    public static boolean rotateVanilla(Block block, legacyconnector.v1_7_10.net.minecraft.world.World world, int x, int y, int z,
            legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection axis) {
        net.minecraft.world.level.Level level = world == null ? null : world.mcc$fullLevel();
        if (level == null || axis == null || axis == legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection.UNKNOWN) return false;
        net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(x, y, z);
        BlockState state = level.getBlockState(pos);
        if (legacyBlock(state) != block) return false;
        BlockState turned = null;
        for (net.minecraft.world.level.block.state.properties.Property<?> property : state.getProperties()) {
            if (property instanceof net.minecraft.world.level.block.state.properties.DirectionProperty facing
                    && (facing == net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING
                            || facing == net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING_HOPPER)) {
                var from = legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection.getOrientation(state.getValue(facing).get3DDataValue());
                var to = from.getRotation(axis).mcc$modern();
                if (to != null && to != state.getValue(facing) && facing.getPossibleValues().contains(to)) turned = state.setValue(facing, to);
                break;
            }
        }
        if (turned == null && state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS)
                && axis != legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection.UP
                && axis != legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection.DOWN) {
            // a log turned about a horizontal axis: upright becomes lying across that axis's perpendicular, lying across it becomes upright
            var current = state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS);
            var about = axis.mcc$modern().getAxis();
            net.minecraft.core.Direction.Axis next = current == about ? null
                    : current == net.minecraft.core.Direction.Axis.Y ? (about == net.minecraft.core.Direction.Axis.X ? net.minecraft.core.Direction.Axis.Z
                            : net.minecraft.core.Direction.Axis.X) : net.minecraft.core.Direction.Axis.Y;
            if (next != null) turned = state.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS, next);
        }
        if (turned == null && (axis == legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection.UP
                || axis == legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection.DOWN)) {
            BlockState r = state.rotate(axis == legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection.UP
                    ? net.minecraft.world.level.block.Rotation.CLOCKWISE_90 : net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90);
            if (r != state) turned = r;
        }
        if (turned == null) return false;
        if (!level.isClientSide) level.setBlock(pos, turned, net.minecraft.world.level.block.Block.UPDATE_ALL);
        return true;
    }

    public static BlockState toModern(Block block, int meta) {
        if (block == null) return Blocks.AIR.defaultBlockState();
        var equivalent = VanillaEquivalents.block(block, meta);
        if (equivalent != null) return equivalent.defaultBlockState();
        if (block.mcc$modern instanceof LegacyBlockAdapter a) return a.stateForMeta(meta);
        if (block.mcc$vanilla != null) return supported(stateOfVanilla(block.mcc$vanilla, meta));
        if (UNREGISTERED_WARNED.add(block)) LOG.warn("Legacy block {} used in the world before it was registered; placing air (logged once per block)", block);
        return Blocks.AIR.defaultBlockState();
    }

    /**
     * The legacy stack a pick-block of a vanilla (or modern-only) block state gives: the modern block's clone stack (birch leaves,
     * sugar cane, crop seeds, the wool of its colour) as a legacy stack, which maps back to the 1.7.10 item and damage that
     * mods key data by (Thaumcraft's aspects for leaves:2 or the reeds item). Null when the block has no item (fire, portals).
     */
    public static legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacyPick(BlockState state, net.minecraft.world.level.LevelReader level,
            net.minecraft.core.BlockPos pos) {
        net.minecraft.world.item.ItemStack modern;
        try {
            modern = level != null ? state.getBlock().getCloneItemStack(level, pos, state) : new net.minecraft.world.item.ItemStack(state.getBlock());
        } catch (RuntimeException e) {
            modern = new net.minecraft.world.item.ItemStack(state.getBlock());
        }
        if (modern.isEmpty()) return null;
        return legacyconnector.v1_7_10.net.minecraft.item.ItemStack.mcc$wrap(modern.copyWithCount(1));
    }

    /**
     * A vanilla leaf block placed from legacy code (a world generator's trees, a mod's setBlock) must not start out as an unsupported leaf: the
     * modern state's {@code distance} defaults to 7, and the block is then random ticking and decays within minutes (dropping saplings and sticks
     * all over: Erebus's jungle trees). 1.7.10 leaves only decayed once no log was near, which the first neighbour update finds out again; the
     * distance is recomputed by the leaves themselves from then on, as it is for vanilla's own trees.
     */
    private static BlockState supported(BlockState state) {
        if (state.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock && state.hasProperty(net.minecraft.world.level.block.LeavesBlock.DISTANCE)
                && state.getValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE) == 7 && !state.getValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT)) {
            return state.setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE, 1);
        }
        return state;
    }

    public static BlockState withMeta(BlockState current, int meta) {
        if (current.getBlock() instanceof LegacyBlockAdapter a) return a.stateForMeta(meta);
        // a write keeps the block that is there: the read-as pairing only changes what legacy code reads
        return toModern(rawLegacyBlock(current), meta);
    }

    public static net.minecraft.world.level.block.Block modernBlock(Block block) {
        return toModern(block, 0).getBlock();
    }
}
