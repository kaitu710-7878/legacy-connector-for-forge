package dev.modding.legacyconnector.v1_7_10.bridge;

import java.util.Random;
import legacyconnector.v1_7_10.net.minecraft.block.Block;
import legacyconnector.v1_7_10.net.minecraft.init.Blocks;
import legacyconnector.v1_7_10.net.minecraft.world.World;
import legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase;
import legacyconnector.v1_7_10.net.minecraft.world.chunk.IChunkProvider;
import legacyconnector.v1_7_10.net.minecraftforge.common.MinecraftForge;
import legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.ChunkProviderEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.ChunkProviderEvent.ReplaceBiomeBlocks;
import legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.DecorateBiomeEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.OreGenEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.PopulateChunkEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.TerrainGen;
import net.minecraft.world.level.WorldGenLevel;
import dev.modding.legacyconnector.core.worldgen.DeniedKinds;

/**
 * The terrain events 1.7.10 posted while it populated a chunk of the overworld, the Nether and the End: populate Pre, the
 * biome decorator's decorate Pre, ore Pre and Post (around vanilla's ores), decorate Post, populate Post. The modern
 * generator makes the vanilla features, so only the events are posted; mods generate from them (BuildCraft's oil and
 * NetherOres from populate, Railcraft's and Fisk's ores from ore Post). Chunks of legacy biomes get the decorate and ore
 * events from their own legacy decorator instead, and mod dimensions from their own chunk provider. The Nether's order is its own ({@link #nether}).
 */
public final class TerrainEvents1710 {

    /** Key of the generation turn (the arriving player's chunks first): GenerationTurns.turn. */
    private static final Object LOCK = new Object();

    private TerrainEvents1710() {}

    /**
     * Runs a legacy chunk event post with each handler under its mod's lock, the one that mod's world generators hold: 1.12.2/1.7.10 posted
     * chunk load/unload/populate events and ran generators on the one server thread, so mods keep plain (unsynchronised) sets and fields
     * shared between them, while here generation runs on the worldgen thread.
     */
    static void exclusive(Runnable post) {
        dev.modding.legacyconnector.core.event.ReflectiveEventBus.withModLocks(post);
    }

    static void populate(WorldGenLevel level, World world, int chunkX, int chunkZ, IChunkProvider provider) {
        if (!wanted()) return;
        Random rand = populateRandom(level.getSeed(), chunkX, chunkZ);
        boolean ores = !LegacyBiomes.isLegacyChunk(level, chunkX, chunkZ);
        boolean nether = level.getLevel().dimension() == net.minecraft.world.level.Level.NETHER;
        int x = chunkX << 4, z = chunkZ << 4;
        // the arriving player's chunks first: every populated chunk of every vanilla dimension queues here
        try (var turn = dev.modding.legacyconnector.core.worldgen.GenerationTurns.turn(LOCK, level.getLevel(), chunkX, chunkZ)) {
            if (nether) {
                exclusive(() -> nether(provider, world, rand, chunkX, chunkZ, ores));
                return;
            }
            if (level.getLevel().dimension() == net.minecraft.world.level.Level.END) {
                exclusive(() -> end(provider, world, rand, chunkX, chunkZ, ores));
                return;
            }
            exclusive(() -> {
                BiomeGenBase biome = world.getBiomeGenForCoords(x + 16, z + 16);
                overworld(provider, world, rand, chunkX, chunkZ, ores, biome == BiomeGenBase.desert || biome == BiomeGenBase.desertHills,
                        kind -> DeniedKinds.asked(KINDS, level, chunkX, chunkZ, kind));
            });
        }
    }

    /** Vanilla's populate seed. */
    private static Random populateRandom(long seed, int chunkX, int chunkZ) {
        Random rand = new Random(seed);
        long a = rand.nextLong() / 2L * 2L + 1L;
        long b = rand.nextLong() / 2L * 2L + 1L;
        rand.setSeed(chunkX * a + chunkZ * b ^ seed);
        return rand;
    }

