package dev.modding.legacyconnector.v1_7_10.entity;

import dev.modding.legacyconnector.core.flags.Flags;
import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import legacyconnector.v1_7_10.net.minecraft.block.Block;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.TickEvent;
import dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter;
import dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockEntity;
import dev.modding.legacyconnector.v1_7_10.bridge.BlockBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Development check ({@code -Dlegacyconnector.entitySelfTest=true}, with the entity test): places every legacy block, 1.7.10 and 1.12.2 (two
 * metadata values) in a grid high above spawn, lets the world tick, right-clicks each with a fake player, and
 * reports blocks whose placement, tile entity, ticking or activation threw. Everything is removed afterwards.
 *
 * <p>Blocks gone after the ticks are split by why ({@link Gone}): a falling block fell, a flowing fluid level drained, the block's own support
 * check refuses the spot. Only the rest is "without a reason". Each is decided by the block's class and behaviour, never by its mod or name.
 */
public final class BlockSelfTest {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/BlockTest");
    private static final int[] METAS = {0, 1};
    private static final Map<String, String> PROBLEMS = new LinkedHashMap<>();
    private static final List<BlockPos> PLACED = new ArrayList<>();
    private static final List<String> NAMES = new ArrayList<>();
    /** The block and metadata value of each {@link #PLACED} position. */
    private static final List<net.minecraft.world.level.block.Block> BLOCKS = new ArrayList<>();
    private static final List<Integer> PLACED_METAS = new ArrayList<>();
    /** Indices of {@link #PLACED} holding a fluid level that is not a source (by the fluid's own answer right after placement). */
    private static final java.util.Set<Integer> FLOWING = new java.util.HashSet<>();
    /** Where a falling block entity started during the test, with the block it carries. */
    private static final Map<BlockPos, net.minecraft.world.level.block.Block> FELL = new java.util.HashMap<>();
    private static int ticks = -1;
    private static int placed;
    private static final Map<String, Integer> tilesWritten = new java.util.TreeMap<>();
    private static final Map<String, String> tilesWriteThrew = new java.util.TreeMap<>();
    private static int skipped;
    /** Metadata values of tile entity blocks that the mod itself makes no tile entity for (see {@link #unusedTileMeta}). */
    private static int unusedMetas;

