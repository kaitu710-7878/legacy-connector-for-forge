package dev.modding.legacyconnector.v1_12_2.bridge;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import legacyconnector.v1_12_2.net.minecraft.block.Block;
import legacyconnector.v1_12_2.net.minecraft.block.state.IBlockState;
import net.minecraft.world.level.block.state.BlockState;
import dev.modding.legacyconnector.core.flatten.VanillaFlattening;
import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block;

/**
 * Converts between 1.12.2 block states (properties) and modern ones: the META property of a legacy block, or for vanilla blocks the
 * 1.12 numeric id and metadata through the game's flattening table (stone:1 is granite, a lit furnace is LIT=true), so vanilla states
 * keep their properties both ways when the legacy block is an instance of its own class (Blocks.STONE is a BlockStone).
 */
public final class StatesBridge1122 {
    private StatesBridge1122() {}

    /** Modern state -> legacy vanilla state (legacy states are interned, as modern ones are). */
    private static final Map<BlockState, Object> TO_LEGACY = new ConcurrentHashMap<>();
    /** Legacy vanilla state -> modern state. */
    private static final Map<IBlockState, BlockState> TO_MODERN = new ConcurrentHashMap<>();
    /** A sentinel for "no legacy state" in {@link #TO_LEGACY}. */
    private static final Object NONE = new Object();

    /** The legacy block of a modern block (a legacy mod block or a vanilla one), or null. */
    public static Block legacyBlock(BlockState state) {
        state = dev.modding.legacyconnector.api.internal.BlockReadAs.as1122(state); // an addon's read-as pairing (LegacyBlocks.readAs)
        // a vanilla block a mod replaced in the registry (VanillaSwap1122) reads as the mod's block
        var swap = VanillaSwap1122.swapOf(state.getBlock());
        if (swap != null) return swap.replacement();
        if (state.getBlock() instanceof Legacy1122Block b) return b.legacy();
        IBlockState legacy = vanillaToLegacy(state);
        if (legacy != null) return legacy.getBlock();
        Block vanilla = Vanilla1122.legacyBlockOf(state.getBlock());
        if (vanilla != null || state.isAir()) return vanilla;
        if (state.getFluidState().is(net.minecraft.tags.FluidTags.WATER) && underwaterPlant(state)) return legacyconnector.v1_12_2.net.minecraft.init.Blocks.WATER;
        return Vanilla1122.standInBlock(state.getBlock());
    }

    /** A legacy block took the place of another one for the same modern block: the states are looked up again. */
    static void forgetLegacy() {
        LEGACY_CHANGES.incrementAndGet(); // before the clear: an answer still being made is dropped by its own thread
        TO_LEGACY.clear();
    }

    /** Counts {@link #forgetLegacy} calls. */
    private static final java.util.concurrent.atomic.AtomicInteger LEGACY_CHANGES = new java.util.concurrent.atomic.AtomicInteger();

    public static IBlockState toLegacy(BlockState state) {
        state = dev.modding.legacyconnector.api.internal.BlockReadAs.as1122(state); // an addon's read-as pairing (LegacyBlocks.readAs)
        // a vanilla block a mod replaced in the registry (VanillaSwap1122): the mod's block's state of the same metadata
        var swap = VanillaSwap1122.swapOf(state.getBlock());
        return swap != null ? VanillaSwap1122.read(swap, toLegacyRead(state)) : toLegacyRead(state);
    }

    private static IBlockState toLegacyRead(BlockState state) {
        if (state.getBlock() instanceof Legacy1122Block b) {
            try {
                return stateOfMeta(b.legacy(), state.getValue(Legacy1122Block.META));
            } catch (RuntimeException | LinkageError e) {
                return b.legacy().getDefaultState();
            }
        }
        IBlockState legacy = vanillaToLegacy(state);
        if (legacy != null) return legacy;
        Block vanilla = Vanilla1122.legacyBlockOf(state.getBlock());
        // an underwater plant 1.12.2 never had (seagrass, kelp, a bubble column): 1.12 had plain water there, and legacy generators test for
        // liquid to stay off the sea, so it reads as water rather than as its (rock) stand-in
        if (vanilla == null && !state.isAir() && state.getFluidState().is(net.minecraft.tags.FluidTags.WATER) && underwaterPlant(state)) {
            return legacyconnector.v1_12_2.net.minecraft.init.Blocks.WATER.getDefaultState();
        }
        // a block 1.12.2 never had (a barrel, a modern mod's machine): its own stand-in, so legacy code does not see air where it stands
        if (vanilla == null && !state.isAir()) {
            vanilla = Vanilla1122.standInBlock(state.getBlock());
            // a 1.7.10 mod's block: its metadata is the stand-in's
            int meta = dev.modding.legacyconnector.core.crossversion.CrossVersion.foreignMeta("1.12.2", state);
            if (meta > 0) return vanilla.getStateFromMeta(meta);
        }
        return vanilla == null ? null : vanilla.getDefaultState();
    }