    /** The kinds a mod can deny, asked when their modern feature is about to be placed. */
    static final DeniedKinds.Source KINDS = new DeniedKinds.Source() {
        @Override
        public boolean listens() {
            return MinecraftForge.TERRAIN_GEN_BUS.mcc$hasListeners(PopulateChunkEvent.Populate.class) || MinecraftForge.TERRAIN_GEN_BUS.mcc$hasListeners(PopulateChunkEvent.class);
        }

        @Override
        public boolean denies(WorldGenLevel level, int chunkX, int chunkZ, DeniedKinds.Kind kind) {
            var type = kind == DeniedKinds.Kind.DUNGEON ? PopulateChunkEvent.Populate.EventType.DUNGEON : PopulateChunkEvent.Populate.EventType.ICE;
            boolean[] denied = new boolean[1];
            try {
                EventBridge1710.earlyLoad(level, chunkX, chunkZ); // handlers saw a loaded chunk (once per chunk, whoever comes first)
            } catch (RuntimeException | LinkageError e) { // the kind still goes out, as in the population pass
                dev.modding.legacyconnector.core.worldgen.GenerationFailures.report(org.slf4j.LoggerFactory.getLogger("LegacyConnector/WorldGen"), "1.7.10 chunk load events", null,
                        "chunk " + chunkX + "," + chunkZ, e);
            }
            World world = World.mcc$wrap(level);
            Random rand = populateRandom(level.getSeed(), chunkX, chunkZ);
            dev.modding.legacyconnector.core.worldgen.InPlaceStructureGuard.run(level, "populate events", () -> {
                try (var turn = dev.modding.legacyconnector.core.worldgen.GenerationTurns.turn(LOCK, level.getLevel(), chunkX, chunkZ)) {
                    exclusive(() -> denied[0] = !TerrainGen.populate(world.getChunkProvider(), world, rand, chunkX, chunkZ, false, type));
                }
            });
            return denied[0];
        }
    };

    private static final DecorateBiomeEvent.Decorate.EventType[] DECORATIONS = {
        DecorateBiomeEvent.Decorate.EventType.SAND, DecorateBiomeEvent.Decorate.EventType.CLAY, DecorateBiomeEvent.Decorate.EventType.SAND_PASS2,
        DecorateBiomeEvent.Decorate.EventType.TREE, DecorateBiomeEvent.Decorate.EventType.BIG_SHROOM, DecorateBiomeEvent.Decorate.EventType.FLOWERS,
        DecorateBiomeEvent.Decorate.EventType.GRASS, DecorateBiomeEvent.Decorate.EventType.DEAD_BUSH, DecorateBiomeEvent.Decorate.EventType.LILYPAD,
        DecorateBiomeEvent.Decorate.EventType.SHROOM, DecorateBiomeEvent.Decorate.EventType.REED, DecorateBiomeEvent.Decorate.EventType.PUMPKIN,
        DecorateBiomeEvent.Decorate.EventType.CACTUS, DecorateBiomeEvent.Decorate.EventType.LAKE};

    /**
     * What {@code ChunkProviderGenerate.populate} and the biome decorator it runs posted. Mods generate from the kinds (Botania's flowers on FLOWERS,
     * Actually Additions' wild plants); a lake was asked for in one of four chunks, and never in a desert.
     *
     * @param decorate false in a chunk of a legacy biome, whose own decorator posts the decoration and ore events
     * @param asked the kinds that already went out for this chunk, with their modern feature
     */
    static void overworld(IChunkProvider provider, World world, Random rand, int chunkX, int chunkZ, boolean decorate, boolean desert,
            java.util.function.Predicate<DeniedKinds.Kind> asked) {
        int x = chunkX << 4, z = chunkZ << 4;
        MinecraftForge.EVENT_BUS.post(new PopulateChunkEvent.Pre(provider, world, rand, chunkX, chunkZ, false));
        if (!desert && rand.nextInt(4) == 0) TerrainGen.populate(provider, world, rand, chunkX, chunkZ, false, PopulateChunkEvent.Populate.EventType.LAKE);
        TerrainGen.populate(provider, world, rand, chunkX, chunkZ, false, PopulateChunkEvent.Populate.EventType.LAVA);
        if (!asked.test(DeniedKinds.Kind.DUNGEON)) TerrainGen.populate(provider, world, rand, chunkX, chunkZ, false, PopulateChunkEvent.Populate.EventType.DUNGEON);
        if (decorate) {
            MinecraftForge.EVENT_BUS.post(new DecorateBiomeEvent.Pre(world, rand, x, z));
            ores(world, rand, x, z);
            for (var type : DECORATIONS) TerrainGen.decorate(world, rand, x, z, type);
            MinecraftForge.EVENT_BUS.post(new DecorateBiomeEvent.Post(world, rand, x, z));
        }
        TerrainGen.populate(provider, world, rand, chunkX, chunkZ, false, PopulateChunkEvent.Populate.EventType.ANIMALS);
        if (!asked.test(DeniedKinds.Kind.ICE)) TerrainGen.populate(provider, world, rand, chunkX, chunkZ, false, PopulateChunkEvent.Populate.EventType.ICE);
        MinecraftForge.EVENT_BUS.post(new PopulateChunkEvent.Post(provider, world, rand, chunkX, chunkZ, false));
    }