    /**
     * A tile entity block whose legacy {@code createTileEntity} gives nothing for this metadata: the mod never places that value (ReactorCraft's
     * pipe block has machines at 2 and 3 only, BetterStorage's door and armor stand keep their container in the lower half), and 1.7.10 fails
     * there the same way. Placing it only reports the mod's own null tile entity as a problem. Such a value is still tried: a mod may make the tile
     * entity itself when the block is placed (Thermal Expansion 2's conduits return none from createTileEntity on a server and set theirs in
     * onBlockAdded), and the value is left out only when no tile entity of the mod's own stands there afterwards.
     */
    private static boolean unusedTileMeta(ServerLevel level, LegacyBlockAdapter adapter, int meta) {
        try {
            if (!(adapter.legacy() instanceof Block legacy) || !legacy.hasTileEntity(meta)) return false;
            return legacy.createTileEntity(legacyconnector.v1_7_10.net.minecraft.world.World.mcc$wrap(level), meta) == null;
        } catch (RuntimeException | LinkageError e) {
            return false; // unknown: test it
        }
    }
    /**
     * Places a value {@link #unusedTileMeta} found no tile entity for at the trial spot, tells whether the mod's own tile entity stands there afterwards
     * and takes the block away again. Failures count as none made: the value is then left out as before.
     */
    private static boolean makesOwnTile(ServerLevel level, BlockPos pos, BlockState state, net.minecraft.world.level.block.Block modernBlock) {
        boolean made;
        try {
            level.setBlock(pos, state, 3);
            if (!level.getBlockState(pos).is(modernBlock)) {
                level.setBlock(pos.below(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(pos, state, 3);
            }
            made = level.getBlockEntity(pos) instanceof LegacyBlockEntity l && l.legacy() != null;
        } catch (RuntimeException | LinkageError e) {
            made = false;
        }
        try {
            level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2 | 16 | 32);
        } catch (RuntimeException | LinkageError e) {
            // left as it is: the trial spot is not in the test's list
        }
        return made;
    }

    private static boolean stopping;

    /** Why a placed block is no longer there. */
    private enum Gone { FELL, FLOWED, UNSUPPORTED, WITHOUT_REASON }

    /** A fluid block placed as something else than a source: it drains away in 1.7.10 and 1.12.2 too. */
    private static boolean flowingLevel(ServerLevel level, BlockPos pos, net.minecraft.world.level.block.Block modernBlock, int meta) {
        try {
            if (modernBlock instanceof LegacyBlockAdapter a) {
                if (a.legacy() instanceof legacyconnector.v1_7_10.net.minecraftforge.fluids.BlockFluidClassic c) {
                    return !c.isSourceBlock(legacyconnector.v1_7_10.net.minecraft.world.World.mcc$wrap(level), pos.getX(), pos.getY(), pos.getZ());
                }
                return meta != 0 && a.legacy() instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockLiquid;
            }
            if (modernBlock instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block b) {
                if (b.legacy() instanceof legacyconnector.v1_12_2.net.minecraftforge.fluids.BlockFluidClassic c) {
                    return !c.isSourceBlock(dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122.wrap(level),
                            new legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos(pos.getX(), pos.getY(), pos.getZ()));
                }
                return meta != 0 && b.legacy() instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockLiquid;
            }
        } catch (RuntimeException | LinkageError e) {
            return false; // unknown: a vanished block is then reported
        }
        return false;
    }

    private static boolean isFluid(net.minecraft.world.level.block.Block block) {
        Object legacy = block instanceof LegacyBlockAdapter a ? a.legacy()
                : block instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block b ? b.legacy() : null;
        return legacy instanceof legacyconnector.v1_7_10.net.minecraftforge.fluids.BlockFluidBase
                || legacy instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockLiquid
                || legacy instanceof legacyconnector.v1_12_2.net.minecraftforge.fluids.BlockFluidBase
                || legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockLiquid;
    }

    private static boolean isFallingClass(net.minecraft.world.level.block.Block block) {
        return block instanceof LegacyBlockAdapter a && a.legacy() instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockFalling
                || block instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block b
                && b.legacy() instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockFalling;
    }

    /** Whether nothing stands where the block was placed. A block of air material (an invisible light source) is an air state itself. */
    static boolean gone(BlockState now, net.minecraft.world.level.block.Block placed) {
        return now.isAir() && !now.is(placed);
    }

    /** The reason the block of {@link #PLACED} entry {@code i}, now air, is gone. */
    private static Gone whyGone(ServerLevel level, int i) {
        BlockPos pos = PLACED.get(i);
        var block = BLOCKS.get(i);
        // a falling block entity left this spot with this block
        if (FELL.get(pos) == block) return Gone.FELL;
        // a falling block that dropped at once, without an entity: it rests below the grid
        if (isFallingClass(block)) {
            var p = new BlockPos.MutableBlockPos(pos.getX(), 0, pos.getZ());
            for (int y = level.getMaxBuildHeight() - 62; y >= level.getMinBuildHeight(); y--) {
                if (level.getBlockState(p.setY(y)).is(block)) return Gone.FELL;
            }
        }
        if (FLOWING.contains(i)) return Gone.FLOWED;
        // a fluid that moved (finite fluids spread, gases rise): it is next to or above where it was
        if (isFluid(block)) {
            for (int dy = -1; dy <= 40; dy++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if ((dx | dy | dz) != 0 && level.getBlockState(pos.offset(dx, dy, dz)).is(block)) return Gone.FLOWED;
            }
        }
        return refusesSpot(level, pos, block, PLACED_METAS.get(i)) ? Gone.UNSUPPORTED : Gone.WITHOUT_REASON;
    }

    /** Whether the block's own placement or stay check says it cannot be at the (now empty) spot: a plant without soil, a torch without a face. */
    private static boolean refusesSpot(ServerLevel level, BlockPos pos, net.minecraft.world.level.block.Block block, int meta) {
        try {
            if (block instanceof LegacyBlockAdapter a && a.legacy() instanceof Block legacy) {
                var world = legacyconnector.v1_7_10.net.minecraft.world.World.mcc$wrap(level);
                return !legacy.canPlaceBlockAt(world, pos.getX(), pos.getY(), pos.getZ()) || !legacy.canBlockStay(world, pos.getX(), pos.getY(), pos.getZ());
            }
            if (block instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block b) {
                var legacy = b.legacy();
                var world = dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122.wrap(level);
                var at = new legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos(pos.getX(), pos.getY(), pos.getZ());
                return !legacy.canPlaceBlockAt(world, at) || legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockBush bush
                        && !bush.canBlockStay(world, at, legacy.getStateFromMeta(meta));
            }
        } catch (RuntimeException | LinkageError e) {
            return false; // unknown: reported
        }
        return false;
    }

    private BlockSelfTest() {}

    public static void register() {
        if (!dev.modding.legacyconnector.core.flags.SelfTests.on("blocks")) return;
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener((ServerStartedEvent e) -> start(e.getServer()));
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent e) -> {
            if (SelfTestClock.ran()) tick(e.getServer());
        });
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.event.entity.EntityJoinLevelEvent e) -> {
            if (ticks >= 0 && ticks < 60 && !e.getLevel().isClientSide() && e.getEntity() instanceof net.minecraft.world.entity.item.FallingBlockEntity falling) {
                FELL.put(falling.blockPosition().immutable(), falling.getBlockState().getBlock());
            }
        });
        // Other dev fixtures stop the server early (the fixture mod after its own test): report what there is.
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.event.server.ServerStoppingEvent e) -> {
            if (ticks >= 0 && ticks < 60) {
                stopping = true;
                ticks = 59;
                SelfTestClock.end(e.getServer(), "block");
                tick(e.getServer());
            }
        });
    }

    private static void start(MinecraftServer server) {
        ServerLevel level = server.overworld();
        if (TileRoundTrip.mode().equals("check")) {
            // second run over the saved world: nothing is placed, tick 60 looks the first run's tile entities up
            ticks = 0;
            return;
        }
        BlockPos spawn = level.getSharedSpawnPos();
        int i = 0;
        // Inside the spawn chunks (already loaded): generating chunks one by one from here would take minutes.
        int baseX = spawn.getX() - 40, baseZ = spawn.getZ() - 40, y0 = level.getMaxBuildHeight() - 60;
        List<net.minecraft.world.level.block.Block> blocks = new ArrayList<>();
        for (Block legacy : BlockBridge.modBlocks()) if (legacy.mcc$modern != null) blocks.add(legacy.mcc$modern);
        for (var b : BuiltInRegistries.BLOCK) if (b instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block) blocks.add(b);
        java.util.List<String> leftOut = new java.util.ArrayList<>();
        // where a value without a tile entity is tried: 12 below the grid's middle, so the try and its removal touch no tested block
        BlockPos trial = new BlockPos(baseX + 41, y0 - 12, baseZ + 41);
        for (var modernBlock : blocks) {
            var key = BuiltInRegistries.BLOCK.getKey(modernBlock);
            if (key == null) continue;
            for (int meta : METAS) {
                int layer = i / 1600, cell = i % 1600;
                int x = baseX + (cell % 40) * 2, z = baseZ + (cell / 40) * 2, y = y0 + layer * 3;
                i++;
                BlockPos pos = new BlockPos(x, y, z);
                String name = key + (meta == 0 ? "" : "#" + meta);
                try {
                    if (!level.hasChunk(x >> 4, z >> 4)) {
                        skipped++;
                        continue;
                    }
                    BlockState state = modernBlock.defaultBlockState();
                    if (modernBlock instanceof LegacyBlockAdapter) {
                        state = state.setValue(LegacyBlockAdapter.META, meta);
                    } else if (modernBlock instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block m) {
                        state = m.stateForMeta(meta);
                    }
                    if (modernBlock instanceof LegacyBlockAdapter adapter && unusedTileMeta(level, adapter, meta) && !makesOwnTile(level, trial, state, modernBlock)) {
                        unusedMetas++;
                        if (leftOut.size() < 40) leftOut.add(name);
                        continue;
                    }
                    level.setBlock(pos, state, 3);
                    if (!level.getBlockState(pos).is(modernBlock)) {
                        // dropped at once for lack of support (torches, ladders, plants: as in 1.7.10, they need a face to stand on): give it a floor and place again
                        level.setBlock(pos.below(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
                        level.setBlock(pos, state, 3);
                    }
                    PLACED.add(pos);
                    NAMES.add(name);
                    BLOCKS.add(modernBlock);
                    PLACED_METAS.add(meta);
                    if (flowingLevel(level, pos, modernBlock, meta)) FLOWING.add(PLACED.size() - 1);
                    placed++;
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be instanceof LegacyBlockEntity l && l.legacy() == null && l.createFailed()) PROBLEMS.putIfAbsent(name, "tile entity creation threw");
                    if (modernBlock instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block m1122) {
                        // 1.12.2: World.setBlockState creates the tile entity at once, so a block that has one must host it right after the placement
                        boolean wants;
                        try {
                            wants = m1122.legacy().hasTileEntity(dev.modding.legacyconnector.v1_12_2.bridge.StatesBridge1122.stateOfMeta(m1122.legacy(), meta));
                            // (Forge's default hasTileEntity already answers true for an ITileEntityProvider; a mod that overrides it per state decides)
                        } catch (RuntimeException | LinkageError e) {
                            wants = false;
                        }
                        // a block that drops itself at once (no support under it: a tap, a wall receptacle) is checked by the "gone" list, not here
                        if (wants && level.getBlockState(pos).is(modernBlock) && !(be instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122BlockEntity)) PROBLEMS.putIfAbsent(name, "has a tile entity but no host block entity");
                        else if (be instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122BlockEntity h && h.legacy() == null) PROBLEMS.putIfAbsent(name, "host without a legacy tile entity");
                    }
                } catch (RuntimeException | LinkageError ex) {
                    PROBLEMS.putIfAbsent(name, "placement threw " + describe(ex));
                }
            }
        }
        startFluids(level, baseX, baseZ + 84, y0 + 20);
        biomeArrayTest(level, spawn);
        ticks = 0;
        SelfTestClock.begin(server, "block", 60);
        LOG.info("Placed {} legacy blocks for the self test ({} outside the loaded area, {} metadata values without the mod's own tile entity left out{})",
                placed, skipped, unusedMetas, leftOut.isEmpty() ? "" : ": " + String.join(", ", leftOut));
        if (dev.modding.legacyconnector.core.flags.Flags.CONTENT_IDS.on() || System.getenv("LEGACYCONNECTOR_CONTENT_IDS") != null) LOG.info("Placed block names: {}", new java.util.TreeSet<>(NAMES));
    }

    /**
     * What Biome Wand does: write a legacy biome id into {@code chunk.getBiomeArray()} and set {@code isModified}
     * (mod bytecode reaches the accessor). The modern chunk must report the new biome afterwards.
     */
    private static void biomeArrayTest(ServerLevel level, BlockPos spawn) {
        try {
            var world = legacyconnector.v1_7_10.net.minecraft.world.World.mcc$wrap(level);
            var chunk = world.getChunkFromBlockCoords(spawn.getX(), spawn.getZ());
            int index = (spawn.getZ() & 15) << 4 | (spawn.getX() & 15);
            byte[] biomes = chunk.getBiomeArray();
            byte before = biomes[index];
            byte target = (byte) (before == 2 ? 6 : 2); // desert, or swampland when it already is desert
            biomes[index] = target;
            legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk.mcc$set$isModified(chunk, true);
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, spawn.getX(), spawn.getZ());
            // the biome cell itself (getBiome would blur the position across neighbouring cells)
            var now = level.getNoiseBiome(net.minecraft.core.QuartPos.fromBlock(spawn.getX()), net.minecraft.core.QuartPos.fromBlock(y),
                    net.minecraft.core.QuartPos.fromBlock(spawn.getZ())).unwrapKey().map(k -> k.location().toString()).orElse("?");
            String expected = target == 2 ? "minecraft:desert" : "minecraft:swamp";
            if (now.equals(expected)) LOG.info("Biome array write-back: ok ({} -> {})", before, now);
            else LOG.warn("Biome array write-back FAILED: wrote legacy id {} (expected {}), world now has {} (chunk view {})", target, expected, now,
                    chunk.mcc$modern() == null ? "detached" : chunk.mcc$modern().getClass().getSimpleName());
        } catch (RuntimeException | LinkageError ex) {
            LOG.warn("Biome array write-back test threw {}", describe(ex));
        }
    }

    private static final List<Object[]> FLUIDS = new ArrayList<>();

    /**
     * A stone floor and ceiling with a full source of each flowing legacy fluid on the surface it settles on (the floor; the ceiling for
     * gases, which have negative density and rise): the fluid must spread by its own block ticks. The source is a full one (classic
     * fluids: metadata 0; finite fluids: all their quanta, a single quantum cannot spread by definition) and sits on the surface because a
     * mod's own {@code canDisplace} may stop it falling through air (Traincraft's fluids only displace liquids, as in Forge 1.7.10).
     */
    private static void startFluids(ServerLevel level, int baseX, int z, int y) {
        int k = 0;
        for (Block legacy : BlockBridge.modBlocks()) {
            if (!(legacy instanceof legacyconnector.v1_7_10.net.minecraftforge.fluids.BlockFluidBase fluid) || legacy.mcc$modern == null) continue;
            if (k >= 6) break;
            int x = baseX + 4 + k * 12;
            k++;
            if (!level.hasChunk(x >> 4, z >> 4)) continue;
            try {
                for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                    level.setBlock(new BlockPos(x + dx, y - 1, z + dz), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
                    level.setBlock(new BlockPos(x + dx, y + 6, z + dz), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
                    for (int dy = 0; dy < 6; dy++) {
                        level.setBlock(new BlockPos(x + dx, y + dy, z + dz), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
                    }
                }
                boolean rises = fluid.getDensity() < 0;
                int surface = rises ? y + 5 : y;
                int meta = fluid instanceof legacyconnector.v1_7_10.net.minecraftforge.fluids.BlockFluidFinite ? Math.max(0, fluid.getQuantaPerBlock() - 1) : 0;
                BlockPos pos = new BlockPos(x, surface, z);
                level.setBlock(pos, BlockBridge.toModern(legacy, meta), 3);
                FLUIDS.add(new Object[] {BuiltInRegistries.BLOCK.getKey(legacy.mcc$modern).toString(), legacy.mcc$modern, x, y, z, surface, fluid.getQuantaPerBlock()});
            } catch (RuntimeException | LinkageError ex) {
                PROBLEMS.putIfAbsent("fluid " + legacy, "placement threw " + describe(ex));
            }
        }
    }

    private static void checkFluids(ServerLevel level) {
        for (Object[] f : FLUIDS) {
            Object modern = f[1];
            net.minecraft.world.level.block.Block block = (net.minecraft.world.level.block.Block) modern;
            int x = (Integer) f[2], y = (Integer) f[3], z = (Integer) f[4], surface = (Integer) f[5], quanta = (Integer) f[6];
            int count = 0, floor = 0, bestFloor = 0;
            // (no player is near, so the world's own scheduled ticks do not run: tick the fluid blocks directly)
            try {
                for (int round = 0; round < 40; round++) {
                    for (int dy = 5; dy >= 0; dy--) for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                        BlockPos p = new BlockPos(x + dx, y + dy, z + dz);
                        BlockState st = level.getBlockState(p);
                        if (st.is(block)) st.tick(level, p, level.random);
                    }
                    // a fluid that removes itself at random (Witchery's disease) is judged by the most it covered at any time
                    int now = 0;
                    for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                        if (level.getBlockState(new BlockPos(x + dx, surface, z + dz)).is(block)) now++;
                    }
                    bestFloor = Math.max(bestFloor, now);
                }
            } catch (RuntimeException | LinkageError ex) {
                PROBLEMS.putIfAbsent("fluid " + f[0], "tick threw " + describe(ex));
            }
            for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                if (level.getBlockState(new BlockPos(x + dx, surface, z + dz)).is(block)) floor++;
                for (int dy = 0; dy < 6; dy++) if (level.getBlockState(new BlockPos(x + dx, y + dy, z + dz)).is(block)) count++;
            }
            floor = Math.max(floor, bestFloor);
            if (quanta < 2) LOG.info("Fluid {} has {} quantum per block and cannot spread ({} blocks)", f[0], quanta, count);
            else if (floor < 4) PROBLEMS.putIfAbsent("fluid " + f[0], "did not flow: " + count + " blocks, " + floor + " on its surface after 60 ticks");
            else LOG.info("Fluid {} flowed over {} surface blocks ({} blocks)", f[0], floor, count);
        }
    }

    private static String describe(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        StringBuilder where = new StringBuilder();
        int frames = 0;
        for (StackTraceElement e : root.getStackTrace()) {
            String c = e.getClassName();
            if (c.startsWith("net.minecraft.") || c.startsWith("java.") || c.startsWith("jdk.") || c.startsWith("com.mojang.")
                    || c.startsWith("net.neoforged.") || c.startsWith("cpw.") || c.startsWith("org.objectweb") || c.startsWith("sun.")) continue;
            where.append(frames == 0 ? " at " : " < ").append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(e.getMethodName())
                    .append(':').append(e.getLineNumber());
            if (++frames == 5) break;
        }
        return root + where.toString();
    }

    private static volatile String activationName;
    private static volatile long activationStart;
    private static volatile boolean watchdogStarted;

    /**
     * A legacy block's activation that never returns (a village spawner whose generator loops until it has found enough grass, which the test world
     * lacks) would freeze the whole test silently: after 30 s the stuck server thread's stack is logged once, naming the block.
     */
    private static void activationWatchdog(String name) {
        activationName = name;
        activationStart = System.currentTimeMillis();
        if (watchdogStarted) return;
        watchdogStarted = true;
        Thread server = Thread.currentThread();
        Thread t = new Thread(() -> {
            String reported = null;
            while (true) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                }
                String n = activationName;
                if (n != null && !n.equals(reported) && System.currentTimeMillis() - activationStart > 30_000) {
                    reported = n;
                    StringBuilder sb = new StringBuilder();
                    int frames = 0;
                    for (StackTraceElement e : server.getStackTrace()) {
                        sb.append("\n    at ").append(e);
                        if (++frames == 14) break;
                    }
                    LOG.error("BLOCK SELF TEST: the activation of {} has not returned after 30 s (a legacy loop that needs terrain the test world lacks?){}", n, sb);
                }
            }
        }, "legacyconnector-selftest-watchdog");
        t.setDaemon(true);
        t.start();
    }

    /** VisibleRayGenerator is a 1.7.10 IC2 source: its tile must load into IC2's EnergyNet and offer energy in daylight. */
    private static void visibleRayEnergyCheck(ServerLevel level) {
        for (int i = 0; i < PLACED.size(); i++) {
            if (!NAMES.get(i).startsWith("visibleraygenerator:")) continue;
            if (!(level.getBlockEntity(PLACED.get(i)) instanceof LegacyBlockEntity host) || host.legacy() == null) continue;
            Object tile = host.legacy();
            long oldTime = level.getDayTime();
            try {
                level.setDayTime(6000);
                tile.getClass().getMethod("updateSunVisibility").invoke(tile);
                Class<?> energyNet = loadEnergyNet(tile.getClass().getClassLoader());
                if (energyNet == null) {
                    LOG.warn("VISIBLE RAY ENERGY CHECK: IC2 EnergyNet API is not loadable");
                    continue;
                }
                Object instance = energyNet.getField("instance").get(null);
                Object offered = tile.getClass().getMethod("getOfferedEnergy").invoke(tile);
                Object stats = instance == null ? null : instance.getClass()
                        .getMethod("getNodeStats", tile.getClass().getSuperclass().getSuperclass()).invoke(instance, tile);
                LOG.info("VISIBLE RAY ENERGY CHECK: {} offeredEnergy={} nodeStats={}", NAMES.get(i), offered, stats);
                // addedToEnergyNet is a translated virtual field (the raw field stays false); the EnergyNet node and offered EU are the proof
                if (instance == null || stats == null || ((Number) offered).doubleValue() <= 0.0D) {
                    PROBLEMS.putIfAbsent("visibleraygenerator:energy", "EnergyNet integration not active");
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                PROBLEMS.putIfAbsent("visibleraygenerator:energy", "energy check threw " + describe(e));
                LOG.warn("VISIBLE RAY ENERGY CHECK FAILED for {}: {}", NAMES.get(i), describe(e));
            } finally {
                level.setDayTime(oldTime);
            }
        }
    }

    private static Class<?> loadEnergyNet(ClassLoader preferred) {
        for (ClassLoader loader : new ClassLoader[] {preferred, BlockSelfTest.class.getClassLoader(), Thread.currentThread().getContextClassLoader()}) {
            try {
                return Class.forName("ic2.api.energy.EnergyNet", true, loader);
            } catch (ClassNotFoundException | LinkageError ignored) {
                // try the next loader
            }
        }
        return null;
    }

    private static void tick(MinecraftServer server) {
        if (ticks < 0 || ++ticks != 60) return;
        ServerLevel level = server.overworld();
        var player = FakePlayerFactory.get(level, new GameProfile(UUID.nameUUIDFromBytes("legacyconnector-block-test".getBytes()), "[LegacyConnectorTest]"));
        legacyconnector.v1_7_10.net.minecraft.world.World.MCC_TEST_PLAYERS.add(player);
        checkFluids(level);
        visibleRayEnergyCheck(level);
        int survived = 0, activated = 0;
        Map<String, Integer> vanished = new java.util.TreeMap<>();
        java.util.List<String> goneNames = new java.util.ArrayList<>();
        int[] why = new int[Gone.values().length];
        java.util.List<String> withoutReason = new java.util.ArrayList<>();
        // before the activations and removals below change what stands around them
        for (int i = 0; i < PLACED.size(); i++) {
            if (!gone(level.getBlockState(PLACED.get(i)), BLOCKS.get(i))) continue;
            Gone gone = whyGone(level, i);
            why[gone.ordinal()]++;
            if (gone == Gone.WITHOUT_REASON) withoutReason.add(NAMES.get(i));
        }
        for (int i = 0; i < PLACED.size(); i++) {
            BlockPos pos = PLACED.get(i);
            String name = NAMES.get(i);
            BlockState state = level.getBlockState(pos);
            if (gone(state, BLOCKS.get(i))) {
                vanished.merge(name.contains(":") ? name.substring(0, name.indexOf(':')) : name, 1, Integer::sum);
                goneNames.add(name);
                continue;
            }
            survived++;
            // a tile entity must be able to write its NBT: a failing write saves nothing (the chunk keeps its last good data at best)
            if (level.getBlockEntity(pos) instanceof LegacyBlockEntity l && l.legacy() != null) {
                try {
                    l.legacy().writeToNBT(new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound());
                    tilesWritten.merge(l.legacy().getClass().getSimpleName(), 1, Integer::sum);
                    if (TileRoundTrip.mode().equals("place")) TileRoundTrip.fill(pos, name, l.legacy());
                } catch (RuntimeException | LinkageError ex) {
                    // not a problem of the layer by itself: a tile placed by setBlock lacks the state its item's placement sets (a null facing)
                    tilesWriteThrew.putIfAbsent(name, describe(ex));
                }
            }
            pickCheck(level, player, pos, state, name);
            try {
                player.setPos(pos.getX() + 0.5, pos.getY() + 2, pos.getZ() + 0.5);
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                activationWatchdog(name);
                state.use(level, player, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
                activated++;
                player.closeContainer();
            } catch (RuntimeException | LinkageError ex) {
                PROBLEMS.putIfAbsent(name, "activation threw " + describe(ex));
                dev.modding.legacyconnector.core.report.ProbeCommand.selfTestBlock("block-" + name, level, pos, "activation threw " + describe(ex));
            } finally {
                activationName = null;
            }
        }
        // (not while the server shuts down: mods' services are already stopped, and the world is discarded anyway)
        if (TileRoundTrip.mode().equals("place")) TileRoundTrip.idTest();
        if (TileRoundTrip.mode().equals("place")) TileRoundTrip.write(server.getServerDirectory().toPath());
        if (TileRoundTrip.mode().equals("check")) TileRoundTrip.check(level, server.getServerDirectory().toPath());
        if (!stopping && !TileRoundTrip.mode().equals("place")) {
            for (BlockPos pos : PLACED) {
                try {
                    level.removeBlock(pos, false);
                } catch (RuntimeException | LinkageError e) {
                    PROBLEMS.putIfAbsent("removal at " + pos.toShortString(), "threw " + describe(e));
                }
            }
        }
        LOG.info("PICK SELF TEST: {} placed mod block(s) pick a vanilla item instead of their own: {}", PICK_FOREIGN.size(), PICK_FOREIGN);
        if (Flags.NEI_DUMP.on()) dev.modding.legacyconnector.compat.nei.NeiBridge.dump();
        LOG.info("Tile entities that wrote their NBT: {}; whose write threw: {}", tilesWritten, tilesWriteThrew);
        LOG.info("Blocks gone after 60 ticks, per mod: {}", vanished);
        LOG.info("Blocks gone after 60 ticks: {}", goneNames);
        LOG.info("BLOCK SELF TEST GONE: {} fell, {} flowed away, {} without support, {} without a reason: {}", why[Gone.FELL.ordinal()],
                why[Gone.FLOWED.ordinal()], why[Gone.UNSUPPORTED.ordinal()], why[Gone.WITHOUT_REASON.ordinal()], withoutReason);
        Map<String, String> itemProblems = itemTest(level, player);
        StringBuilder sb = new StringBuilder();
        PROBLEMS.forEach((k, v) -> sb.append("\n  ").append(k).append(": ").append(v));
        LOG.info("BLOCK SELF TEST: {} placed, {} still there after 60 ticks, {} activated, {} with problems{}", placed, survived,
                activated, PROBLEMS.size(), sb);
        StringBuilder ib = new StringBuilder();
        itemProblems.forEach((k, v) -> ib.append("\n  ").append(k).append(": ").append(v));
        LOG.info("ITEM SELF TEST: {} items with problems{}", itemProblems.size(), ib);
        LOG.info("TAB SELF TEST:{}", dev.modding.legacyconnector.v1_7_10.bridge.CreativeTabBridge.mcc$selfTest());
        LOG.info("TOOLTIP SELF TEST:{}", tooltipSweep());
    }

    /**
     * The tooltip of every mod item, with and without advanced tooltips: a tab build (and the item test above) never computes tooltips, so an
     * {@code addInformation} that calls {@code super} and came back to itself through the adapter (Caveworld's lumbering axe, a StackOverflowError
     * only when a client drew the tooltip, #485) stayed invisible offline. A throwable is a problem, a stack overflow included.
     */
    private static String tooltipSweep() {
        StringBuilder out = new StringBuilder();
        int items = 0, failing = 0;
        for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
            var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item);
            if (id.getNamespace().equals("minecraft")) continue;
            items++;
            for (var flag : new net.minecraft.world.item.TooltipFlag[] {net.minecraft.world.item.TooltipFlag.NORMAL, net.minecraft.world.item.TooltipFlag.ADVANCED}) {
                try {
                    new net.minecraft.world.item.ItemStack(item).getTooltipLines(null, flag);
                } catch (Throwable t) {
                    failing++;
                    if (failing <= 30) out.append("\n  ").append(id).append(flag.isAdvanced() ? " (advanced): " : ": ").append(t.getClass().getSimpleName()).append(' ').append(String.valueOf(t.getMessage()).replace('\n', ' '));
                    break;
                }
            }
        }
        // legacy code also asks one item about another item's stack (a tool mod listing the tooltip, name or rarity of the tool it stands for): a vanilla
        // wrapper asked about a mod item's stack must not hand the question to the mod item, which asked it
        var vanilla = legacyconnector.v1_7_10.net.minecraft.init.Items.iron_axe;
        for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
            var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item);
            if (id.getNamespace().equals("minecraft") || vanilla == null) continue;
            try {
                var stack = legacyconnector.v1_7_10.net.minecraft.item.ItemStack.mcc$wrap(new net.minecraft.world.item.ItemStack(item));
                vanilla.addInformation(stack, null, new java.util.ArrayList<String>(), true);
                vanilla.getItemStackDisplayName(stack);
                vanilla.getRarity(stack);
                vanilla.hasEffect(stack);
            } catch (Throwable t) {
                failing++;
                if (failing <= 30) out.append("\n  iron axe asked about ").append(id).append(": ").append(t.getClass().getSimpleName());
            }
        }
        return " " + items + " mod items, " + failing + " failing" + out;
    }


    /** Placed blocks whose middle-click stack is a vanilla item (a mod's leaves picking stone): name -> picked item. */
    private static final Map<String, String> PICK_FOREIGN = new java.util.TreeMap<>();

    /** Middle click on a mod block must give the mod's item (or nothing), never a vanilla block's: an id or item lookup that fell back. */
    private static void pickCheck(ServerLevel level, net.minecraft.world.entity.player.Player player, BlockPos pos, BlockState state, String name) {
        try {
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            net.minecraft.world.item.ItemStack pick = state.getCloneItemStack(hit, level, pos, player);
            if (pick == null || pick.isEmpty()) return;
            var key = BuiltInRegistries.ITEM.getKey(pick.getItem());
            if (key.getNamespace().equals("minecraft") && !name.startsWith("minecraft:")) PICK_FOREIGN.put(name, key.toString());
        } catch (RuntimeException | LinkageError ex) {
            PICK_FOREIGN.put(name, "threw " + describe(ex));
        }
    }

    /** Names, tooltips and right clicks (in the air and on the ground) of every legacy item. */
    private static Map<String, String> itemTest(ServerLevel level, net.minecraft.server.level.ServerPlayer player) {
        Map<String, String> problems = new LinkedHashMap<>();
        BlockPos ground = level.getSharedSpawnPos().above(2);
        for (var item : dev.modding.legacyconnector.v1_7_10.bridge.ItemBridge.modItems()) {
            for (var modern : item.mcc$variants.values()) itemTest(level, player, modern, ground, problems);
        }
        for (var modern : BuiltInRegistries.ITEM) {
            if (modern instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Item
                    || modern instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122BlockItem) {
                itemTest(level, player, modern, ground, problems);
            }
        }
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
        return problems;
    }

    private static void itemTest(ServerLevel level, net.minecraft.server.level.ServerPlayer player, net.minecraft.world.item.Item modern, BlockPos ground,
            Map<String, String> problems) {
        String name = String.valueOf(BuiltInRegistries.ITEM.getKey(modern));
        if (problems.containsKey(name)) return;
        var stack = new net.minecraft.world.item.ItemStack(modern);
        String stage = "name";
        try {
            modern.getName(stack);
            stage = "tooltip";
            // tooltips are client-only: on a dedicated server a legacy addInformation legitimately touches client classes
            if (!net.minecraftforge.fml.loading.FMLEnvironment.dist.isDedicatedServer())
                stack.getTooltipLines(player, net.minecraft.world.item.TooltipFlag.ADVANCED);
            stage = "use";
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, stack.copy());
            modern.use(level, player, net.minecraft.world.InteractionHand.MAIN_HAND);
            stage = "useOn";
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, stack.copy());
            var hit = new BlockHitResult(Vec3.atCenterOf(ground), Direction.UP, ground, false);
            modern.useOn(new net.minecraft.world.item.context.UseOnContext(level, player, net.minecraft.world.InteractionHand.MAIN_HAND,
                    player.getItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND), hit));
            player.closeContainer();
        } catch (RuntimeException | LinkageError ex) {
            problems.put(name, stage + " threw " + describe(ex));
        } finally {
            // every item clicks the same face: a block an item placed there would cover it, and the next block items' placement checks
            // would run against that block's tile entity (1.7.10 asks the new block for its collision box before checking that the
            // spot is free: ChromatiCraft's lamp cast the spawner reprogrammer's tile). A player cannot click a covered face.
            BlockPos above = ground.above();
            if (!level.getBlockState(above).isAir()) {
                try {
                    level.removeBlock(above, false);
                } catch (RuntimeException | LinkageError ignored) {
                    level.setBlock(above, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2 | 16);
                }
            }
        }
    }
}