    /** Whether a block standing in water is a plant or column with nothing to collide with (seagrass, kelp, bubble columns), not a waterlogged solid. */
    private static boolean underwaterPlant(BlockState state) {
        try {
            return !state.blocksMotion() && state.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO).isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The legacy state of a modern vanilla state by its 1.12 id and metadata, or null when 1.12 had no such block. */
    private static IBlockState vanillaToLegacy(BlockState state) {
        boolean useSlot = dev.modding.legacyconnector.core.perf.Perf.BLOCK_LOOKUP_CACHE
                && LEGACY_CHANGES.get() == 0
                && state instanceof dev.modding.legacyconnector.core.perf.LegacyStateSlot;
        if (useSlot) {
            Object slotVal = ((dev.modding.legacyconnector.core.perf.LegacyStateSlot) state).legacyconnector$state1122();
            if (slotVal != null) return slotVal == NONE ? null : (IBlockState) slotVal;
        }
        Object known = TO_LEGACY.get(state);
        if (known != null) {
            if (useSlot && LEGACY_CHANGES.get() == 0) {
                ((dev.modding.legacyconnector.core.perf.LegacyStateSlot) state).legacyconnector$setState1122(known);
            }
            return known == NONE ? null : (IBlockState) known;
        }
        int changes = LEGACY_CHANGES.get();
        IBlockState out = null;
        try {
            // mods compare with Blocks.LAVA and Blocks.WATER (So Many Enchantments' cooled lava counts the lava around it, #717)
            int key = VanillaFlattening.settledKey(VanillaFlattening.nearestLegacyKey(state));
            String name = key < 0 ? null : VanillaFlattening.legacyName(key >> 4);
            if (name != null) {
                Block block = Registries1122.BLOCKS.find(new legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation(name));
                // only a block of its own class has the properties of the metadata (a plain wrapper keeps the old answer)
                if (block != null && (!block.getBlockState().getProperties().isEmpty() || block.mcc$modern == state.getBlock())) {
                    out = block.getStateFromMeta(savedMeta(name, key, state));
                }
            }
        } catch (RuntimeException | LinkageError e) {
            out = null;
        }
        Object answer = out == null ? NONE : out;
        TO_LEGACY.put(state, answer);
        if (LEGACY_CHANGES.get() != changes) {
            TO_LEGACY.remove(state, answer); // looked up while a block was replaced
        } else if (useSlot && changes == 0) {
            ((dev.modding.legacyconnector.core.perf.LegacyStateSlot) state).legacyconnector$setState1122(answer);
        }
        return out;
    }

    /**
     * The metadata of a flattened key that 1.12.2 itself wrote. The flattening upgrades metadata a block never wrote too (a torch's 0, a ladder's
     * 0 and 1) and gives it the state of a real one, and the reverse table keeps the lowest key: an east wall torch read back as torch
     * metadata 0 (1.12 reads that as a standing torch), a north ladder as ladder 0, so every turned or placed state of those came back wrong.
     * A key 1.12 never saved gives way to the one of the same block that flattens to the same state and that 1.12 saved.
     */
    private static int savedMeta(String name, int key, BlockState state) {
        int meta = key & 15;
        var row = VanillaTable1122.block(name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name);
        if (row == null || row.canonical(meta) == meta) return meta;
        int id = key >> 4;
        for (int m = 0; m < 16; m++) {
            if (row.canonical(m) == m && VanillaFlattening.state(id, m) == state) return m;
        }
        return meta;
    }

    private static final IBlockState[] NO_META_FIXES = new IBlockState[0];
    private static final int META_FIX_STATE_LIMIT = 4096;

    /**
     * The legacy state a mod block's metadata stands for. 1.12 kept the state object in the world, so a block whose getStateFromMeta does not
     * read back what its getMetaFromState wrote still kept its state until the chunk reloaded; here every read goes through the metadata. For
     * such a metadata (a powered beam relay writes {@code facing | 8} and reads the facing as {@code byIndex(meta % 6)}) the answer is the
     * block's valid state that writes it, the one sharing most properties with what getStateFromMeta answered; otherwise getStateFromMeta.
     */
    public static IBlockState stateOfMeta(Block block, int meta) {
        IBlockState[] fixes = block.mcc$metaReads;
        if (fixes == null) block.mcc$metaReads = fixes = metaFixes(block);
        IBlockState fix = fixes.length == 0 ? null : fixes[meta & 15];
        return fix != null ? fix : block.getStateFromMeta(meta);
    }

    /**
     * The per-block table behind {@link #stateOfMeta}, built once per block (on the first metadata read, then kept in
     * {@code Block.mcc$metaReads}) only from that block's own {@code getStateFromMeta}, {@code getMetaFromState} and valid states; there is no
     * list of blocks. For each metadata 0-15 whose read-back does not write the same metadata again, the entry is the valid state that does,
     * sharing most properties with the read; every other entry is null (getStateFromMeta answers). Blocks with more than 4096 valid states, or
     * whose methods throw, get the empty table.
     */
    static IBlockState[] metaFixes(Block block) {
        try {
            var valid = block.getBlockState().getValidStates();
            if (valid.size() > META_FIX_STATE_LIMIT) return NO_META_FIXES;
            IBlockState[] out = null;
            for (int m = 0; m < 16; m++) {
                IBlockState read = canonical(block.getStateFromMeta(m));
                if (read == null || (block.getMetaFromState(read) & 15) == m) continue;
                IBlockState best = null;
                int bestShared = -1;
                for (IBlockState candidate : valid) {
                    if ((block.getMetaFromState(candidate) & 15) != m) continue;
                    int shared = 0;
                    for (var e : candidate.getProperties().entrySet()) {
                        if (java.util.Objects.equals(e.getValue(), read.getProperties().get(e.getKey()))) shared++;
                    }
                    if (shared > bestShared) {
                        best = candidate;
                        bestShared = shared;
                    }
                }
                if (best == null) continue;
                if (out == null) out = new IBlockState[16];
                out[m] = best;
            }
            return out == null ? NO_META_FIXES : out;
        } catch (RuntimeException | LinkageError e) {
            return NO_META_FIXES;
        }
    }

    /**
     * Whether the block's metadata stands for this exact state, so that {@link #toModern} keeps all of it. A state with properties
     * the metadata does not store (a render part only the mod's renderer asks for, a connection from getActualState) is not.
     */
    public static boolean metaHolds(IBlockState state) {
        if (state == null) return true;
        state = canonical(state);
        try {
            Block block = state.getBlock();
            // an ExtendedBlockState's getStateFromMeta answers with its extended wrapper of the plain state (CoFH's machines): compared plain
            return state.equals(canonical(stateOfMeta(block, block.getMetaFromState(state))));
        } catch (RuntimeException | LinkageError e) {
            return true;
        }
    }

    /**
     * The block's own state instance with the properties of a state some mod wrapped or copied (EnderIO's BlockStateWrapperBase delegates the
     * properties to the state it wraps but is not equal to it): lookups by state identity and equals need the container's instance.
     */
    public static IBlockState canonical(IBlockState state) {
        if (state == null || state instanceof legacyconnector.v1_12_2.net.minecraft.block.state.BlockStateContainer.StateImplementation) return state;
        // the unlisted properties of an extended state are render data, not part of the state's identity
        if (state instanceof legacyconnector.v1_12_2.net.minecraftforge.common.property.IExtendedBlockState extended && extended.getClean() != null
                && extended.getClean() != state) return canonical(extended.getClean());
        try {
            IBlockState out = state.getBlock().getDefaultState();
            for (var e : state.getProperties().entrySet()) out = withValue(out, e.getKey(), e.getValue());
            return out;
        } catch (RuntimeException | LinkageError e) {
            return state;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static IBlockState withValue(IBlockState state, legacyconnector.v1_12_2.net.minecraft.block.properties.IProperty property, Comparable value) {
        return state.withProperty(property, value);
    }

    public static BlockState toModern(IBlockState state) {
        if (state == null) return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        Block legacy = state.getBlock();
        if (legacy.mcc$modern instanceof Legacy1122Block b) {
            int meta;
            try {
                meta = legacy.getMetaFromState(state) & 15;
            } catch (RuntimeException | LinkageError e) {
                meta = 0;
            }
            return SubtypeBlocks1122.canonical(b.stateForMeta(meta));
        }
        if (legacy.mcc$modern instanceof net.minecraft.world.level.block.Block vanilla) {
            if (state.getPropertyKeys().isEmpty()) return vanilla.defaultBlockState();
            BlockState known = TO_MODERN.get(state);
            if (known != null) return known;
            BlockState out = vanilla.defaultBlockState();
            try {
                var name = legacy.getRegistryName();
                int id = name == null || !"minecraft".equals(name.getNamespace()) ? -1 : VanillaFlattening.blockId(name.getPath());
                if (id >= 0) {
                    BlockState flat = VanillaFlattening.state(id, legacy.getMetaFromState(state) & 15);
                    if (flat != null && !flat.isAir()) out = flat;
                } else {
                    BlockState foreign = dev.modding.legacyconnector.core.crossversion.CrossVersion.foreignState("1.12.2", vanilla, legacy.getMetaFromState(state) & 15);
                    if (foreign != null && !foreign.isAir()) out = foreign;
                }
            } catch (RuntimeException | LinkageError e) {
                // the block's default state
            }
            TO_MODERN.put(state, out);
            return out;
        }
        // a legacy block without a registered modern block (a duplicate name, a failed registration) can not be stored in a chunk or sent to a client
        if (legacy.mcc$modern == null && UNREGISTERED_REPORTED.add(legacy.getClass().getName())) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/Blocks").warn("{} ({}) has no registered modern block; placing it places air instead",
                    legacy.getClass().getName(), legacy.getRegistryName());
        }
        return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
    }

    private static final java.util.Set<String> UNREGISTERED_REPORTED = java.util.concurrent.ConcurrentHashMap.newKeySet();
}