    /**
     * The End: populate around the ores. Its own decorator (BiomeEndDecorator) made ores and spikes only and posted no decorate event: a handler that
     * decorates without asking for the dimension built its content into the void there (#307).
     */
    static void end(IChunkProvider provider, World world, Random rand, int chunkX, int chunkZ, boolean ores) {
        MinecraftForge.EVENT_BUS.post(new PopulateChunkEvent.Pre(provider, world, rand, chunkX, chunkZ, false));
        if (ores) ores(world, rand, chunkX << 4, chunkZ << 4);
        MinecraftForge.EVENT_BUS.post(new PopulateChunkEvent.Post(provider, world, rand, chunkX, chunkZ, false));
    }

    private static void ores(World world, Random rand, int x, int z) {
        MinecraftForge.ORE_GEN_BUS.post(new OreGenEvent.Pre(world, rand, x, z));
        MinecraftForge.ORE_GEN_BUS.post(new OreGenEvent.Post(world, rand, x, z));
    }

    /**
     * What Forge 1.7.10's {@code ChunkProviderHell.populate} posted: no ore Pre and Post (it had no biome decorator), but the Populate and Decorate
     * kinds it makes itself. The quartz event goes out with the modern feature ({@link VanillaOreGate}); the other kinds' results cannot take the
     * modern feature away.
     */
    static void nether(IChunkProvider provider, World world, Random rand, int chunkX, int chunkZ, boolean decorate) {
        int x = chunkX << 4, z = chunkZ << 4;
        MinecraftForge.EVENT_BUS.post(new PopulateChunkEvent.Pre(provider, world, rand, chunkX, chunkZ, false));
        TerrainGen.populate(provider, world, rand, chunkX, chunkZ, false, PopulateChunkEvent.Populate.EventType.NETHER_LAVA);
        TerrainGen.populate(provider, world, rand, chunkX, chunkZ, false, PopulateChunkEvent.Populate.EventType.FIRE);
        TerrainGen.populate(provider, world, rand, chunkX, chunkZ, false, PopulateChunkEvent.Populate.EventType.GLOWSTONE);
        if (decorate) {
            MinecraftForge.EVENT_BUS.post(new DecorateBiomeEvent.Pre(world, rand, x, z));
            TerrainGen.decorate(world, rand, x, z, DecorateBiomeEvent.Decorate.EventType.SHROOM);
            MinecraftForge.EVENT_BUS.post(new DecorateBiomeEvent.Post(world, rand, x, z));
        }
        MinecraftForge.EVENT_BUS.post(new PopulateChunkEvent.Post(provider, world, rand, chunkX, chunkZ, false));
    }

    /**
     * {@code ChunkProviderEvent.ReplaceBiomeBlocks} for a chunk of a vanilla dimension (in the Nether and the End with the 128 high arrays their generators had): 1.7.10's generator posted it with the bare terrain (stone,
     * water, air) before the biomes' surface replaced the stone, and handlers reshape the terrain in the arrays. The chunk's blocks from 0 up
     * are handed over in 1.7.10's layout and those a handler changed are written back; the modern surface then covers the stone that is left, as
     * 1.7.10's did. Returns whether a handler denied the surface.
     */
    public static boolean surface(net.minecraft.server.level.WorldGenRegion region, net.minecraft.world.level.chunk.ChunkAccess chunk) {
        var dimension = region.getLevel().dimension();
        boolean overworld = dimension == net.minecraft.world.level.Level.OVERWORLD;
        if (!overworld && dimension != net.minecraft.world.level.Level.NETHER && dimension != net.minecraft.world.level.Level.END
                || !MinecraftForge.EVENT_BUS.mcc$hasListeners(ReplaceBiomeBlocks.class) && !MinecraftForge.EVENT_BUS.mcc$hasListeners(ChunkProviderEvent.class)) return false;
        int cx = chunk.getPos().x, cz = chunk.getPos().z;
        boolean[] denied = new boolean[1];
        try (var turn = dev.modding.legacyconnector.core.worldgen.GenerationTurns.turn(LOCK, region.getLevel(), cx, cz)) {
            exclusive(() -> denied[0] = postSurface(World.mcc$wrap(region), chunk, cx, cz, overworld ? 256 : 128));
        } catch (RuntimeException | LinkageError e) {
            dev.modding.legacyconnector.core.worldgen.GenerationFailures.report(org.slf4j.LoggerFactory.getLogger("LegacyConnector/WorldGen"),
                    "1.7.10 surface event handler", null, dimension.location() + " chunk " + cx + "," + cz, e);
        }
        return denied[0];
    }

    static boolean postSurface(World world, net.minecraft.world.level.chunk.ChunkAccess chunk, int cx, int cz, int height) {
        int length = 256 * height;
        SurfaceBuffers buffers = SURFACE_BUFFERS.get();
        if (buffers.inUse) buffers = new SurfaceBuffers(); // re-entrant event callback: keep its arrays isolated
        buffers.inUse = true;
        try {
            Block[] blocks = buffers.blocks;
            byte[] meta = buffers.meta;
            Block[] oldBlocks = buffers.oldBlocks;
            byte[] oldMeta = buffers.oldMeta;
            BiomeGenBase[] biomes = buffers.biomes;
            java.util.Arrays.fill(blocks, 0, length, null);
            java.util.Arrays.fill(meta, 0, length, (byte) 0);
            return postSurface(world, chunk, cx, cz, height, blocks, meta, oldBlocks, oldMeta, biomes, length);
        } finally {
            buffers.inUse = false;
        }
    }

    private static boolean postSurface(World world, net.minecraft.world.level.chunk.ChunkAccess chunk, int cx, int cz, int height,
            Block[] blocks, byte[] meta, Block[] oldBlocks, byte[] oldMeta, BiomeGenBase[] biomes, int length) {
        int from = Math.max(0, chunk.getMinBuildHeight()), to = Math.min(height, chunk.getMaxBuildHeight());
        for (int y0 = from; y0 < to; y0 += 16) {
            var section = chunk.getSection(chunk.getSectionIndex(y0));
            if (section.hasOnlyAir()) continue; // 1.7.10's array holds null for air
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = y0; y < y0 + 16; y++) {
                        var state = section.getBlockState(x, y & 15, z);
                        if (state.isAir()) continue;
                        int i = (x * 16 + z) * height + y;
                        Block legacy = BlockBridge.legacyBlock(state);
                        if (legacy == null) legacy = Blocks.stone; // a modern rock 1.7.10 code does not know
                        else meta[i] = (byte) BlockBridge.legacyMeta(state);
                        blocks[i] = legacy;
                    }
                }
            }
        }
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) biomes[x + z * 16] = world.getBiomeGenForCoords((cx << 4) + x, (cz << 4) + z);
        System.arraycopy(blocks, 0, oldBlocks, 0, length);
        System.arraycopy(meta, 0, oldMeta, 0, length);
        var event = new ReplaceBiomeBlocks(world.getChunkProvider(), cx, cz, blocks, meta, biomes, world);
        MinecraftForge.EVENT_BUS.post(event);
        event.mcc$syncIds();
        var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int i = 0; i < length; i++) {
            if (blocks[i] == oldBlocks[i] && meta[i] == oldMeta[i]) continue;
            int y = i % height, column = i / height;
            if (y < from || y >= to) continue;
            var state = blocks[i] == null ? null : BlockBridge.toModern(blocks[i], meta[i] & 15);
            if (state == null) state = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
            chunk.setBlockState(pos.set((cx << 4) + (column >> 4), y, (cz << 4) + (column & 15)), state, false);
        }
        return event.getResult() == legacyconnector.v1_7_10.cpw.mods.fml.common.eventhandler.Event.Result.DENY;
    }

    /** Per-generation-thread scratch arrays for {@link #postSurface}; handlers mutate the event arrays in place and do not keep them. */
    private static final ThreadLocal<SurfaceBuffers> SURFACE_BUFFERS = ThreadLocal.withInitial(SurfaceBuffers::new);

    private static final class SurfaceBuffers {
        final Block[] blocks = new Block[256 * 256];
        final byte[] meta = new byte[256 * 256];
        final Block[] oldBlocks = new Block[256 * 256];
        final byte[] oldMeta = new byte[256 * 256];
        final BiomeGenBase[] biomes = new BiomeGenBase[256];
        boolean inUse;
    }

    private static boolean wanted() {
        return MinecraftForge.EVENT_BUS.mcc$hasListeners(PopulateChunkEvent.Pre.class) || MinecraftForge.EVENT_BUS.mcc$hasListeners(PopulateChunkEvent.Post.class)
                || MinecraftForge.EVENT_BUS.mcc$hasListeners(DecorateBiomeEvent.Pre.class) || MinecraftForge.EVENT_BUS.mcc$hasListeners(DecorateBiomeEvent.Post.class)
                || MinecraftForge.ORE_GEN_BUS.mcc$hasListeners(OreGenEvent.Pre.class) || MinecraftForge.ORE_GEN_BUS.mcc$hasListeners(OreGenEvent.Post.class)
                || MinecraftForge.EVENT_BUS.mcc$hasListeners(PopulateChunkEvent.class) || MinecraftForge.ORE_GEN_BUS.mcc$hasListeners(OreGenEvent.class)
                || MinecraftForge.EVENT_BUS.mcc$hasListeners(DecorateBiomeEvent.class)
                || MinecraftForge.TERRAIN_GEN_BUS.mcc$hasListeners(PopulateChunkEvent.Populate.class) || MinecraftForge.TERRAIN_GEN_BUS.mcc$hasListeners(PopulateChunkEvent.class)
                || MinecraftForge.TERRAIN_GEN_BUS.mcc$hasListeners(DecorateBiomeEvent.Decorate.class) || MinecraftForge.TERRAIN_GEN_BUS.mcc$hasListeners(DecorateBiomeEvent.class);
    }
}
