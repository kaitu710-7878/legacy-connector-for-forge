package legacyconnector.v1_7_10.net.minecraft.world;

import java.util.ArrayList;
import dev.modding.legacyconnector.v1_7_10.bridge.BlockAccessView;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;
import legacyconnector.v1_7_10.net.minecraft.block.Block;
import legacyconnector.v1_7_10.net.minecraft.entity.Entity;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntity;
import legacyconnector.v1_7_10.net.minecraft.util.AxisAlignedBB;
import legacyconnector.v1_7_10.net.minecraft.util.ChunkCoordinates;
import legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.SignalGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import dev.modding.legacyconnector.v1_7_10.bridge.BlockBridge;
import dev.modding.legacyconnector.v1_7_10.bridge.EntityBridge;
import dev.modding.legacyconnector.v1_7_10.bridge.SoundBridge;
import dev.modding.legacyconnector.v1_7_10.bridge.TileEntityBridge;

/**
 * The 1.7.10 World API as a view over a modern {@link LevelAccessor}: a live {@link Level} during gameplay, or a
 * {@code WorldGenRegion} while legacy world generators run. Coordinates are absolute in both versions, so legacy
 * code keeps working even though worlds now span y=-64..319.
 */
public class World implements IBlockAccess {
    private static final Map<LevelAccessor, World> VIEWS = Collections.synchronizedMap(new WeakHashMap<>());

    public final boolean isRemote;
    /** Phantom: redirected to {@link #mcc$get$difficultySetting}. */
    @Deprecated
    public EnumDifficulty difficultySetting;
    public Random rand = new Random();
    public final legacyconnector.v1_7_10.net.minecraft.profiler.Profiler theProfiler = legacyconnector.v1_7_10.net.minecraft.profiler.Profiler.INSTANCE;
    /** Phantom: redirected to {@link #mcc$get$provider} (created on first use: mod providers need a usable world). */
    @Deprecated
    public WorldProvider provider;
    private volatile WorldProvider mcc$provider;
    public boolean scheduledUpdatesAreImmediate;
    /** Forge: how far an entity's box may reach past its chunk; collision and selection searches widen by it. */
    public static double MAX_ENTITY_RADIUS = 2.0D;
    /** The list collision searches fill (mods' hooks reuse it, as vanilla's own search did). */
    public java.util.ArrayList collidingBoundingBoxes = new java.util.ArrayList();
    /** Phantom: redirected to {@link #mcc$get$playerEntities}. */
    @Deprecated
    public List playerEntities;
    /** Phantom: redirected to {@link #mcc$get$loadedEntityList}. */
    @Deprecated
    public List loadedEntityList;
    /** Phantom: redirected to {@link #mcc$get$loadedTileEntityList}. */
    @Deprecated
    public List loadedTileEntityList;

    /** Phantom: redirected to {@link #mcc$get$saveHandler}. */
    @Deprecated
    public legacyconnector.v1_7_10.net.minecraft.world.storage.ISaveHandler saveHandler;

    /** Phantom: redirected to {@link #mcc$get$mapStorage}. Global (overworld) saved data. */
    @Deprecated
    public legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage mapStorage;
    /** Phantom: redirected to {@link #mcc$get$perWorldStorage}. Saved data of this dimension. */
    @Deprecated
    public legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage perWorldStorage;

    private static final Map<Object, legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage> STORAGES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage CLIENT_STORAGE =
            new legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage((net.minecraft.world.level.storage.DimensionDataStorage) null);

    private static legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage storage(ServerLevel level) {
        if (level == null) return CLIENT_STORAGE;
        var data = level.getDataStorage();
        return dev.modding.legacyconnector.core.LevelReleases.view(STORAGES, (Object) data, d -> new legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage(data));
    }

    public static legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage mcc$get$mapStorage(World w) {
        return storage(w.mcc$levelObject() instanceof ServerLevel s ? s.getServer().overworld() : null);
    }

    public static legacyconnector.v1_7_10.net.minecraft.world.storage.MapStorage mcc$get$perWorldStorage(World w) {
        return storage(w.mcc$levelObject() instanceof ServerLevel s ? s : null);
    }

    public WorldSavedData loadItemData(Class<?> type, String name) {
        return mcc$get$mapStorage(this).loadData(type, name);
    }

    public void setItemData(String name, WorldSavedData data) {
        mcc$get$mapStorage(this).setData(name, data);
    }

    public int getUniqueDataId(String key) {
        return mcc$get$mapStorage(this).getUniqueDataId(key);
    }

    private final dev.modding.legacyconnector.core.worldgen.RegionRef mcc$level;

    protected World(LevelAccessor level) {
        this.mcc$level = level == null ? null : new dev.modding.legacyconnector.core.worldgen.RegionRef(level);
        this.isRemote = level != null && level.isClientSide();
    }

    /** A world a mod builds itself (a fake world for rendering or simulation): it has no level behind it, so every query sees empty space. */
    public World(legacyconnector.v1_7_10.net.minecraft.world.storage.ISaveHandler saveHandler, String name, WorldSettings settings, WorldProvider provider,
            legacyconnector.v1_7_10.net.minecraft.profiler.Profiler profiler) {
        this((LevelAccessor) null);
    }

    protected World(legacyconnector.v1_7_10.net.minecraft.world.storage.ISaveHandler saveHandler, String name, WorldProvider provider, WorldSettings settings,
            legacyconnector.v1_7_10.net.minecraft.profiler.Profiler profiler) {
        this((LevelAccessor) null);
    }

    /**
     * 1.0 to 1.2.5: another dimension of the same save, made by a mod to hand it to {@code Minecraft.setWorld}. It has no level behind it (the server
     * owns the dimensions); its provider says which dimension was meant.
     */
    public World(World other, WorldProvider provider) {
        this((LevelAccessor) null);
        this.mcc$provider = provider;
    }

    /**
     * While set on a thread, this world's methods act on the given generation region instead of the full level
     * (legacy chunk providers keep the full world and run populate/decorate from world generation threads, where
     * touching the live level deadlocks).
     */
    private static final ThreadLocal<LevelAccessor> REGION = new ThreadLocal<>();

    /** Routes all legacy worlds of the region's level to the region on this thread; returns the previous value. */
    public static LevelAccessor mcc$enterRegion(LevelAccessor region) {
        dev.modding.legacyconnector.core.ServerWork.enter(); // a legacy chunk provider generating on this thread (see ServerWork)
        LevelAccessor previous = REGION.get();
        REGION.set(region);
        return previous;
    }

    public static void mcc$leaveRegion(LevelAccessor previous) {
        dev.modding.legacyconnector.core.ServerWork.exit();
        // sign text written during the step (structure generators set signText and never mark the sign changed)
        if (previous == null) legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntitySign.mcc$flushGenerated();
        if (previous == null) REGION.remove();
        else REGION.set(previous);
    }

    /** True while a generation step runs on this thread ({@link #mcc$enterRegion}). */
    public static boolean mcc$inRegion() {
        return REGION.get() != null;
    }

    /** The level or generation region legacy code currently reads and writes through. */
    public LevelAccessor mcc$access() {
        return lvl();
    }

    private LevelAccessor lvl() {
        if (mcc$level == null) return null;
        LevelAccessor own = mcc$level.get();
        LevelAccessor region = REGION.get();
        if (region != null && region != own && own instanceof Level full && mcc$fullLevel(region) == full) return region;
        if (own instanceof net.minecraft.server.level.WorldGenRegion gen && mcc$regionOver(gen)) return gen.getLevel();
        return own;
    }

    /**
     * A generation region whose chunk has finished generating, used later on the server thread: a mod kept the world its generator was
     * handed and works on it from a tick (Artifice queues its rock clusters and places them at the end of the world tick). 1.7.10 had no
     * regions, so such deferred work reached the live world; the dead region threw "Requested chunk unavailable during world generation"
     * on every read. A region lives only while a generation step runs on it, and a step on the server thread binds it ({@link
     * #mcc$enterRegion}): on the server thread any other region is over and the full level answers (also while its chunk still waits
     * for a later step, which is when Artifice's queue usually runs). Generation threads pay one thread check.
     */
    private static boolean mcc$regionOver(net.minecraft.server.level.WorldGenRegion region) {
        ServerLevel full = region.getLevel();
        return full.getServer().isSameThread() && (REGION.get() != region || mcc$chunkReady(full, region.getCenter().x, region.getCenter().z));
    }

    /** Phantom: redirected to {@link #mcc$get$villageCollectionObj}. */
    @Deprecated
    public legacyconnector.v1_7_10.net.minecraft.village.VillageCollection villageCollectionObj;

    private legacyconnector.v1_7_10.net.minecraft.village.VillageCollection mcc$villages;

    public static legacyconnector.v1_7_10.net.minecraft.village.VillageCollection mcc$get$villageCollectionObj(World w) {
        if (w.mcc$villages == null) w.mcc$villages = new legacyconnector.v1_7_10.net.minecraft.village.VillageCollection(w);
        return w.mcc$villages;
    }

    /** Phantom: redirected to {@link #mcc$get$villageSiegeObj}. */
    @Deprecated
    public legacyconnector.v1_7_10.net.minecraft.village.VillageSiege villageSiegeObj;

    private legacyconnector.v1_7_10.net.minecraft.village.VillageSiege mcc$siege;

    /** The world's siege object (1.7.10 created it with the world); the modern game runs its own sieges, so nothing ticks this one. */
    public static legacyconnector.v1_7_10.net.minecraft.village.VillageSiege mcc$get$villageSiegeObj(World w) {
        if (w.mcc$siege == null) w.mcc$siege = new legacyconnector.v1_7_10.net.minecraft.village.VillageSiege(w);
        return w.mcc$siege;
    }

    public static void mcc$set$villageSiegeObj(World w, legacyconnector.v1_7_10.net.minecraft.village.VillageSiege siege) {
        w.mcc$siege = siege;
    }

    public legacyconnector.v1_7_10.net.minecraft.village.VillageCollection getVillageCollection() {
        return mcc$get$villageCollectionObj(this);
    }

    public static WorldProvider mcc$get$provider(World w) {
        WorldProvider p = w.mcc$provider;
        if (p != null) return p;
        synchronized (w) {
            if (w.mcc$provider != null) return w.mcc$provider;
            // the provider being built, for the mod's own registerWorldChunkManager (same thread, the lock is held); other threads (world
            // generation workers, the level load event) wait for the lock instead of seeing a provider whose controller is not built yet
            if (w.mcc$building != null) return w.mcc$building;
            Level full = w.mcc$levelObject();
            WorldProvider created = full == null ? new WorldProvider(Level.OVERWORLD, true, false)
                    : dev.modding.legacyconnector.v1_7_10.dimension.LegacyDimensions.newProvider(full);
            if (full == null || created.worldObj != null) {
                w.mcc$provider = created;
                return created;
            }
            w.mcc$building = created;
            try {
                created.registerWorld(w);
                // Forge's server tells every provider which spawn types are allowed when the world is created (and again when the difficulty
                // changes); a mod provider that keeps the flags to run its own spawner (getCanSpawnHostiles) would otherwise report "none".
                if (created.getClass() != WorldProvider.class && !created.getClass().getName().startsWith("legacyconnector.v1_7_10.")) {
                    // without the world attached while it runs: the base method would reach for the real level, which a generation thread must not
                    var attached = created.worldObj;
                    try {
                        created.worldObj = null;
                        created.setAllowedSpawnTypes(true, true);
                    } catch (RuntimeException | LinkageError ignored) {
                        // a provider that cannot take the call keeps its defaults
                    } finally {
                        created.worldObj = attached;
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                w.mcc$providerFailed = true;
                w.mcc$provider = created; // stays, half built
                throw e;
            } finally {
                w.mcc$building = null;
            }
            w.mcc$provider = created;
            return created;
        }
    }

    private WorldProvider mcc$building;

    /** True if the mod's world provider threw while being attached to this world (it stays, half built, as {@code provider}). */
    public boolean mcc$providerFailed;

    /**
     * The view of a world generation region, per thread, with its region (the view holds it weakly). Regions live for one generation step; in {@link #VIEWS} (weak keys)
     * they would never be released, because the view holds its region strongly: every region a legacy generator touched,
     * with all its proto chunks, stayed in memory (gigabytes after a few minutes of exploring).
     */
    private static final ThreadLocal<dev.modding.legacyconnector.core.worldgen.RegionRef.Current<World>> REGION_VIEW = new ThreadLocal<>();

    public static World mcc$wrap(LevelAccessor level) {
        if (level == null) return null;
        // perf.worldViewCache: the view of a real level, kept on the level (every legacy block, tile and entity callback wraps its level;
        // the synchronized weak map below took a lock per call). Only ever set to the value VIEWS holds for that level.
        if (level instanceof Level full && dev.modding.legacyconnector.core.perf.Perf.WORLD_VIEW_CACHE) {
            Object known = ((dev.modding.legacyconnector.core.perf.LegacySlot) full).legacyconnector$slot1710();
            if (known != null) return (World) known;
            if (!dev.modding.legacyconnector.core.VirtualLevels.isVirtual(level)) {
                World view = mcc$wrapSlow(level);
                ((dev.modding.legacyconnector.core.perf.LegacySlot) full).legacyconnector$setSlot1710(view);
                return view;
            }
        }
        return mcc$wrapSlow(level);
    }

    private static World mcc$wrapSlow(LevelAccessor level) {
        if (level instanceof net.minecraft.world.level.WorldGenLevel && !(level instanceof Level)) {
            var cached = REGION_VIEW.get();
            if (cached != null && cached.region() == level) return cached.view();
            World view = new WorldServer(level);
            REGION_VIEW.set(new dev.modding.legacyconnector.core.worldgen.RegionRef.Current<>(level, view));
            return view;
        }
        if (dev.modding.legacyconnector.core.VirtualLevels.isVirtual(level)) {
            synchronized (VIRTUAL_VIEWS) {
                var ref = VIRTUAL_VIEWS.get(level);
                World view = ref == null ? null : ref.get();
                if (view == null) {
                    view = level.isClientSide() ? new legacyconnector.v1_7_10.net.minecraft.client.multiplayer.WorldClient(level) : new World(level);
                    VIRTUAL_VIEWS.put(level, new java.lang.ref.WeakReference<>(view));
                }
                return view;
            }
        }
        return dev.modding.legacyconnector.core.LevelReleases.view(VIEWS, level, l -> l instanceof net.minecraft.server.level.ServerLevel ? new WorldServer(l)
                : l.isClientSide() ? new legacyconnector.v1_7_10.net.minecraft.client.multiplayer.WorldClient(l) : new World(l));
    }

    static {
        // perf.releaseUnloadedLevels: the views (and saved data storages) of a level are dropped when it unloads
        dev.modding.legacyconnector.core.LevelReleases.onLevelUnload(level -> {
            dev.modding.legacyconnector.core.LevelReleases.release(VIEWS, level);
            if (level instanceof ServerLevel s) dev.modding.legacyconnector.core.LevelReleases.release(STORAGES, (Object) s.getDataStorage());
        });
    }

    /**
     * Views of levels other mods build as copies (Create's contraption render worlds, Ponder scenes; see VirtualLevels). Such a level
     * lives as long as its contraption; held strongly here (the view holds its level) every contraption ever assembled stayed in memory.
     * The view is held by the tile entities placed in it and goes away with them.
     */
    private static final Map<LevelAccessor, java.lang.ref.WeakReference<World>> VIRTUAL_VIEWS = new WeakHashMap<>();

    public LevelAccessor mcc$level() {
        return lvl();
    }

    /** The level's scoreboard (the server's, or the copy the server keeps a client in sync with). */
    public legacyconnector.v1_7_10.net.minecraft.scoreboard.Scoreboard getScoreboard() {
        Level full = mcc$levelObject();
        return full == null ? null : legacyconnector.v1_7_10.net.minecraft.scoreboard.Scoreboard.mcc$wrap(full.getScoreboard());
    }

    /** The full level, or null for a detached world-gen region without one. */
    public Level mcc$fullLevel() {
        if (dev.modding.legacyconnector.core.worldgen.RealLevelGuard.enabled() && !(lvl() instanceof Level)) {
            dev.modding.legacyconnector.core.worldgen.RealLevelGuard.reached("mcc$fullLevel()");
        }
        return mcc$fullLevel(lvl());
    }

    /**
     * The dimension's {@code Level} as an object, also while this world is a generation region: for what needs the level itself and
     * never reads or writes its blocks, heights, biomes, chunks or light (entity construction, the generator and registries, the
     * dimension key, world info constants, the save folder). RealLevelGuard does not report it; block access goes through
     * {@link #mcc$level()}.
     */
    public Level mcc$levelObject() {
        return mcc$fullLevel(lvl());
    }

    /**
     * The level for block updates, neighbour notifications, sounds and entities: null while this world is a
     * generation region (calls would reach the live level from a world-gen thread and deadlock waiting for chunks).
     */
    public Level mcc$liveLevel() {
        return lvl() instanceof Level l ? l : null;
    }

    /**
     * Views of one level are the same world, as 1.7.10 had a single World object per dimension: generation hands out a
     * region view per chunk, and mods caching per world in a HashMap (CustomOreGen's configs) reloaded their data for every
     * chunk and kept every view.
     */
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof World other)) return false;
        Level mine = mcc$levelObject();
        return mine != null && mine == other.mcc$levelObject();
    }

    @Override
    public int hashCode() {
        Level level = mcc$levelObject();
        return level != null ? System.identityHashCode(level) : System.identityHashCode(this);
    }

    private static Level mcc$fullLevel(LevelAccessor level) {
        if (level instanceof Level l) return l;
        if (level instanceof WorldGenLevel g) return g.getLevel();
        return null;
    }

    protected static BlockPos pos(int x, int y, int z) {
        return DEEP_PASSES.get() == 0 ? new BlockPos(x, y, z) : new BlockPos(x, y + deepShift(), z);
    }

    private static final ThreadLocal<BlockPos.MutableBlockPos> MCC_READ_POS = ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    /**
     * {@link #pos} for a position that does not escape the call it is passed to (a block state read): one mutable position per thread
     * ({@code perf.reuseBlockPos}), as vanilla's own loops pass a MutableBlockPos to getBlockState. Use it only for a single
     * {@code getBlockState} call and never across legacy code (a nested legacy read on the same thread reuses it).
     */
    protected static BlockPos mcc$readPos(int x, int y, int z) {
        if (!dev.modding.legacyconnector.core.perf.Perf.REUSE_BLOCK_POS) return pos(x, y, z);
        return MCC_READ_POS.get().set(x, DEEP_PASSES.get() == 0 ? y : y + deepShift(), z);
    }

    /**
     * Deep pass: 1.7.10 worlds ended at y=0 with bedrock, modern ones at -64. While a deep pass runs on a thread, legacy
     * generators see the world shifted up by {@code -shift} (legacy y=0 is modern -64), deepslate reads as stone, and
     * only writes below y=0 are accepted: ores, bedrock ores and underground structures land in the deep layer too.
     */
    private static final ThreadLocal<int[]> DEEP_SHIFT = new ThreadLocal<>();
    private static final java.util.concurrent.atomic.AtomicInteger DEEP_PASSES = new java.util.concurrent.atomic.AtomicInteger();

    public static void mcc$enterDeepPass(int shift) {
        DEEP_PASSES.incrementAndGet();
        DEEP_SHIFT.set(new int[] {shift, DEEP_CROSS});
    }

    /**
     * The shifted pass ({@code deepLayer.mode = shifted}): one full-height pass of an ore generator with legacy y=0 at modern {@code shift}
     * (-64), over the whole real column instead of only the deep layer; it keeps only the ore writes ({@link #mcc$splitDrops}), the
     * normal pass of the same generator keeps everything else. So a vein is never cut by a pass boundary.
     */
    public static void mcc$enterShiftedPass(int shift) {
        DEEP_PASSES.incrementAndGet();
        dev.modding.legacyconnector.core.worldgen.OreSpread.reset();
        DEEP_SHIFT.set(new int[] {shift, Integer.MAX_VALUE});
    }

    private static int deepCross() {
        int[] s = DEEP_SHIFT.get();
        return s == null ? DEEP_CROSS : s[1];
    }

    private static boolean shiftedPass() {
        int[] s = DEEP_SHIFT.get();
        return DEEP_PASSES.get() != 0 && s != null && s[1] == Integer.MAX_VALUE;
    }

    /**
     * Blocks with a tile entity the current deep pass refused (it keeps ores only, see {@link #mcc$splitDrops}), each with the throwaway
     * tile entity handed out for it. A structure generator run again in the deep pass asks for the tile of the block it just placed:
     * ChromatiCraft's dungeon generator failed on the missing controller ("te" is null) for every dungeon the deep pass tried. It gets a
     * stand-in that is never placed, and the deep layer stops running a generator that builds such structures
     * ({@link #mcc$takeDeepStructure}).
     */
    private static final ThreadLocal<java.util.Map<BlockPos, Object[]>> DEEP_REFUSED = new ThreadLocal<>();

    private static void mcc$deepRefused(BlockPos p, BlockState state) {
        if (!inDeepPass() || !state.hasBlockEntity()) return;
        java.util.Map<BlockPos, Object[]> refused = DEEP_REFUSED.get();
        if (refused == null) DEEP_REFUSED.set(refused = new java.util.HashMap<>());
        if (refused.size() < 4096) refused.put(p.immutable(), new Object[] {state, null});
    }

    /** Set when the current deep pass kept a write (an ore). */
    private static final ThreadLocal<Boolean> DEEP_KEPT = new ThreadLocal<>();

    /** True once if the deep pass kept a write since the last call on this thread. */
    public static boolean mcc$takeDeepKept() {
        boolean kept = DEEP_KEPT.get() != null;
        DEEP_KEPT.remove();
        return kept;
    }

    /** True once if the deep pass refused a block with a tile entity since the last call on this thread (the generator builds structures). */
    public static boolean mcc$takeDeepStructure() {
        java.util.Map<BlockPos, Object[]> refused = DEEP_REFUSED.get();
        DEEP_REFUSED.remove();
        return refused != null && !refused.isEmpty();
    }

    private TileEntity mcc$deepStandIn(BlockPos p) {
        java.util.Map<BlockPos, Object[]> refused = DEEP_REFUSED.get();
        Object[] entry = refused == null ? null : refused.get(p);
        if (entry == null) return null;
        if (entry[1] == null) {
            try {
                BlockState state = (BlockState) entry[0];
                Block block = BlockBridge.legacyBlock(state);
                int meta = BlockBridge.legacyMeta(state);
                TileEntity te = block != null && block.hasTileEntity(meta) ? block.createTileEntity(this, meta) : null;
                if (te != null) {
                    te.worldObj = this;
                    te.xCoord = p.getX();
                    te.yCoord = p.getY() - deepShift();
                    te.zCoord = p.getZ();
                }
                entry[1] = te != null ? te : Boolean.FALSE;
            } catch (RuntimeException | LinkageError e) {
                entry[1] = Boolean.FALSE;
            }
        }
        return entry[1] instanceof TileEntity te ? te : null;
    }

    public static void mcc$leaveDeepPass() {
        DEEP_SHIFT.remove();
        DEEP_PASSES.decrementAndGet();
    }

    private static int deepShift() {
        int[] s = DEEP_SHIFT.get();
        return s == null ? 0 : s[0];
    }

    private static boolean inDeepPass() {
        return DEEP_PASSES.get() != 0 && DEEP_SHIFT.get() != null;
    }

    /** Whether this thread runs a deep pass (legacy structures made modern are placed once, by the game: MapGenStructures1710). */
    /** Set while a legacy generator whose deep layer is active runs its normal pass (see {@link #mcc$splitDrops}). */
    private static final ThreadLocal<Integer> MCC_ORE_SPLIT = ThreadLocal.withInitial(() -> 0);

    public static void mcc$setOreSplit(boolean on) {
        MCC_ORE_SPLIT.set(on ? 1 : 0);
    }

    /** Normal pass of a generator whose ores come from the shifted pass: 0 = no split, 1 = split by cell (old), 2 = ores refused (shifted). */
    public static void mcc$setOreMode(int mode) {
        dev.modding.legacyconnector.core.worldgen.OreSpread.reset();
        MCC_ORE_SPLIT.set(mode);
    }

    /**
     * Keeps legacy ores as common as in the original mod although the deep pass runs each generator a second time below y=0: an ore
     * write (natural overworld stone replaced by another solid block) in legacy y 0-63, the band both passes cover, is kept by exactly
     * one of them, chosen per legacy position; every other write of the deep pass is refused (no second copy of underground
     * structures). So a chunk gets the 1.7.10 number of ores, the bottom band spread over -64..63.
     */
    private boolean mcc$splitDrops(int x, int y, int z, BlockPos p, BlockState state) {
        return mcc$splitDrops(lvl(), x, y, z, p, state);
    }

    /** {@link #mcc$splitDrops} for the accessor the caller already fetched (it is two thread-local lookups, in ore loops per block). */
    private static boolean mcc$splitDrops(LevelAccessor access, int x, int y, int z, BlockPos p, BlockState state) {
        boolean deep = inDeepPass();
        int mode = MCC_ORE_SPLIT.get();
        if (!deep && mode == 0) return false;
        if (!(access instanceof net.minecraft.server.level.WorldGenRegion)) return deep && !shiftedPass() && p.getY() >= 0;
        boolean shifted = deep ? shiftedPass() : mode == 2;
        if (!deep && !shifted && (y < 0 || y > 63)) return false;
        BlockState current = access.getBlockState(p);
        // a block with a tile entity is a structure piece (a controller, chest or spawner set into rock), never an ore: refused as
        // one, its generator found no tile entity where it had just placed the block and gave up the structure
        boolean ore = !state.isAir() && current.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)
                && !state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD) && !state.hasBlockEntity();
        // A bedrock ore (bedrock replaced by a solid block: HBM's bedrock ore and the depth rock around it, #380) belongs to the floor of
        // the world, which only the deep pass reaches: it is kept there whole and refused by the normal pass (no cell split). It was
        // refused by both, and the generator then failed on the missing tile entity of the refused ore, losing the rest of its chunk.
        if (!state.isAir() && current.is(Blocks.BEDROCK) && !state.is(Blocks.BEDROCK)) return !deep;
        // shifted mode: the shifted pass keeps the ore writes only, the normal pass everything but them (no cell cut through a vein)
        // (an ore vein is kept by one of the two passes as a whole, see OreSpread)
        if (shifted) {
            int min = access.getMinBuildHeight();
            int passes = dev.modding.legacyconnector.core.worldgen.OreSpread.deepPasses(min);
            int pass = deep ? dev.modding.legacyconnector.core.worldgen.OreSpread.passIndex(deepShift(), min, passes) : 0;
            int vein = ore ? dev.modding.legacyconnector.core.worldgen.OreSpread.veinPass(x, y, z, passes) : 0;
            return dev.modding.legacyconnector.core.worldgen.OreSpread.refuse(ore, false, pass, deep && deepShift() == min, vein);
        }
        // The deep pass above modern 0 (the crossing band) shares the cells of the normal pass there, keyed by modern height.
        int ky = deep && p.getY() >= 0 ? p.getY() : y;
        boolean toDeep = (cellHash(x >> 3, ky >> 3, z >> 3) & 1) == 0;
        return deep ? !ore || !toDeep : ore && toDeep;
    }

    /**
     * The ore split is decided per 8x8x8 cell, not per block: a per-block choice thinned every vein to a checkerboard (every other
     * block along z, shifting each 8 along y) instead of leaving whole veins and whole gaps. Veins stay as the mod shaped them
     * inside a cell; the share of ores per layer is the same on average.
     */
    private static int cellHash(int cx, int cy, int cz) {
        int h = cx * 73856093 ^ cy * 19349663 ^ cz * 83492791;
        h ^= h >>> 16;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        h *= 0xc2b2ae35;
        h ^= h >>> 16;
        return h;
    }

    /**
     * A generator whose deep layer is active reads the rock below y=0 as stone in its normal pass too, so a vein that starts above 0
     * and reaches below it continues into the deep layer (it was cut at y=0: the deep pass generates its own veins elsewhere, and
     * deepslate was not the stone a vein may replace). The ore split ({@link #mcc$splitDrops}) is untouched: it covers 0..63 only.
     */
    private boolean mcc$oreVeinBelowZero(int y) {
        return y < 0 && MCC_ORE_SPLIT.get() == 1 && lvl() instanceof net.minecraft.server.level.WorldGenRegion;
    }

    public static boolean mcc$inShiftedPass() {
        return shiftedPass();
    }

    public static boolean mcc$inDeepPass() {
        return inDeepPass();
    }

    /** A modern height (surface scans) as the legacy code of this thread sees it. */
    private static int legacyY(int modernY) {
        return DEEP_PASSES.get() == 0 ? modernY : modernY - deepShift();
    }

    /**
     * During a deep pass, everything from modern y=0 up is solid rock to the legacy code: writes there are refused, so a surface
     * generator must not find a surface to build on. It did: ChromatiCraft's PylonGenerator found the real surface (shifted up),
     * placed a pylon whose every block was refused and then failed on the missing tile entity ("te" is null).
     */
    private static boolean mcc$aboveDeepLayer(int legacyY) {
        return inDeepPass() && legacyY + deepShift() >= deepCross();
    }

    /**
     * How far above modern y=0 the deep pass still reads and writes (ores only, see {@link #mcc$splitDrops}): a vein of the deep
     * pass that reaches up to 0 continues into the band above instead of ending flat at the old 1.7.10 floor line (CustomOreGen veins
     * did not cross y=0, #82). Everything higher is solid rock to the legacy code, as before.
     */
    private static final int DEEP_CROSS = 16;

    /**
     * The rock above the deep layer ends where the 1.7.10 world did (y=256): above it is air, as there. Generators that walk
     * up until they reach air never stopped otherwise (Thaumcraft's WorldGenEldritchRing.LocationIsValidSpawn hung world
     * creation, every other generator thread waiting on the legacy generation lock).
     */
    private boolean mcc$aboveLegacyTop(int legacyY) {
        return inDeepPass() && legacyY >= legacyTop();
    }

    /**
     * One above the highest legacy y of this thread's deep pass: 256 (the 1.7.10 world) in the split pass, whose rock above y=0 is
     * buried; in the shifted pass the real column shifted down, so veins reach the modern top (320 - (-64) = 384; they stopped at
     * modern 192, CustomOreGen #82).
     */
    private int legacyTop() {
        if (!shiftedPass()) return 256;
        LevelAccessor level = lvl();
        return level == null ? 256 : Math.max(256, level.getMaxBuildHeight() - deepShift());
    }

    // ------------------------------------------------------------------ virtual fields

    public static EnumDifficulty mcc$get$difficultySetting(World w) {
        // a World without a level (mods build entities during init to read their settings): 1.7.10's default difficulty
        LevelAccessor level = w.lvl();
        return level == null ? EnumDifficulty.NORMAL : EnumDifficulty.mcc$of(level.getDifficulty());
    }

    public static void mcc$set$difficultySetting(World w, EnumDifficulty d) {
        // the difficulty is a server setting; legacy code that sets it directly changes nothing
    }

    public static List mcc$get$playerEntities(World w) {
        List<EntityPlayer> out = new ArrayList<>();
        if (w.lvl() == null) return out;
        for (var p : w.lvl().players()) out.add((EntityPlayer) EntityBridge.wrap(p));
        // the server self tests act through a fake player that is not in the level's player list: legacy code that looks the acting player up in
        // playerEntities (GUI opening, per-player state) needs it there while the test runs
        for (var p : MCC_TEST_PLAYERS) if (p.level() == w.mcc$fullLevel() && !w.lvl().players().contains(p)) out.add((EntityPlayer) EntityBridge.wrap(p));
        return out;
    }

    /** Fake players of the server self tests that count as players of their level for {@code playerEntities} (see {@link #mcc$get$playerEntities}). */
    public static final java.util.Set<net.minecraft.server.level.ServerPlayer> MCC_TEST_PLAYERS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Phantom: redirected to {@link #mcc$get$activeChunkSet}. The loaded chunks around players (the ones that tick). */
    @Deprecated
    public java.util.Set activeChunkSet;

    /** The loaded chunks within 7 chunks of a player, as vanilla 1.7.10 ticked them (empty on the client and without players). */
    public static java.util.Set mcc$get$activeChunkSet(World w) {
        java.util.Set<ChunkCoordIntPair> out = new java.util.HashSet<>();
        if (!(w.mcc$fullLevel() instanceof ServerLevel s)) return out;
        for (var p : s.players()) {
            int cx = p.chunkPosition().x, cz = p.chunkPosition().z;
            for (int dx = -7; dx <= 7; dx++) {
                for (int dz = -7; dz <= 7; dz++) {
                    if (mcc$chunkReady(s, cx + dx, cz + dz)) out.add(new ChunkCoordIntPair(cx + dx, cz + dz));
                }
            }
        }
        return out;
    }

    /** The entity list of this server tick (see {@link #mcc$get$loadedEntityList}). */
    private List<Entity> mcc$entityList;
    private int mcc$entityListTick = -1;

    /**
     * The loaded entities, built once per server tick. Mods loop over it by index and read the field on every step
     * ({@code for (i < world.loadedEntityList.size()) world.loadedEntityList.get(i)}: Portal Gun every tick), so building it on each
     * read cost entities squared per tick. Entities legacy code spawns or removes through this world are added or dropped at once.
     */
    public static List mcc$get$loadedEntityList(World w) {
        Level level = w.mcc$levelObject();
        if (!(level instanceof ServerLevel s)) {
            if (level == null || !level.isClientSide()) return new ArrayList<>();
            // the client's world held its entities too: Traincraft finds the train of its GUI (openGui x = entity id) in it
            int clientTick = (int) level.getGameTime();
            if (w.mcc$entityList != null && w.mcc$entityListTick == clientTick) return w.mcc$entityList;
            List<Entity> clientOut = dev.modding.legacyconnector.v1_7_10.client.ClientEntities.all(level);
            w.mcc$entityList = clientOut;
            w.mcc$entityListTick = clientTick;
            return clientOut;
        }
        // only the server thread may walk the level's entity storage: a generation thread (a region view on C2ME's or the game's workers) iterating
        // it raced the server's adds and removes; such a thread sees no loaded entities (its region's own come through getEntitiesWithinAABB)
        if (!s.getServer().isSameThread()) return new ArrayList<>();
        int tick = s.getServer().getTickCount();
        // entities of the chunks around players arrive a few ticks after the chunk (a player just moved here): wait for them
        boolean waited = s.getServer().isSameThread() && dev.modding.legacyconnector.v1_7_10.bridge.EntityLoading.awaitAround(s);
        if (!waited && w.mcc$entityList != null && w.mcc$entityListTick == tick) return w.mcc$entityList;
        List<Entity> out = new ArrayList<>();
        for (var e : s.getAllEntities()) out.add(EntityBridge.wrap(e));
        w.mcc$entityList = out;
        w.mcc$entityListTick = tick;
        return out;
    }

    public static List mcc$get$loadedTileEntityList(World w) {
        return new ModTickList(w);
    }

    /**
     * What a mod does to the world's tile entity ticking list: a tile entity it adds is ticked by the layer's host, one it removes is
     * not (IndustrialCraft 2 adds its tiles to the list from a world tick callback on the server only and never on the client, which
     * does not simulate them; {@code canUpdate()} is false for all of them).
     */
    private static final class ModTickList extends java.util.AbstractList<Object> {
        private final World world;
        private List<TileEntity> snapshot;

        ModTickList(World world) {
            this.world = world;
        }

        // Only readers need a snapshot. Registering a tick must not scan chunks or re-register existing tiles.
        private List<TileEntity> tiles() {
            if (snapshot != null) return snapshot;
            snapshot = new ArrayList<>();
            if (world.mcc$levelObject() instanceof ServerLevel level && level.getServer().isSameThread()) {
                for (var holder : level.getChunkSource().chunkMap.getChunks()) {
                    var chunk = holder.getTickingChunk();
                    if (chunk == null) continue;
                    for (var be : chunk.getBlockEntities().values()) {
                        if (be.isRemoved()) continue;
                        TileEntity tile = TileEntityBridge.legacyAt(world, be.getBlockPos());
                        if (tile != null) snapshot.add(tile);
                    }
                }
            }
            return snapshot;
        }

        @Override
        public int size() {
            return tiles().size();
        }

        @Override
        public Object get(int index) {
            return tiles().get(index);
        }
        @Override
        public boolean add(Object o) {
            if (o instanceof TileEntity te) {
                te.mcc$modTicked = true;
                if (te.mcc$host instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockEntity be) be.mcc$tickingChanged();
            }
            return true;
        }

        @Override
        public boolean remove(Object o) {
            if (o instanceof TileEntity te) te.mcc$modTicked = false;
            return false;
        }
    }

    // ------------------------------------------------------------------ blocks

    /**
     * A server level that has not loaded the chunk: legacy code read such blocks as air, while the modern level would load the
     * chunk and wait for it, which deadlocks when a tile entity reads its neighbours as its own chunk unloads (world save and exit hang).
     * Likewise a chunk outside the generation region a generator runs in (the region throws; Galacticraft's moon dungeons read
     * past the chunks being decorated).
     */
    private boolean unloaded(int x, int z) {
        return unloaded(lvl(), x, z);
    }

    /** {@link #unloaded} for the accessor the caller already fetched (it is two thread-local lookups, in ore loops per block). */
    private static boolean unloaded(LevelAccessor access, int x, int z) {
        if (access instanceof net.minecraft.server.level.WorldGenRegion region) return !dev.modding.legacyconnector.core.worldgen.RegionChunks.readable(region, x >> 4, z >> 4);
        if (!(access instanceof net.minecraft.server.level.ServerLevel sl) || mcc$chunkReady(sl, x >> 4, z >> 4)) return false;
        if (MCC_LOAD_ON_READ.get() == Boolean.TRUE && sl.getServer().isSameThread() && dev.modding.legacyconnector.core.worldgen.LegacySearches.mayLoad(sl, x >> 4, z >> 4)) {
            // inside a teleporter's placeInPortal: 1.7.10 loaded (and generated) the chunk a block read touched, which is how a portal search
            // finds the portal of a dimension nobody has visited yet (Thaumcraft's Outer Lands entrance, found by scanning 128 blocks around)
            sl.getChunk(x >> 4, z >> 4);
            return false;
        }
        return true;
    }

    /**
     * A chunk of a server level that is fully loaded right now, so reading it does not wait. {@code ServerChunkCache.hasChunk} (and
     * {@code Level.hasChunkAt}) is also true for a chunk that is still being generated or promoted, its ticket level is enough, and a
     * read of it then waits on the server thread until generation has finished it: Gany's Surface's snow tick reads the height of
     * every chunk of {@code activeChunkSet}, and next to a moving player the server stood still for up to 25 s per tick. Legacy code
     * checks existence before it reads ({@code blockExists}, {@code chunkExists}, {@code activeChunkSet}), as 1.7.10 only had loaded
     * chunks there. Safe from any thread.
     */
    public static boolean mcc$chunkReady(ServerLevel level, int cx, int cz) {
        return dev.modding.legacyconnector.core.ReadyChunks.ready(level, cx, cz); // also chunks stored outside the chunk map (ship plots)
    }

    /** {@code Level.hasChunkAt}, for a server level only true for a chunk that is ready (see {@link #mcc$chunkReady}). */
    private boolean mcc$hasChunkAt(BlockPos p) {
        return lvl() instanceof ServerLevel sl ? mcc$chunkReady(sl, p.getX() >> 4, p.getZ() >> 4) : lvl().hasChunkAt(p);
    }

    /**
     * Set while legacy code runs for one explicit action on the server thread (a teleporter placing an arriving entity, a command, a
     * packet a player sent): block and height reads load the chunks they touch, as every read did in 1.7.10. Such an action happens once,
     * not every tick, and it may need the real ground far away: LOTR's map travel reads the surface height before it moves the player,
     * and stood it at sea level or y=0 otherwise. Per-tick legacy code (tile entities, entities, events) keeps reading without waiting.
     */
    public static final ThreadLocal<Boolean> MCC_LOAD_ON_READ = new ThreadLocal<>();

    /** Runs {@code action} with {@link #MCC_LOAD_ON_READ} set (restored afterwards: actions nest). */
    public static void mcc$loadingReads(Runnable action) {
        Boolean before = MCC_LOAD_ON_READ.get();
        MCC_LOAD_ON_READ.set(Boolean.TRUE);
        try {
            action.run();
        } finally {
            if (before == null) MCC_LOAD_ON_READ.remove();
            else MCC_LOAD_ON_READ.set(before);
        }
    }

    /**
     * A block of a server level read from another thread (a world generator holding an entity of the real world, such as
     * Immersive Engineering's village item frames): only a chunk that is fully loaded right now is read. The level itself
     * would wait for the chunk on the server thread, which may be waiting for this very generation (the server hung).
     * Null when the read happens on the server thread or in a generation region.
     */
    private BlockState mcc$offThreadState(LevelAccessor access, int x, int y, int z) {
        if (!(access instanceof net.minecraft.server.level.ServerLevel sl) || sl.getServer().isSameThread()) return null;
        var chunk = dev.modding.legacyconnector.core.ReadyChunks.now(sl, x >> 4, z >> 4);
        return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos(x, y, z));
    }

    /** A read of a populator more than one chunk from the one it decorates ({@code GenerationFarReads}); null for any other read. */
    /**
     * The block a deferred write will put at {@code (x, y, z)} when this world is a generation region and the position lies past the chunks
     * it can write (the chunk views of radius 2 to 8 read the region's proto chunks, which do not hold those writes yet); null otherwise.
     */
    public BlockState mcc$pendingFarWrite(int x, int y, int z) {
        if (!(lvl() instanceof net.minecraft.server.level.WorldGenRegion region)) return null;
        var center = region.getCenter();
        if (Math.abs((x >> 4) - center.x) <= 1 && Math.abs((z >> 4) - center.z) <= 1) return mcc$waitingInReach(region, x, y, z);
        return dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.pendingState(region.getLevel(), new BlockPos(x, y, z));
    }

    /**
     * The block an earlier generator run left waiting for a neighbour of the chunk being decorated: 1.7.10 had it in that chunk already, so a
     * generator sees it, and what it writes there replaces it ({@code DeferredGenWrites.overwritten}). Null when there is none, and in the deep
     * passes, whose heights are not the real ones and which place ores only.
     */
    private static BlockState mcc$waitingInReach(net.minecraft.server.level.WorldGenRegion region, int x, int y, int z) {
        return inDeepPass() ? null : dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.waitingInReach(region.getLevel(), new BlockPos(x, y, z));
    }

    private boolean mcc$waitsInRegion(BlockPos p) {
        return lvl() instanceof net.minecraft.server.level.WorldGenRegion region && mcc$waitingInReach(region, p.getX(), p.getY(), p.getZ()) != null;
    }

    /** A direct write of a generator: an older block that still waits for the position must not be placed over it later. */
    private static void mcc$replacesWaiting(LevelAccessor level, BlockPos p) {
        if (level instanceof net.minecraft.server.level.WorldGenRegion region && !inDeepPass()) dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.overwritten(region.getLevel(), p);
    }

    private BlockState mcc$farGenState(LevelAccessor access, int x, int y, int z) {
        if (!(access instanceof net.minecraft.server.level.WorldGenRegion region)) return null;
        var center = region.getCenter();
        if (Math.abs((x >> 4) - center.x) <= 1 && Math.abs((z >> 4) - center.z) <= 1) return mcc$waitingInReach(region, x, y, z);
        return dev.modding.legacyconnector.v1_7_10.bridge.GenerationFarReads.state(region, mcc$readPos(x, y, z));
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        BlockState own = ownState(x, y, z);
        if (own != null) return BlockBridge.legacyBlock(own);
        int under = mcc$underWorld(y);
        if (under != 0) return under == 1 ? legacyconnector.v1_7_10.net.minecraft.init.Blocks.bedrock : legacyconnector.v1_7_10.net.minecraft.init.Blocks.air;
        // one accessor for the whole read (it is two thread-local lookups, and ore loops ask per block)
        LevelAccessor access = lvl();
        BlockState far = mcc$farGenState(access, x, y, z);
        if (far == null && unloaded(access, x, z) || mcc$aboveLegacyTop(y)) return legacyconnector.v1_7_10.net.minecraft.init.Blocks.air;
        if (mcc$aboveDeepLayer(y)) return legacyconnector.v1_7_10.net.minecraft.init.Blocks.stone;
        BlockState offThread = far != null ? far : mcc$offThreadState(access, x, y, z);
        BlockState state = offThread != null ? offThread : access.getBlockState(mcc$readPos(x, y, z));
        // Ore generators replace stone; the deep layer is deepslate and tuff.
        if (mcc$isDeepslateHost(state) && (inDeepPass() || mcc$oreVeinBelowZero(y))) return legacyconnector.v1_7_10.net.minecraft.init.Blocks.stone;
        if (mcc$bedrockFloor(x, y, z, state)) return legacyconnector.v1_7_10.net.minecraft.init.Blocks.bedrock;
        return BlockBridge.legacyBlock(state);
    }

    /**
     * 1.7.10's overworld always had bedrock at y=0, and mods rely on it: Traincraft's track pieces check their origin, which
     * is (0,0,0) until placement finishes, and break when it is air. Only that exact origin answers bedrock: every other y=0 position
     * shows its real air (the layer used to be bedrock everywhere, so BuildCraft's wells and quarries stopped digging at y=0 and no
     * block could be placed there, #329). Where a modern world extends below 0 and has air at
     * y=0 (superflat worlds, caves), the legacy view answers bedrock. Nether and End views (bottom 0) are unchanged.
     */
    /**
     * Below the world, as 1.7.10 had it: every 1.7.10 world had a bedrock layer at its bottom and air under it, and legacy code scans
     * down with no lower bound, ended only by that layer ("while air or see-through": ChromatiCraft's Artificial Sky, portal teleporters
     * looking for ground) or by the air under it ("while solid"). A world without a floor (a void or sky world, a moving contraption's
     * sub-level) never ended the first kind and froze the game. 0 = inside the world, 1 = the floor layer just under the lowest build
     * height (bedrock: solid, opaque, not air), 2 = below it (air). tools/dev/ScanUnboundedScans.java lists the mods' scans of this shape.
     * In a generation view the layer is far deeper: a generator must see the air 1.7.10 had under the End's void, not ground (WorldFloor, #307).
     */
    private int mcc$underWorld(int legacyY) {
        LevelAccessor level = lvl();
        return dev.modding.legacyconnector.core.worldgen.WorldFloor.at(inDeepPass() ? legacyY + deepShift() : legacyY, level.getMinBuildHeight(), !(level instanceof Level));
    }

    private boolean mcc$bedrockFloor(int x, int y, int z, BlockState state) {
        return x == 0 && y == 0 && z == 0 && state.isAir() && lvl().getMinBuildHeight() < 0;
    }

    /**
     * The state of the block entity being saved, read by its own legacy tile entity: a chunk that is saving or unloading is no longer
     * "loaded" for the level (or is saved from another thread), so reads of the tile's own block answered air and metadata 0 and
     * BuildCraft's engines wrote kind 0 (every engine came back a wooden one after a reload, #329). Set around writeToNBT.
     */
    private static final ThreadLocal<Object[]> MCC_OWN_STATE = new ThreadLocal<>();

    /** Threads inside {@link #mcc$enterOwnState} right now: while none is, block reads skip the thread-local lookup. */
    private static final java.util.concurrent.atomic.AtomicInteger MCC_OWN_ACTIVE = new java.util.concurrent.atomic.AtomicInteger();

    public static Object[] mcc$enterOwnState(BlockPos pos, BlockState state) {
        MCC_OWN_ACTIVE.incrementAndGet();
        Object[] previous = MCC_OWN_STATE.get();
        MCC_OWN_STATE.set(new Object[] {pos.immutable(), state});
        return previous;
    }

    public static void mcc$leaveOwnState(Object[] previous) {
        MCC_OWN_ACTIVE.decrementAndGet();
        if (previous == null) MCC_OWN_STATE.remove();
        else MCC_OWN_STATE.set(previous);
    }

    private static BlockState ownState(int x, int y, int z) {
        if (MCC_OWN_ACTIVE.get() == 0) return null;
        Object[] own = MCC_OWN_STATE.get();
        if (own == null) return null;
        BlockPos p = (BlockPos) own[0];
        return p.getX() == x && p.getY() == y && p.getZ() == z ? (BlockState) own[1] : null;
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        BlockState own = ownState(x, y, z);
        if (own != null) return BlockBridge.legacyMeta(own);
        if (mcc$underWorld(y) != 0) return 0;
        LevelAccessor access = lvl();
        BlockState far = mcc$farGenState(access, x, y, z);
        if (far == null && unloaded(access, x, z) || mcc$aboveDeepLayer(y)) return 0;
        BlockState offThread = far != null ? far : mcc$offThreadState(access, x, y, z);
        return BlockBridge.legacyMeta(offThread != null ? offThread : access.getBlockState(mcc$readPos(x, y, z)));
    }

    /**
     * Legacy generators spill structures and trees past the chunk being populated; a generation region only accepts writes
     * within one chunk of its centre (and logs an error with a stack trace for each refused one, which is slow and noisy).
     */
    private boolean outsideRegion(BlockPos p) {
        if (inDeepPass() && p.getY() >= deepCross()) return true;
        if (lvl() instanceof net.minecraft.server.level.WorldGenRegion r) {
            var c = r.getCenter();
            return Math.abs((p.getX() >> 4) - c.x) > 1 || Math.abs((p.getZ() >> 4) - c.z) > 1;
        }
        return false;
    }

    /**
     * A write of a populator past its generation region (not the deep pass, which writes below 0 only) is placed when that chunk
     * is loaded: 1.7.10 generated the chunk on the spot (Witchery's Torment mazes span four chunks from chunk 0, 0).
     */
    /** @param meta the metadata of a metadata write (state null); -2 for a torch written with a direction or as standing, which keeps it */
    private void deferOutsideRegion(BlockPos p, BlockState state, int meta) {
        if (!(lvl() instanceof net.minecraft.server.level.WorldGenRegion r) || inDeepPass() && p.getY() >= deepCross()) return;
        // The shifted pass keeps ore writes only ({@link #mcc$splitDrops}), but past the region the block it would replace is unknown, so that
        // filter cannot run: a structure generator's second (shifted) run queued its air, stairs, chest and tile entity again after the normal
        // run's, and the repeat replaced the filled chests by empty ones (Advanced Lightsabers' Sith tomb). Only plain full blocks that are
        // ores are queued by it: any other full block a generator spills past its region (a cloud in the sky) was queued again by every
        // shifted run, each copy a fixed distance lower and cut off at the region's edge.
        if (shiftedPass() && (state == null || state.isAir() || state.getBlock() instanceof net.minecraft.world.level.block.EntityBlock
                || !state.isCollisionShapeFullBlock(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO) || !mcc$oreLike(state))) return;
        Runnable write = state != null ? () -> dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.block(r.getLevel(), p, state, meta != -2)
                : () -> dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.meta(r.getLevel(), p, meta);
        // part of what the generator run builds (a locatable legacy structure, LegacyGeneratorStructures)
        dev.modding.legacyconnector.core.worldgen.LegacyGeneratorStructures.observeDeferred(r, p, state);
        // held with the generator run until it returns (DeferredGenWrites.beginRun); a call InPlaceStructureGuard undoes drops them
        write.run();
    }

    /** An ore as the shifted pass keeps it: tagged as one ({@code c:ores}), or a legacy block of rock (1.7.10 ores are; mods do not all tag theirs). */
    private static boolean mcc$oreLike(BlockState state) {
        if (state.is(net.minecraftforge.common.Tags.Blocks.ORES)) return true;
        Block legacy = BlockBridge.rawLegacyBlock(state);
        return legacy != null && legacy.getMaterial() == legacyconnector.v1_7_10.net.minecraft.block.material.Material.rock;
    }

    /** Whether {@code state} is a deep-layer rock host (deepslate, tuff, or any block in {@code deepslate_ore_replaceables}). */
    private static boolean mcc$isDeepslateHost(BlockState state) {
        return state.is(Blocks.DEEPSLATE) || state.is(Blocks.TUFF) || state.is(net.minecraft.tags.BlockTags.DEEPSLATE_ORE_REPLACEABLES);
    }

    /** Whether {@code state} is a deep-layer rock host or an already-placed deepslate ore (mod or vanilla). */
    private static boolean mcc$isDeepslateOrDeepOre(BlockState state) {
        if (mcc$isDeepslateHost(state)) return true;
        if (state.getBlock() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter a && a.isDeepVariant()) return true;
        var key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return "minecraft".equals(key.getNamespace()) && key.getPath().startsWith("deepslate_") && key.getPath().endsWith("_ore");
    }

    /**
     * An ore placed into deepslate/tuff (or over a deepslate ore), or generated anywhere below {@code y = 0}, becomes the ore's deepslate
     * variant so stone ore variants never spawn below {@code y = 0}.
     */
    public static BlockState mcc$deepslateOre(LevelAccessor level, BlockState state, BlockPos p, boolean worldgen) {
        if (state == null || level == null) return state;
        boolean belowZero = worldgen && p.getY() < 0;
        if (!(state.getBlock() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter)) {
            // vanilla ores placed by legacy generators below y=0 or into deepslate/tuff use the deepslate variant
            var key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if ("minecraft".equals(key.getNamespace()) && key.getPath().endsWith("_ore") && !key.getPath().startsWith("deepslate_")
                    && (belowZero || mcc$isDeepslateOrDeepOre(level.getBlockState(p)))) {
                var twin = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(
                        new net.minecraft.resources.ResourceLocation("minecraft", "deepslate_" + key.getPath()));
                if (twin.isPresent()) return twin.get().defaultBlockState();
            }
            return state;
        }
        if (!(state.getBlock() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter a) || a.isDeepVariant()) return state;
        var twin = a.familyBase().deepVariant(); // a flattened subtype block shares its base's twin
        if (twin == null) return state;
        int meta = dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter.metaOf(state);
        // an ore sharing its block with machines: only the values without a tile entity are rock
        if (a instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyEntityHost && ((Block) a.legacy()).hasTileEntity(meta)) return state;
        if (belowZero) return twin.stateForMeta(meta);
        BlockState current = level.getBlockState(p);
        boolean deep = mcc$isDeepslateOrDeepOre(current)
                || dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter.sameFamily(current.getBlock(), twin.block());
        return deep ? twin.stateForMeta(meta) : state;
    }

    private BlockState deepslateOre(BlockState state, BlockPos p) {
        LevelAccessor level = lvl();
        return mcc$deepslateOre(level, state, p, inDeepPass() || level instanceof net.minecraft.server.level.WorldGenRegion);
    }

    /** {@link #deepslateOre} for the accessor the caller already fetched (setBlock fetched it first thing). */
    private BlockState deepslateOre(LevelAccessor level, BlockState state, BlockPos p) {
        return mcc$deepslateOre(level, state, p, inDeepPass() || level instanceof net.minecraft.server.level.WorldGenRegion);
    }

    /**
     * Keeps grass, podzol and mycelium {@code snowy} as the block above says while legacy code generates: a generation region makes no
     * neighbour shape updates, so a plant a legacy decorator put where a snow layer lay (snow is replaceable) left snowy grass under
     * flowers, and a snow layer a legacy generator laid left plain grass under it. 1.7.10 drew the snowy grass from the block above.
     */
    private static void mcc$fixSnowy(net.minecraft.server.level.WorldGenRegion region, BlockPos p, BlockState before, BlockState state) {
        var snowy = net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY;
        boolean snowNow = state.is(net.minecraft.tags.BlockTags.SNOW);
        if (before != null && before.is(net.minecraft.tags.BlockTags.SNOW) != snowNow && p.getY() > region.getMinBuildHeight()) {
            BlockPos below = p.below();
            BlockState under = region.getBlockState(below);
            if (under.hasProperty(snowy) && under.getValue(snowy) != snowNow) {
                region.setBlock(below, under.setValue(snowy, snowNow), net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
            }
        }
        if (state.hasProperty(snowy) && p.getY() + 1 < region.getMaxBuildHeight()) {
            boolean above = region.getBlockState(p.above()).is(net.minecraft.tags.BlockTags.SNOW);
            if (state.getValue(snowy) != above) {
                region.setBlock(p, state.setValue(snowy, above), net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
            }
        }
    }

    /** The flags of a block change; while {@link #editingBlocks} is set no neighbour hears of it (nor checks its own shape). */
    private int mcc$flags(int flags) {
        return editingBlocks ? flags & ~net.minecraft.world.level.block.Block.UPDATE_NEIGHBORS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE : flags;
    }

    public boolean setBlock(int x, int y, int z, Block block, int meta, int flags) {
        flags = mcc$flags(flags);
        // this thread's level (or generation region) and deep pass, looked up once: every write asked for them again, a thread-local
        // lookup each, in legacy generators' tight loops
        LevelAccessor genLevel = lvl();
        boolean genDeep = inDeepPass();
        BlockState asked = BlockBridge.toModern(block, meta);
        BlockPos p = pos(x, y, z);
        // an addon's replacement of this block's placement (LegacyBlocks.onLegacyPlace); null placed nothing
        BlockState state = dev.modding.legacyconnector.api.internal.LegacyPlacements.placed(genLevel, p, asked);
        if (state == null) return false;
        // the block whose generation callback runs below: the replacement's when the addon placed another block
        Block placedBlock = state.getBlock() == asked.getBlock() ? block : BlockBridge.rawLegacyBlock(state);
        if (outsideRegion(p)) {
            // the deep pass drops what lies above its band (the normal pass built it); a generator asking for the tile entity of
            // the block it just placed there gets a stand-in, as for the deep pass's other refused writes
            if (genDeep) mcc$deepRefused(p, state);
            dev.modding.legacyconnector.core.worldgen.GenAudit.write(genDeep ? dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.DROPPED_DEEP_BAND : dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.DEFERRED);
            deferOutsideRegion(p, state, meta == 0 || !dev.modding.legacyconnector.core.LegacyTorchSupport.standing(state) ? -1 : -2);
            return false;
        }
        if (mcc$splitDrops(genLevel, x, y, z, p, state)) { // ore split between the normal and the deep pass
            dev.modding.legacyconnector.core.worldgen.GenAudit.write(dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.DROPPED_ORE_SPLIT);
            mcc$deepRefused(p, state);
            return false;
        }
        if (genDeep) DEEP_KEPT.set(Boolean.TRUE);
        state = deepslateOre(genLevel, state, p);
        if (!dev.modding.legacyconnector.core.worldgen.InPlaceStructureGuard.allowWrite(genLevel, p, state)) {
            dev.modding.legacyconnector.core.worldgen.GenAudit.write(dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.DROPPED_STRUCTURE_GUARD);
            return false; // into a modern structure
        }
        mcc$replacesWaiting(genLevel, p);
        state = mcc$pairDoorHalves(p, state);
        state = mcc$turnFromWalls(p, state);
        state = mcc$pairChests(p, state, flags);
        if (meta == 0) state = mcc$attachTorch(p, state);
        // a waterloggable block written into water holds it (a generator's stairs in the sea, a mod's ladder placed underwater), as modern placement does
        state = dev.modding.legacyconnector.v1_7_10.adapter.LegacyWaterlogging.inWater(state, genLevel, p);
        // 1.7.10 (Chunk.func_150807_a) did nothing and returned false for the block and metadata already there. The modern call would get the
        // same answer, but under NeoForge's block snapshot capture (bone meal, item use) it adds a snapshot and removes it again with a linear
        // search, so a generator rewriting its own blocks (a huge tree laying leaves over leaves) turned quadratic and stalled the server.
        if (!(genLevel instanceof net.minecraft.server.level.WorldGenRegion) && genLevel.getBlockState(p) == state) return false;
        TileEntityBridge.beforeBlockChange(this, p);
        TileEntityBridge.beforeSetBlock(this, p, state);
        if (connectsToNeighbours(state)) {
            if (genLevel instanceof net.minecraft.server.level.WorldGenRegion region) {
                // Neighbours may still be missing; the game fixes the shape when the chunk is finished, as for structures.
                BlockState replaced = region.getBlockState(p);
                boolean placed = region.setBlock(p, state, flags);
                if (placed) region.getChunk(p).markPosForPostprocessing(p);
                if (placed) mcc$fixSnowy(region, p, replaced, state);
                ensureGeneratedBlockEntity(region, p, state);
                if (placed) dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.updateRedstoneWhenLoaded(region.getLevel(), p, state);
                dev.modding.legacyconnector.core.worldgen.GenAudit.write(placed ? (state.isAir() ? dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.APPLIED_AIR : dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.APPLIED) : dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.DROPPED_UNCHANGED);
                return placed;
            }
            state = net.minecraft.world.level.block.Block.updateFromNeighbourShapes(state, genLevel, p);
        }
        BlockState before = genLevel instanceof net.minecraft.server.level.WorldGenRegion ? genLevel.getBlockState(p) : null;
        boolean placed = genLevel.setBlock(p, state, flags);
        if (placed) dev.modding.legacyconnector.core.ClickAim.wrote(genLevel, p, flags);
        if (placed && genLevel instanceof net.minecraft.server.level.WorldGenRegion region) {
            mcc$fixSnowy(region, p, before, state);
            mcc$tickGeneratedFluid(region, p, state);
            ensureGeneratedBlockEntity(region, p, state);
            dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.updateRedstoneWhenLoaded(region.getLevel(), p, state);
            if (before != state) dev.modding.legacyconnector.core.worldgen.LegacyRailShapes.connect(region, p, state);
            // an unchanged block is no placement (1.7.10 returned false), and a callback writing itself again would not end
            if (before != state && placedBlock != null) mcc$generatedBlockAdded(placedBlock, x, y, z);
        }
        dev.modding.legacyconnector.core.worldgen.GenAudit.write(placed ? (state.isAir() ? dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.APPLIED_AIR : dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.APPLIED) : dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.DROPPED_UNCHANGED);
        return placed;
    }

    /**
     * 1.7.10's liquids scheduled their first flow tick in {@code onBlockAdded}, which ran in world generation too; a generation region runs
     * no placement callbacks, so a source a generator set beside open air (a spring column on a cliff, a pit of lava) never flowed. Scheduled
     * only for a liquid with an open side, as a flow has nowhere to go otherwise.
     */
    public static void mcc$tickGeneratedFluid(net.minecraft.server.level.WorldGenRegion region, BlockPos p, BlockState state) {
        if (!(state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock)) return;
        var fluid = state.getFluidState();
        if (fluid.isEmpty()) return;
        boolean open = false;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
            if (d == net.minecraft.core.Direction.UP) continue;
            BlockPos n = p.relative(d);
            if (region.hasChunkAt(n) && region.getBlockState(n).isAir()) {
                open = true;
                break;
            }
        }
        if (open) region.scheduleTick(p, fluid.getType(), fluid.getType().getTickDelay(region));
    }

    private static final java.util.Map<Class<?>, Boolean> GENERATED_ON_ADDED = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<Class<?>> FAILED_GENERATED_ADDED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 1.7.10 ran {@code onBlockAdded} for every block written, in world generation too: a Forge fluid schedules its first flow
     * tick there, a mod's crystal takes the side it grows from, a mod's placeholder block replaces itself. A generation region
     * calls nothing, so it runs here for fluids and for mod blocks that have their own.
     */
    /** A mod's furnace, dispenser or chest whose write waited for its chunk and is placed while that chunk generates: turned as in {@code setBlock}. */
    public static void mcc$deferredFrontAdded(LevelAccessor region, BlockPos p, BlockState placed) {
        Block block = placed.hasBlockEntity() ? BlockBridge.rawLegacyBlock(placed) : null;
        if (block == null || block.mcc$vanilla != null || !(block instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockFurnace
                || block instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockDispenser || block instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockChest)) return;
        mcc$wrap(region).mcc$generatedBlockAdded(block, p.getX(), p.getY(), p.getZ());
    }

    private void mcc$generatedBlockAdded(Block block, int x, int y, int z) {
        boolean own = GENERATED_ON_ADDED.computeIfAbsent(block.getClass(), c -> block instanceof legacyconnector.v1_7_10.net.minecraftforge.fluids.BlockFluidBase
                || dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter.overrides(block, "onBlockAdded", World.class, int.class, int.class, int.class));
        // mod torches and rails inherit theirs from the game's classes: a torch without a direction finds its wall, a rail its neighbours
        // a furnace, dispenser or chest faces away from the walls
        if (!own && !(block instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockRailBase)
                && !(block instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockFurnace)
                && !(block instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockDispenser)
                && !(block instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockChest)
                && !(block instanceof legacyconnector.v1_7_10.net.minecraft.block.BlockTorch && getBlockMetadata(x, y, z) == 0)) return;
        try {
            block.onBlockAdded(this, x, y, z);
        } catch (RuntimeException | LinkageError e) {
            if (FAILED_GENERATED_ADDED.add(block.getClass())) {
                org.slf4j.LoggerFactory.getLogger("LegacyConnector/WorldGen").warn("onBlockAdded of the generated block {} failed (logged once)",
                        block.getClass().getName(), e);
            }
        }
    }


    /** A furnace, dispenser or lone chest faces away from the walls, whatever metadata came with the block ({@link dev.modding.legacyconnector.core.LegacyFrontFacing}). */
    private BlockState mcc$turnFromWalls(BlockPos p, BlockState state) {
        if (isRemote || !state.hasBlockEntity()) return state;
        LevelAccessor level = lvl();
        if (level.getBlockState(p) == state) return state; // the block and metadata already there: 1.7.10 did nothing
        return dev.modding.legacyconnector.core.LegacyFrontFacing.ignoringWritten(state, side -> {
            BlockPos at = p.relative(side);
            return !outsideRegion(at) && dev.modding.legacyconnector.core.LegacyFrontFacing.solidAt(level, at);
        });
    }

    /** A torch written without a direction hangs on the wall 1.7.10 picked for it ({@link dev.modding.legacyconnector.core.LegacyTorchSupport}). */
    private BlockState mcc$attachTorch(BlockPos p, BlockState state) {
        if (!dev.modding.legacyconnector.core.LegacyTorchSupport.standing(state)) return state;
        LevelAccessor level = lvl();
        return dev.modding.legacyconnector.core.LegacyTorchSupport.attach(state, p, (at, side) -> !outsideRegion(at) && level.hasChunkAt(at)
                && level.getBlockState(at).isFaceSturdy(level, at, side));
    }

    /**
     * 1.7.10 chests had no pairing state: two chests of one block side by side were one double chest (a generator's two {@code setBlock(..., chest, 0, 2)}
     * calls, Rubber Ducky Pond's chests). A modern chest holds the pairing as {@code type}, so the second lone chest placed next to a lone one is
     * written as the other half of a pair, both facing the way 1.7.10's {@code onBlockAdded} oriented them (see {@link dev.modding.legacyconnector.core.LegacyChestJoin}).
     * The partner is written first, without shape updates, in the world and in a generation region alike.
     */
    private BlockState mcc$pairChests(BlockPos p, BlockState state, int flags) {
        if (!(state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock)) return state;
        try {
            var joined = dev.modding.legacyconnector.core.LegacyChestJoin.join(p, state, this::mcc$readForPairing,
                    at -> !outsideRegion(at) && dev.modding.legacyconnector.core.LegacyFrontFacing.solidAt(lvl(), at));
            if (joined == null) return state;
            mcc$writePartner(joined, flags);
            return joined.self();
        } catch (RuntimeException e) {
            return state;
        }
    }

    /** A legacy metadata write (a chest turned) must not split a pair: the halves turn together or stay. */
    private BlockState mcc$keepChestPair(BlockPos p, BlockState current, BlockState next, int flags) {
        if (!(current.getBlock() instanceof net.minecraft.world.level.block.ChestBlock) || next.getBlock() != current.getBlock()
                || !current.hasProperty(net.minecraft.world.level.block.ChestBlock.TYPE)
                || current.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) == net.minecraft.world.level.block.state.properties.ChestType.SINGLE) {
            return next;
        }
        try {
            var joined = dev.modding.legacyconnector.core.LegacyChestJoin.reorient(p, current,
                    next.getValue(net.minecraft.world.level.block.ChestBlock.FACING), this::mcc$readForPairing);
            if (joined == null) return next;
            if (joined.partner() != mcc$readForPairing(joined.partnerPos())) mcc$writePartner(joined, flags);
            return joined.self();
        } catch (RuntimeException e) {
            return next;
        }
    }

    private BlockState mcc$readForPairing(BlockPos q) {
        return outsideRegion(q) ? null : lvl().getBlockState(q);
    }

    private void mcc$writePartner(dev.modding.legacyconnector.core.LegacyChestJoin.Joined joined, int flags) {
        int partnerFlags = (flags & ~net.minecraft.world.level.block.Block.UPDATE_NEIGHBORS) | net.minecraft.world.level.block.Block.UPDATE_CLIENTS
                | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;
        lvl().setBlock(joined.partnerPos(), joined.partner(), partnerFlags);
    }

    /**
     * A modern door keeps facing, open, hinge and powered in both halves; a 1.7.10 door kept facing and open in the lower half's
     * metadata and hinge and powered in the upper's (BlockDoor read the pair together). Legacy code writes the halves one at a
     * time (structures, ItemDoor.placeDoorBlock, mods' own doors), and a generation region runs no shape updates, so each half
     * would keep the defaults of what its metadata did not say (an upper half facing east, a lower half hinged left). When the
     * other half is already there, both are put together: facing and open from the lower half, hinge and powered from the upper.
     */
    private BlockState mcc$pairDoorHalves(BlockPos p, BlockState state) {
        if (state.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock) return mcc$pairDoublePlant(p, state);
        if (!(state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock)) return state;
        try {
            var halfProp = net.minecraft.world.level.block.DoorBlock.HALF;
            boolean upper = state.getValue(halfProp) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER;
            BlockPos otherPos = upper ? p.below() : p.above();
            if (outsideRegion(otherPos)) return state;
            BlockState other = lvl().getBlockState(otherPos);
            if (other.getBlock() != state.getBlock() || other.getValue(halfProp) == state.getValue(halfProp)) return state;
            BlockState lower = upper ? other : state;
            BlockState top = upper ? state : other;
            BlockState pairedLower = lower.setValue(net.minecraft.world.level.block.DoorBlock.HINGE, top.getValue(net.minecraft.world.level.block.DoorBlock.HINGE))
                    .setValue(net.minecraft.world.level.block.DoorBlock.POWERED, top.getValue(net.minecraft.world.level.block.DoorBlock.POWERED));
            BlockState pairedUpper = pairedLower.setValue(halfProp, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
            BlockState otherPaired = upper ? pairedLower : pairedUpper;
            // the partner first, without shape updates (they would copy the half not written yet)
            if (otherPaired != other) lvl().setBlock(otherPos, otherPaired, net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
            return upper ? pairedUpper : pairedLower;
        } catch (RuntimeException e) {
            return state;
        }
    }

    /**
     * The two halves of a double plant (sunflower, lilac, rose bush, peony, tall grass, large fern) are one modern block. In 1.7.10 only the
     * lower half held the type (meta 0-5) and the upper half (meta 8) took it from the block below, so a legacy upper half alone became
     * some default plant: lilac flowers on a rose bush, a sunflower head on tall grass. The upper half takes the lower half's plant; a lower
     * half written under an upper half of another plant turns that upper half into its own.
     */
    private BlockState mcc$pairDoublePlant(BlockPos p, BlockState state) {
        try {
            var halfProp = net.minecraft.world.level.block.DoublePlantBlock.HALF;
            if (!state.hasProperty(halfProp)) return state;
            boolean upper = state.getValue(halfProp) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER;
            BlockPos otherPos = upper ? p.below() : p.above();
            if (outsideRegion(otherPos)) return state;
            BlockState other = lvl().getBlockState(otherPos);
            if (!(other.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock) || !other.hasProperty(halfProp)
                    || other.getValue(halfProp) == state.getValue(halfProp) || other.getBlock() == state.getBlock()) {
                return state;
            }
            if (upper) {
                // the plant below decides, as in 1.7.10
                return other.getBlock().defaultBlockState().setValue(halfProp, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
            }
            // the partner first, without shape updates (they would remove the half that does not match yet)
            lvl().setBlock(otherPos, state.getBlock().defaultBlockState().setValue(halfProp, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER),
                    net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
            return state;
        } catch (RuntimeException e) {
            return state;
        }
    }

    /**
     * While a chunk is generated the game only records a stub for a placed block entity (it is created when the chunk is finished),
     * but legacy generators fetch the tile entity right after placing the block to fill it (chest loot, spawner mob).
     */
    private static void ensureGeneratedBlockEntity(net.minecraft.server.level.WorldGenRegion region, BlockPos p, BlockState state) {
        if (!state.hasBlockEntity() || !(state.getBlock() instanceof net.minecraft.world.level.block.EntityBlock entityBlock)) return;
        var chunk = region.getChunk(p);
        if (chunk.getBlockEntity(p) != null) return;
        var be = entityBlock.newBlockEntity(p, state);
        if (be != null) chunk.setBlockEntity(be);
    }

    /**
     * Glass panes, iron bars, fences, walls and stairs keep their connections in the modern block state; 1.7.10 worked
     * them out while drawing, so legacy code (structure generators) only places the block and it would stand alone.
     * Doors are left out: their shape update removes a half placed before its partner.
     */
    private static boolean connectsToNeighbours(BlockState state) {
        var b = state.getBlock();
        return b instanceof net.minecraft.world.level.block.CrossCollisionBlock || b instanceof net.minecraft.world.level.block.WallBlock
                || b instanceof net.minecraft.world.level.block.StairBlock;
    }

    public boolean setBlock(int x, int y, int z, Block block) {
        return setBlock(x, y, z, block, 0, 3);
    }

    public boolean setBlockMetadataWithNotify(int x, int y, int z, int meta, int flags) {
        flags = mcc$flags(flags);
        BlockPos p = pos(x, y, z);
        if (outsideRegion(p)) {
            dev.modding.legacyconnector.core.worldgen.GenAudit.write(dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.DEFERRED);
            deferOutsideRegion(p, null, meta);
            return false;
        }
        if (mcc$waitsInRegion(p)) {
            return dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.metaInReach(((net.minecraft.server.level.WorldGenRegion) lvl()).getLevel(), p, meta);
        }
        BlockState current = lvl().getBlockState(p);
        // a metadata change (a stair turned, a trapdoor opened) keeps the water of a waterlogged block
        BlockState next = BlockBridge.withMeta(current, meta);
        next = mcc$keepChestPair(p, current, next, flags);
        next = dev.modding.legacyconnector.v1_7_10.adapter.LegacyWaterlogging.inWater(mcc$pairDoorHalves(p, next), lvl(), p);
        if (next == current) return false;
        if (!dev.modding.legacyconnector.core.worldgen.InPlaceStructureGuard.allowWrite(lvl(), p, next)) return false;
        boolean changed = lvl().setBlock(p, next, flags);
        if (changed) dev.modding.legacyconnector.core.ClickAim.wrote(lvl(), p, flags);
        return changed;
    }

    public boolean setBlockToAir(int x, int y, int z) {
        // 1.7.10's setBlockToAir was setBlock: a mod's own world without a modern level overrides that one (StructureLib's)
        if (lvl() == null) return setBlock(x, y, z, legacyconnector.v1_7_10.net.minecraft.init.Blocks.air, 0, 3);
        if (outsideRegion(pos(x, y, z))) {
            dev.modding.legacyconnector.core.worldgen.GenAudit.write(dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.DROPPED_OUTSIDE_REGION);
            return false;
        }
        if (!dev.modding.legacyconnector.core.worldgen.InPlaceStructureGuard.allowWrite(lvl(), pos(x, y, z), Blocks.AIR.defaultBlockState())) return false;
        mcc$replacesWaiting(lvl(), pos(x, y, z));
        TileEntityBridge.beforeBlockChange(this, pos(x, y, z));
        return lvl().setBlock(pos(x, y, z), Blocks.AIR.defaultBlockState(), mcc$flags(3));
    }

    /** {@code func_147480_a}: break a block, optionally dropping its items. */
    public boolean breakBlock(int x, int y, int z, boolean drop) {
        if (outsideRegion(pos(x, y, z))) return false;
        mcc$replacesWaiting(lvl(), pos(x, y, z));
        TileEntityBridge.beforeBlockChange(this, pos(x, y, z));
        return lvl().destroyBlock(pos(x, y, z), drop);
    }

    @Override
    public boolean isAirBlock(int x, int y, int z) {
        if (mcc$aboveLegacyTop(y)) return true;
        if (mcc$aboveDeepLayer(y)) return false;
        int under = mcc$underWorld(y);
        if (under != 0) return under == 2;
        LevelAccessor access = lvl();
        BlockState far = mcc$farGenState(access, x, y, z);
        // a chunk that is not ready is air, as for getBlock: the level would generate it on the server thread and wait (a world-tick
        // generator's cluster reaching past the generated chunks stood the server still for seconds each time a player moved)
        if (far == null && unloaded(access, x, z)) return true;
        BlockState offThread = far != null ? far : mcc$offThreadState(access, x, y, z);
        BlockState state = offThread != null ? offThread : access.getBlockState(pos(x, y, z));
        return state.isAir() && !mcc$bedrockFloor(x, y, z, state);
    }

    public boolean blockExists(int x, int y, int z) {
        return mcc$hasChunkAt(pos(x, y, z));
    }

    public boolean checkChunksExist(int x1, int y1, int z1, int x2, int y2, int z2) {
        var level = lvl();
        if (level instanceof net.minecraft.server.level.WorldGenRegion region) {
            // The outer protochunks are read-ahead, not populated neighbours. GregTech claims a whole
            // 3x3 vein once this check passes; claiming it from the fringe defers most of its writes.
            var center = region.getCenter();
            return Math.abs((x1 >> 4) - center.x) <= 1 && Math.abs((x2 >> 4) - center.x) <= 1
                    && Math.abs((z1 >> 4) - center.z) <= 1 && Math.abs((z2 >> 4) - center.z) <= 1
                    && region.hasChunksAt(x1, z1, x2, z2);
        }
        if (level instanceof ServerLevel sl) {
            for (int cx = Math.min(x1, x2) >> 4; cx <= Math.max(x1, x2) >> 4; cx++) {
                for (int cz = Math.min(z1, z2) >> 4; cz <= Math.max(z1, z2) >> 4; cz++) if (!mcc$chunkReady(sl, cx, cz)) return false;
            }
            return true;
        }
        return level.hasChunksAt(x1, z1, x2, z2);
    }

    public boolean doChunksNearChunkExist(int x, int y, int z, int range) {
        return checkChunksExist(x - range, y - range, z - range, x + range, y + range, z + range);
    }

    public boolean isBlockNormalCubeDefault(int x, int y, int z, boolean def) {
        int under = mcc$underWorld(y);
        if (under != 0) return under == 1;
        BlockPos p = pos(x, y, z);
        if (!mcc$hasChunkAt(p)) return def;
        return lvl().getBlockState(p).isRedstoneConductor(lvl(), p);
    }

    public boolean isBlockFullCube(int x, int y, int z) {
        int under = mcc$underWorld(y);
        if (under != 0) return under == 1;
        BlockPos p = pos(x, y, z);
        if (!mcc$hasChunkAt(p)) return false; // as the other solidity checks: an unready chunk is not loaded and waited for
        return lvl().getBlockState(p).isCollisionShapeFullBlock(lvl(), p);
    }

    @Override
    public boolean isSideSolid(int x, int y, int z, ForgeDirection side, boolean defaultValue) {
        int under = mcc$underWorld(y);
        if (under != 0) return under == 1;
        BlockPos p = pos(x, y, z);
        if (!mcc$hasChunkAt(p)) return defaultValue;
        Direction d = side.mcc$modern();
        return d != null && lvl().getBlockState(p).isFaceSturdy(lvl(), p, d);
    }

    public boolean isSideSolid(int x, int y, int z, ForgeDirection side) {
        return isSideSolid(x, y, z, side, false);
    }

    public static boolean doesBlockHaveSolidTopSurface(IBlockAccess world, int x, int y, int z) {
        return world.isSideSolid(x, y, z, ForgeDirection.UP, false);
    }

    public Block getTopBlock(int x, int z) {
        // a column without a block has no top block (below it the running world answers its emulated bedrock floor)
        if (modernSurface(x, z, Heightmap.Types.MOTION_BLOCKING) <= lvl().getMinBuildHeight()) return legacyconnector.v1_7_10.net.minecraft.init.Blocks.air;
        int y = getHeightValue(x, z);
        return getBlock(x, y - 1, z);
    }

    /**
     * Height of the first block that stops motion or holds fluid, scanning down the column. While a chunk is being
     * generated only the generation heightmaps exist (MOTION_BLOCKING reads as unprimed there), so decoration and
     * structure code that asks for the surface must be answered from the blocks themselves.
     */
    private int surface(int x, int z, Heightmap.Types type) {
        int modern = modernSurface(x, z, type);
        // the deep layer is buried: its top is y=0 (see mcc$aboveDeepLayer)
        if (inDeepPass()) modern = Math.min(modern, deepCross());
        return legacyY(modern);
    }

    private int modernSurface(int x, int z, Heightmap.Types type) {
        LevelAccessor level = lvl();
        if (level instanceof net.minecraft.server.level.WorldGenRegion region) {
            if (!dev.modding.legacyconnector.core.worldgen.RegionChunks.readable(region, x >> 4, z >> 4)) return region.getSeaLevel();
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            boolean floor = type == Heightmap.Types.OCEAN_FLOOR;
            boolean noLeaves = floor || type == Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;
            for (int y = region.getMaxBuildHeight() - 1; y >= region.getMinBuildHeight(); y--) {
                var state = region.getBlockState(p.set(x, y, z));
                if (state.isAir()) continue;
                if (noLeaves && state.is(net.minecraft.tags.BlockTags.LEAVES)) continue;
                if (state.blocksMotion() || !floor && !state.getFluidState().isEmpty()) return y + 1;
            }
            return region.getMinBuildHeight();
        }
        // a server chunk that is not ready: its height is read without waiting for it (sea level), as for blocks (unloaded()), except inside
        // one explicit action (MCC_LOAD_ON_READ: a teleporter, a command, a player's packet), where 1.7.10 loaded the chunk and the player
        // needs the real ground. The modern level answers the bottom of the world for a chunk it has not loaded, so load it first.
        if (level instanceof ServerLevel sl && !mcc$chunkReady(sl, x >> 4, z >> 4)) {
            if (!mcc$mayLoadChunks(sl) || !dev.modding.legacyconnector.core.worldgen.LegacySearches.mayLoad(sl, x >> 4, z >> 4)) return sl.getSeaLevel();
            sl.getChunk(x >> 4, z >> 4);
        }
        if (type == Heightmap.Types.OCEAN_FLOOR) {
            // down from the top of the column (a client level keeps no ocean floor heightmap): the first block that blocks movement and is no leaves
            int min = level.getMinBuildHeight();
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1; y >= min; y--) {
                var state = level.getBlockState(p.set(x, y, z));
                if (state.blocksMotion() && !state.is(net.minecraft.tags.BlockTags.LEAVES)) return y + 1;
            }
            return min;
        }
        return level.getHeight(type, x, z);
    }

    public int getHeightValue(int x, int z) {
        return surface(x, z, Heightmap.Types.MOTION_BLOCKING);
    }

    public int getTopSolidOrLiquidBlock(int x, int z) {
        // 1.7.10 went down to the first block that blocks movement and is no leaves or foliage: despite the name, through water and lava, so
        // under the sea the answer is one above the sea floor (sea-floor features and the vanilla sand, clay and gravel patches go there)
        return mcc$topOrNone(x, z, Heightmap.Types.OCEAN_FLOOR);
    }

    /** {@link #surface}, or 1.7.10's -1 for a column without such a block (the End's void); its height map said 0 there, as getHeightValue does. */
    private int mcc$topOrNone(int x, int z, Heightmap.Types type) {
        int modern = modernSurface(x, z, type);
        if (modern <= lvl().getMinBuildHeight()) return dev.modding.legacyconnector.core.worldgen.WorldFloor.NO_BLOCK;
        return legacyY(inDeepPass() ? Math.min(modern, deepCross()) : modern);
    }

    public int getPrecipitationHeight(int x, int z) {
        if (dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesGen.PRECIPITATION_STOP.listed() && !inDeepPass()) {
            int hooked = mcc$precipitationHeightHooked(x, z);
            if (hooked != Integer.MIN_VALUE) return hooked;
        }
        return mcc$topOrNone(x, z, Heightmap.Types.MOTION_BLOCKING);
    }

    /**
     * 1.7.10's Chunk.getPrecipitationHeight with its coremod place (CoremodSitesGen.PRECIPITATION_STOP): down the column from the top
     * block, the first block the hook says stops rain and snow; the top is one above it. {@code Integer.MIN_VALUE} when no hook is
     * callable or the chunk is not ready (the plain surface answers then).
     */
    private int mcc$precipitationHeightHooked(int x, int z) {
        if (!dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesGen.PRECIPITATION_STOP.active()) return Integer.MIN_VALUE;
        LevelAccessor level = lvl();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, 0, z);
        if (!mcc$hasChunkAt(p)) return Integer.MIN_VALUE;
        legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk chunk = mcc$chunkOrNull(x >> 4, z >> 4);
        if (chunk == null) return Integer.MIN_VALUE;
        int min = level.getMinBuildHeight();
        // the top non-air block: generation regions have no primed WORLD_SURFACE heightmap, so they scan from the top of the world
        int start = level instanceof net.minecraft.server.level.WorldGenRegion ? level.getMaxBuildHeight() - 1
                : level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        for (int y = start; y >= min; y--) {
            var state = level.getBlockState(p.setY(y));
            if (state.isAir()) continue; // air neither blocks movement nor is liquid: 1.7.10's loop passed it by
            boolean stops = state.blocksMotion() || !state.getFluidState().isEmpty();
            Block block = dev.modding.legacyconnector.v1_7_10.bridge.BlockBridge.legacyBlock(state);
            if (block != null) stops = dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesGen.precipitationStops(chunk, block, x & 15, legacyY(y), z & 15, stops);
            if (stops) return legacyY(y + 1);
        }
        return dev.modding.legacyconnector.core.worldgen.WorldFloor.NO_BLOCK;
    }

    public boolean canBlockSeeTheSky(int x, int y, int z) {
        if (inDeepPass() && !shiftedPass()) return false; // the deep layer is buried (see mcc$aboveDeepLayer)
        BlockPos p = pos(x, y, z);
        boolean sky;
        // a chunk being generated has no light yet (the modern engine lights it after the features) and canSeeSky reads the sky light:
        // the heightmap answers, as the legacy height map did (#326: flowers of legacy decorators never generated)
        if (lvl() instanceof net.minecraft.server.level.WorldGenRegion) sky = p.getY() >= lvl().getHeight(Heightmap.Types.MOTION_BLOCKING, p.getX(), p.getZ());
        else sky = lvl().canSeeSky(p);
        // 1.7.10 asked the chunk (Chunk.canBlockSeeTheSky), a coremod place: the hook answers, its default being this answer
        if (dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesGen.CAN_SEE_SKY.listed()) {
            sky = dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesGen.canSeeSky(this, mcc$chunkOrNull(x >> 4, z >> 4), x, y, z, sky);
        }
        return sky;
    }

    /** Brightness 0..1 (light level scaled by the dimension's ambient light curve). */
    public float getLightBrightness(int x, int y, int z) {
        return lvl().getLightLevelDependentMagicValue(pos(x, y, z));
    }

    public int getBlockLightValue(int x, int y, int z) {
        return lvl().getMaxLocalRawBrightness(pos(x, y, z));
    }

    public int getSavedLightValue(EnumSkyBlock type, int x, int y, int z) {
        return lvl().getBrightness(type == EnumSkyBlock.Sky ? net.minecraft.world.level.LightLayer.SKY : net.minecraft.world.level.LightLayer.BLOCK, pos(x, y, z));
    }

    /** Re-checks the light at a block: mods call it when a tile entity changes the light its block gives. */
    public boolean updateAllLightTypes(int x, int y, int z) {
        return updateLightByType(EnumSkyBlock.Block, x, y, z);
    }

    public legacyconnector.v1_7_10.net.minecraft.world.storage.ISaveHandler getSaveHandler() {
        Level level = mcc$fullLevel();
        net.minecraft.server.MinecraftServer server = level instanceof ServerLevel s ? s.getServer() : null;
        // a client world in single player (1.2.5-1.6.4 mods read Minecraft.theWorld.saveHandler to find the save folder): the integrated server's
        if (server == null && level != null && level.isClientSide() && net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) server = ClientServers.integrated();
        java.io.File dir = server != null ? server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toFile() : new java.io.File(".");
        // the root path is "world/.": the folder's name is the normalised path's (CosmeticArmor saved its players in "saves/.")
        return new legacyconnector.v1_7_10.net.minecraft.world.storage.SaveHandler(dir, dir.toPath().toAbsolutePath().normalize().toFile().getName());
    }

    /** Client-only lookup in its own class: a dedicated server must never load the client classes. */
    private static final class ClientServers {
        static net.minecraft.server.MinecraftServer integrated() {
            var server = net.minecraft.client.Minecraft.getInstance().getSingleplayerServer();
            // the client lets go of the server before it stops, and that is when mods save
            return server != null ? server : net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        }
    }

    /** The {@code saveHandler} field of 1.2.5 to 1.7.10's World (a phantom, see {@link #saveHandler}). */
    public static legacyconnector.v1_7_10.net.minecraft.world.storage.ISaveHandler mcc$get$saveHandler(World w) {
        return w.getSaveHandler();
    }

    /** Whether the player may break blocks here; the provider decides (by default {@link #canMineBlockBody}: spawn protection). */
    public boolean canMineBlock(EntityPlayer player, int x, int y, int z) {
        return mcc$get$provider(this).canMineBlock(player, x, y, z);
    }

    public float getWeightedThunderStrength(float partialTicks) {
        Level level = mcc$liveLevel();
        return level == null ? 0.0F : level.getThunderLevel(partialTicks);
    }

    /**
     * The light at a block without the night's darkening (legacy {@code Chunk.getBlockLightValue(x, y, z, 0)}): 1.6.4 plants test it
     * ({@code >= 8}), so the darkened value made them drop under any roof at night (#326). In a chunk being generated, which has no light
     * yet, open sky counts as full light (leaves let it through, as legacy's sky map did).
     */
    public int getFullBlockLightValue(int x, int y, int z) {
        BlockPos p = pos(x, y, z);
        int raw = lvl().getRawBrightness(p, 0);
        if (raw < 15 && lvl() instanceof net.minecraft.server.level.WorldGenRegion
                && p.getY() >= lvl().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ())) return 15;
        return raw;
    }

    @Override
    public int getLightBrightnessForSkyBlocks(int x, int y, int z, int min) {
        BlockPos p = pos(x, y, z);
        var level = lvl();
        int sky = mcc$skyLightAt(y, level.getMaxBuildHeight(), level.dimensionType().hasSkyLight(),
                level.getBrightness(net.minecraft.world.level.LightLayer.SKY, p));
        int block = Math.max(min, level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, p));
        return sky << 20 | block << 4;
    }

    static int mcc$skyLightAt(int y, int maxBuildHeight, boolean hasSkyLight, int sampled) {
        return y >= maxBuildHeight && hasSkyLight ? 15 : sampled;
    }

    /**
     * The world's height for legacy code: the modern level's top (320 in the overworld, 256 in the nether, end and mod dimensions)
     * where players act, so checks like RotaryCraft's {@code y < world.provider.getHeight() - 1} allow the whole build range.
     * Generation views keep 1.7.10's 256: generators pick heights with {@code nextInt(world.getHeight())}.
     */
    @Override
    public int getHeight() {
        return mcc$buildTop();
    }

    /**
     * The lowest y blocks can be at: the modern level's bottom (-64 in the overworld), 0 in generation views (legacy generators
     * see 0..255; the deep pass shifts the world so that 0 is the modern bottom) and in levels that start at 0. The loader turns
     * 1.7.10's hard-coded {@code y < 0} checks on a method's y parameter into a call here (BuildHeightRewriter, BuildHeight).
     */
    public int mcc$buildBottom() {
        LevelAccessor level = lvl();
        return level == null || mcc$legacyRange(level) ? 0 : level.getMinBuildHeight();
    }

    /** One above the highest y blocks can be at (see {@link #mcc$buildBottom}); 256 in generation views. */
    public int mcc$buildTop() {
        LevelAccessor level = lvl();
        if (level != null && shiftedPass()) return legacyTop();
        return level == null || mcc$legacyRange(level) ? 256 : level.getMaxBuildHeight();
    }

    private static boolean mcc$legacyRange(LevelAccessor level) {
        return inDeepPass() || !(level instanceof Level);
    }

    /**
     * The usable build height: 128 under a ceiling (the Nether) and otherwise the world's height, which the provider cannot know
     * (it answers 256): a modern overworld builds to 320, and mods cap their growth and spawning scans with this value.
     * In a generation pass and in dimensions that are 256 high {@link #getHeight()} is 256 as well.
     */
    public int getActualHeight() {
        int provided = mcc$get$provider(this).getActualHeight();
        return provided >= 256 && !mcc$get$provider(this).hasNoSky ? getHeight() : provided;
    }

    @Override
    public boolean extendedLevelsInChunkCache() {
        return false;
    }

    // ------------------------------------------------------------------ updates and redstone

    public void markBlockForUpdate(int x, int y, int z) {
        Level level = mcc$liveLevel();
        if (level == null) return;
        // Client: the same block state is no change to the renderer, so a tile entity whose client copy changed (a conduit's
        // connections arriving over the mod's own channel) must dirty the sections itself.
        if (level.isClientSide()) {
            legacyconnector.v1_7_10.net.minecraft.client.renderer.RenderGlobal.mcc$dirty(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1);
            // a renderer that works out its connections while a chunk is meshed (Applied Energistics' cables) marks from the meshing thread:
            // the render thread rebuilds the sections (queued above), and the level's own update notice is for that thread only
            if (!net.minecraft.client.Minecraft.getInstance().isSameThread()) return;
        }
        // Generation workers (lighting passes of mod chunk providers) must not read the live level: that waits for the
        // main thread, which may be waiting for the chunk being generated. Nothing is sent to clients for them yet anyway.
        if (level instanceof net.minecraft.server.level.ServerLevel sl && !sl.getServer().isSameThread()) return;
        // Nor a chunk that is not loaded: no client sees it, and reading it waits for a load that never finishes when the
        // chunk is the one unloading (Thaumcraft's vis relays mark their neighbours from invalidate(): the shutdown save hung)
        if (level instanceof net.minecraft.server.level.ServerLevel sl && !mcc$chunkReady(sl, x >> 4, z >> 4)) return;
        BlockPos p = pos(x, y, z);
        // 1.7.10 ignored positions outside the world; modern chunk holders throw (a tritium lamp marked one below the floor)
        if (level.isOutsideBuildHeight(p)) return;
        BlockState s = level.getBlockState(p);
        level.sendBlockUpdated(p, s, s, 3);
        // an unchanged state brings no light check to the client, where 1.7.10 re-checked the light of every updated block
        if (!level.isClientSide() && s.getBlock() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter adapter
                && adapter.dynamicLight()) dev.modding.legacyconnector.core.network.LightRecheck.check(level, p);
    }

    public void markBlockForRenderUpdate(int x, int y, int z) {
        markBlockForUpdate(x, y, z);
    }

    public void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {
        if (isRemote) legacyconnector.v1_7_10.net.minecraft.client.renderer.RenderGlobal.mcc$dirty(x1 - 1, y1 - 1, z1 - 1, x2 + 1, y2 + 1, z2 + 1);
    }

    /** 1.4.7: marks the block's section for a render update, even when the world is not updating its blocks. */
    public void markBlockForRenderUpdate2(int x, int y, int z) {
        markBlockRangeForRenderUpdate(x, y, z, x, y, z);
    }

    /** 1.4.7: the tile entity changed, so the chunk holding it is saved (the name 1.5 gave to {@link #markTileEntityChunkModified}). */
    public void updateTileEntityChunkAndDoNothing(int x, int y, int z, TileEntity te) {
        markTileEntityChunkModified(x, y, z, te);
    }

    /** Up to 1.4.7: while a mod has this set (a portal built block by block), block changes and notifications do not reach the neighbours. */
    public boolean editingBlocks;

    public void markTileEntityChunkModified(int x, int y, int z, TileEntity te) {
        Level level = mcc$liveLevel();
        if (level != null) dev.modding.legacyconnector.core.ChunkSaveMarks.markIfLoaded(level, pos(x, y, z)); // 1.7.10: loaded chunks only, never waits
    }

    public void notifyBlocksOfNeighborChange(int x, int y, int z, Block block) {
        if (lvl() != null) lvl().blockUpdated(pos(x, y, z), BlockBridge.modernBlock(block));
    }

    public void notifyBlocksOfNeighborChange(int x, int y, int z, Block block, int skipSide) {
        if (editingBlocks) return;
        Level level = mcc$liveLevel();
        if (level == null) return;
        Direction skip = skipSide >= 0 && skipSide < 6 ? Direction.from3DDataValue(skipSide) : null;
        level.updateNeighborsAtExceptFromFacing(pos(x, y, z), BlockBridge.modernBlock(block), skip);
    }

    public void notifyBlockOfNeighborChange(int x, int y, int z, Block block) {
        if (editingBlocks) return;
        Level level = mcc$liveLevel();
        if (level != null) level.neighborChanged(pos(x, y, z), BlockBridge.modernBlock(block), pos(x, y, z));
    }

    public void notifyBlockChange(int x, int y, int z, Block block) {
        notifyBlocksOfNeighborChange(x, y, z, block);
    }

    public void func_147453_f(int x, int y, int z, Block block) {
        Level level = mcc$liveLevel();
        if (level != null) level.updateNeighbourForOutputSignal(pos(x, y, z), BlockBridge.modernBlock(block));
    }

    public void scheduleBlockUpdate(int x, int y, int z, Block block, int delay) {
        if (lvl() == null) return;
        var modern = BlockBridge.modernBlock(block);
        lvl().scheduleTick(pos(x, y, z), modern, delay);
        // A vanilla plant's growth is its random tick now, which a scheduled tick does not run: legacy code scheduling one to
        // grow it (Thaumcraft's Lamp of Growth) gets the 1.7.10 updateTick when the delay is up.
        if (block != null && block.mcc$vanilla != null && modern.defaultBlockState().isRandomlyTicking()
                && mcc$liveLevel() instanceof net.minecraft.server.level.ServerLevel level) {
            var server = level.getServer();
            server.tell(new net.minecraft.server.TickTask(server.getTickCount() + Math.max(1, delay),
                    () -> block.updateTick(this, x, y, z, rand)));
        }
    }

    public void scheduleBlockUpdateWithPriority(int x, int y, int z, Block block, int delay, int priority) {
        scheduleBlockUpdate(x, y, z, block, delay);
    }

    public void func_147454_a(int x, int y, int z, Block block, int delay, int priority) {
        scheduleBlockUpdate(x, y, z, block, delay);
    }

    public boolean isBlockTickScheduledThisTick(int x, int y, int z, Block block) {
        return lvl().getBlockTicks().willTickThisTick(pos(x, y, z), BlockBridge.modernBlock(block));
    }

    public void addBlockEvent(int x, int y, int z, Block block, int id, int param) {
        Level level = mcc$liveLevel();
        if (level != null) level.blockEvent(pos(x, y, z), BlockBridge.modernBlock(block), id, param);
    }

    public boolean isBlockIndirectlyGettingPowered(int x, int y, int z) {
        SignalGetter s = lvl(); return s != null && s.hasNeighborSignal(pos(x, y, z));
    }

    public int getStrongestIndirectPower(int x, int y, int z) {
        SignalGetter s = lvl(); return s != null ? s.getBestNeighborSignal(pos(x, y, z)) : 0;
    }

    public boolean getIndirectPowerOutput(int x, int y, int z, int side) {
        return getIndirectPowerLevelTo(x, y, z, side) > 0;
    }

    public int getIndirectPowerLevelTo(int x, int y, int z, int side) {
        SignalGetter s = lvl(); return s != null ? s.getSignal(pos(x, y, z), Direction.from3DDataValue(side)) : 0;
    }

    public int getBlockPowerInput(int x, int y, int z) {
        SignalGetter s = lvl(); return s != null ? s.getDirectSignalTo(pos(x, y, z)) : 0;
    }

    @Override
    public net.minecraft.world.level.block.state.BlockState mcc$modernState(int x, int y, int z) {
        BlockPos p = pos(x, y, z);
        return mcc$hasChunkAt(p) ? lvl().getBlockState(p) : null;
    }

    @Override
    public net.minecraft.world.level.BlockGetter mcc$blockGetter() {
        return lvl();
    }

    @Override
    public int mcc$weakSignal(int x, int y, int z, int side) {
        BlockPos p = pos(x, y, z);
        if (!mcc$hasChunkAt(p)) return 0;
        return lvl().getBlockState(p).getSignal(lvl(), p, Direction.from3DDataValue(side));
    }

    @Override
    public int isBlockProvidingPowerTo(int x, int y, int z, int side) {
        BlockPos p = pos(x, y, z);
        if (!mcc$hasChunkAt(p)) return 0;
        return lvl().getBlockState(p).getDirectSignal(lvl(), p, Direction.from3DDataValue(side));
    }

    // ------------------------------------------------------------------ tile entities

    /** Every loaded tile entity inside the box (inclusive corners). */
    public List func_147486_a(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        List out = new java.util.ArrayList();
        for (Object o : mcc$get$loadedTileEntityList(this)) {
            TileEntity te = (TileEntity) o;
            if (te.xCoord >= minX && te.xCoord <= maxX && te.yCoord >= minY && te.yCoord <= maxY && te.zCoord >= minZ && te.zCoord <= maxZ) out.add(te);
        }
        return out;
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        if (outsideRegion(pos(x, y, z))) return inDeepPass() ? mcc$deepStandIn(pos(x, y, z)) : deferredTile(pos(x, y, z));
        if (mcc$waitsInRegion(pos(x, y, z))) return deferredTile(pos(x, y, z));
        TileEntity te = TileEntityBridge.legacyAt(this, pos(x, y, z));
        return te == null && DEEP_REFUSED.get() != null ? mcc$deepStandIn(pos(x, y, z)) : te;
    }

    /**
     * A populator that placed a block past its generation region (deferred, see {@link #deferOutsideRegion}) and then asks for its tile
     * entity (ChromatiCraft's structure controller, chests filled with loot) gets a stand-in made by the block; when the block is placed,
     * the stand-in becomes the real block entity's legacy tile entity, so what the populator stored in it is not lost.
     */
    private TileEntity deferredTile(BlockPos p) {
        if (!(lvl() instanceof net.minecraft.server.level.WorldGenRegion r) || shiftedPass()) return null; // see deferOutsideRegion
        ServerLevel level = r.getLevel();
        Object tile = dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.tile(level, p, modernState -> {
            try {
                Block block = BlockBridge.legacyBlock(modernState);
                int meta = BlockBridge.legacyMeta(modernState);
                if (block == null || !block.hasTileEntity(meta)) return null;
                TileEntity te = block.createTileEntity(this, meta);
                // a vanilla block whose shim has no factory of its own (chests, dispensers, hoppers): the view of a detached modern
                // block entity holds what the populator puts in until the block is placed, else far chests came out empty (#124)
                if (te == null && modernState.getBlock() instanceof net.minecraft.world.level.block.EntityBlock provider) {
                    var detached = provider.newBlockEntity(p.immutable(), modernState);
                    if (detached != null && !(detached instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockEntity)) {
                        te = TileEntityBridge.viewOf(detached);
                    }
                }
                if (te != null) {
                    te.worldObj = this;
                    te.xCoord = p.getX();
                    te.yCoord = p.getY();
                    te.zCoord = p.getZ();
                }
                return te;
            } catch (RuntimeException | LinkageError e) {
                return null;
            }
        }, be -> {
            // the populator may have replaced the stand-in by setTileEntity: look it up again
            Object stand = dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.standIn(level, p);
            if (stand instanceof TileEntity te && be instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockEntity host) {
                // A protochunk host has no level yet. The originating generator can still be using
                // this tile, so switch to the region-aware level view without detaching it.
                te.worldObj = mcc$wrap(level);
                host.replaceLegacy(te);
            } else if (stand instanceof TileEntity te && be != null) {
                // a vanilla block entity (spawner, chest, ...) got what the populator put into the stand-in: copy it over, else
                // everything generated past the region came out empty (Roguelike Dungeons' spawners and chests, #124)
                copyStandIn(te, be);
            }
        }, modernState -> {
            // the server saves while the block waits: the same contents as a tag, the stand-in itself stays with the queue
            if (!(dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.standIn(r.getLevel(), p) instanceof TileEntity te)
                    || !(modernState.getBlock() instanceof net.minecraft.world.level.block.EntityBlock provider)) return null;
            var detached = provider.newBlockEntity(p.immutable(), modernState);
            if (detached instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockEntity) {
                var own = new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound();
                te.writeToNBT(own);
                var tag = new net.minecraft.nbt.CompoundTag();
                tag.put("legacy", own.mcc$modern());
                return tag;
            }
            if (detached == null) return null;
            copyStandIn(te, detached);
            return detached.saveWithFullMetadata();
        });
        if (!(tile instanceof TileEntity te)) return null;
        // The cached stand-in may already have been saved by the receiving protochunk.
        if (te.worldObj == null) te.worldObj = mcc$wrap(level);
        return te;
    }

    /** Copies what a populator put into a stand-in over to the game's own block entity. */
    private static void copyStandIn(TileEntity te, net.minecraft.world.level.block.entity.BlockEntity be) {
        try {
            TileEntity real = TileEntityBridge.viewOf(be);
            if (te instanceof legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntityMobSpawner s
                    && real instanceof legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntityMobSpawner rs) {
                var nbt = new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound();
                s.getSpawnerBaseLogic().writeToNBT(nbt);
                rs.getSpawnerBaseLogic().readFromNBT(nbt);
            } else if (te instanceof legacyconnector.v1_7_10.net.minecraft.inventory.IInventory a
                    && real instanceof legacyconnector.v1_7_10.net.minecraft.inventory.IInventory b && te != real) {
                int n = Math.min(a.getSizeInventory(), b.getSizeInventory());
                for (int i = 0; i < n; i++) {
                    ItemStack stack = a.getStackInSlot(i);
                    if (stack != null) b.setInventorySlotContents(i, stack);
                }
            }
        } catch (RuntimeException | LinkageError e) {
            // keep the block entity as generated
        }
    }

    public void setTileEntity(int x, int y, int z, TileEntity te) {
        boolean waits = mcc$waitsInRegion(pos(x, y, z));
        if (waits || outsideRegion(pos(x, y, z))) {
            if (waits) deferredTile(pos(x, y, z)); // the stand-in to replace
            if (te != null && lvl() instanceof net.minecraft.server.level.WorldGenRegion r) {
                // the populator hands its own tile entity to a block it deferred: that one is placed instead of the stand-in
                te.worldObj = this;
                te.xCoord = x;
                te.yCoord = y;
                te.zCoord = z;
                dev.modding.legacyconnector.v1_7_10.bridge.DeferredGenWrites.replaceStandIn(r.getLevel(), pos(x, y, z), te);
            }
            dev.modding.legacyconnector.core.worldgen.GenAudit.write(te != null ? dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.TILE_DEFERRED : dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.TILE_LOST);
            return;
        }
        // as 1.7.10's chunk did: a tile entity above or below the world is dropped without a word (generators that place
        // decorations on the top layer of a fixed-height dimension set some one block above it; each one logged a warning)
        if (lvl().isOutsideBuildHeight(pos(x, y, z))) {
            dev.modding.legacyconnector.core.worldgen.GenAudit.write(dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.TILE_LOST);
            return;
        }
        // 1.7.10's Chunk.func_150812_a gave the tile entity this world and the position first, whatever the block there: a generator that
        // makes its own tile entity when the world has none and fills it right away (a structure's door binding its key) needs its world
        if (te != null) {
            te.worldObj = this;
            te.xCoord = x;
            te.yCoord = y;
            te.zCoord = z;
        }
        TileEntityBridge.setAt(this, pos(x, y, z), te);
        if (te != null) dev.modding.legacyconnector.core.worldgen.GenAudit.write(dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.TILE_ATTACHED);
        // client: the block may be drawn from its tile (a packet handler swaps in the tile that names the texture)
        if (isRemote) markBlockRangeForRenderUpdate(x, y, z, x, y, z);
    }

    public void removeTileEntity(int x, int y, int z) {
        if (outsideRegion(pos(x, y, z))) return;
        lvl().getChunk(pos(x, y, z)).removeBlockEntity(pos(x, y, z));
    }

    // ------------------------------------------------------------------ entities

    public boolean spawnEntityInWorld(Entity entity) {
        return mcc$spawn(entity, true);
    }

    /**
     * {@code Chunk.addEntity}: the entity is in the world from here on, without the join event {@link #spawnEntityInWorld} posts. Mods call it from inside
     * that event to swap one entity for another, where a second event would run them again.
     */
    public void mcc$addWithoutEvent(Entity entity) {
        mcc$spawn(entity, false);
    }

    private boolean mcc$spawn(Entity entity, boolean event) {
        if (inDeepPass()) { // entity positions are not shifted
            dev.modding.legacyconnector.core.worldgen.GenAudit.write(dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.ENTITY_REJECTED);
            return false;
        }
        if (entity instanceof legacyconnector.v1_7_10.net.minecraft.entity.effect.EntityLightningBolt) return addWeatherEffect(entity);
        boolean spawned = EntityBridge.spawn(this, entity, event);
        dev.modding.legacyconnector.core.worldgen.GenAudit.write(spawned ? dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.ENTITY_SPAWNED : dev.modding.legacyconnector.core.worldgen.GenAudit.Outcome.ENTITY_REJECTED);
        if (spawned && mcc$entityList != null) mcc$entityList.add(entity);
        return spawned;
    }

    public void removeEntity(Entity entity) {
        // 1.7.10 only marked the entity dead (a player also left the player list): portal code removes a player, sets isDead back to false and
        // places it in the other world (Caveworld's portals do), and the entity was still there. The modern player is removed by its
        // disconnect only, so for a player this does nothing; discarding it would end the transfer with a removed player.
        if (entity.mcc$entity instanceof net.minecraft.world.entity.player.Player) return;
        entity.setDead();
    }

    public EntityPlayer getClosestPlayer(double x, double y, double z, double distance) {
        // from where the point shows in the world (a block of a ship's plot: see WorldPositions)
        var at = dev.modding.legacyconnector.core.WorldPositions.project(mcc$levelObject(), x, y, z);
        var p = lvl().getNearestPlayer(at.x, at.y, at.z, distance, false);
        return p == null ? null : (EntityPlayer) EntityBridge.wrap(p);
    }

    public EntityPlayer getClosestPlayerToEntity(Entity entity, double distance) {
        return getClosestPlayer(entity.mcc$x(), entity.mcc$y(), entity.mcc$z(), distance);
    }

    public EntityPlayer getClosestVulnerablePlayer(double x, double y, double z, double distance) {
        var at = dev.modding.legacyconnector.core.WorldPositions.project(mcc$levelObject(), x, y, z);
        var p = lvl().getNearestPlayer(at.x, at.y, at.z, distance, true);
        return p == null ? null : (EntityPlayer) EntityBridge.wrap(p);
    }

    public EntityPlayer getClosestVulnerablePlayerToEntity(Entity entity, double distance) {
        return getClosestVulnerablePlayer(entity.mcc$x(), entity.mcc$y(), entity.mcc$z(), distance);
    }

    /** The legacy biome at a column (the modern biome at its surface, as its legacy counterpart). */
    /** Reseeds {@link #rand} for a position (structures and generators use it for repeatable placement). */
    public java.util.Random setRandomSeed(int x, int z, int salt) {
        long seed = x * 341873128712L + z * 132897987541L + getSeed() + salt;
        rand.setSeed(seed);
        return rand;
    }

    private legacyconnector.v1_7_10.net.minecraft.world.biome.WorldChunkManager mcc$chunkManager;

    public legacyconnector.v1_7_10.net.minecraft.world.biome.WorldChunkManager getWorldChunkManager() {
        if (mcc$chunkManager == null) {
            // A mod dimension's provider has its own biome layers (1.7.10: provider.worldChunkMgr).
            var provided = mcc$get$provider(this).worldChunkMgr;
            mcc$chunkManager = provided != null ? provided
                    : new legacyconnector.v1_7_10.net.minecraft.world.biome.WorldChunkManager.WorldView(this);
        }
        return mcc$chunkManager;
    }

    /**
     * DragonAPI's {@code CustomBiomeDistributionWorld}: a provider that answers {@code getBiomeID(World, x, z)} itself (ChromatiCraft's
     * dimension has no chunk manager; DragonAPI patched {@code World.getBiomeGenForCoords} to ask the provider). Looked up by interface
     * name so DragonAPI is not a dependency.
     */
    private static final ClassValue<java.lang.reflect.Method> CUSTOM_BIOME_ID = new ClassValue<>() {
        @Override
        protected java.lang.reflect.Method computeValue(Class<?> type) {
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                for (Class<?> i : c.getInterfaces()) {
                    if (!i.getName().equals("Reika.DragonAPI.Interfaces.CustomBiomeDistributionWorld")) continue;
                    try {
                        return i.getMethod("getBiomeID", legacyconnector.v1_7_10.net.minecraft.world.World.class, int.class, int.class);
                    } catch (ReflectiveOperationException e) {
                        return null;
                    }
                }
            }
            return null;
        }
    };

    /**
     * The biome a provider with DragonAPI's {@code CustomBiomeDistributionWorld} answers for a block (it has no chunk manager), or null
     * when the provider is not one or fails. The mod dimension's biome source asks this too.
     */
    public static legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase mcc$customBiome(Object provider, World world, int x, int z) {
        if (provider == null) return null;
        var custom = CUSTOM_BIOME_ID.get(provider.getClass());
        if (custom == null) return null;
        try {
            return legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase.getBiome((Integer) custom.invoke(provider, world, x, z));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Whether a provider answers its biomes itself ({@link #mcc$customBiome}). */
    public static boolean mcc$hasCustomBiomes(Object provider) {
        return provider != null && CUSTOM_BIOME_ID.get(provider.getClass()) != null;
    }

    public legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase getBiomeGenForCoords(int x, int z) {
        var customProvider = mcc$get$provider(this);
        if (customProvider != null) {
            var custom = CUSTOM_BIOME_ID.get(customProvider.getClass());
            if (custom != null) {
                try {
                    var biome = legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase.getBiome((Integer) custom.invoke(customProvider, this, x, z));
                    if (biome != null) return biome;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // fall through to the generic lookup
                }
            }
        }
        // A mod dimension's biomes come from its provider's layers (not from the chunks, which may not exist yet).
        var provided = mcc$get$provider(this).worldChunkMgr;
        if (provided != null && !(provided instanceof legacyconnector.v1_7_10.net.minecraft.world.biome.WorldChunkManager.WorldView)) {
            legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase biome;
            var source = isRemote || !(mcc$fullLevel(lvl()) instanceof ServerLevel server)
                    || !(server.getChunkSource().getGenerator().getBiomeSource() instanceof dev.modding.legacyconnector.v1_7_10.dimension.LegacyBiomeSource s) ? null : s;
            if (source != null) {
                // any thread: a column the manager already answered, without the generation lock (generators ask the same columns over and over)
                biome = source.exactLegacy(x, z);
                if (biome != null) return biome;
                // the server thread then reads what generation already looked up there (at biome-cell resolution), without waiting for the
                // generation lock (a worker holds it through a whole chunk's population: the server thread stalled behind it for each mob's biome check)
                if (lvl() instanceof net.minecraft.server.level.ServerLevel sl && sl.getServer().isSameThread()) {
                    biome = source.peekLegacy(x, z);
                    if (biome != null) return biome;
                }
            }
            // the server's lookups share the generation monitor; a client world's managers must not wait for the server's workers
            Object monitor = isRemote ? provided : dev.modding.legacyconnector.v1_7_10.dimension.LegacyGeneration.monitor(provided);
            try (var turn = isRemote || !(mcc$fullLevel(lvl()) instanceof ServerLevel full) ? dev.modding.legacyconnector.core.worldgen.GenerationTurns.NONE
                    : dev.modding.legacyconnector.core.worldgen.GenerationTurns.turn(monitor, full, x >> 4, z >> 4)) { // nearest a player first
                synchronized (monitor) {
                    synchronized (provided) {
                        biome = provided.getBiomeGenAt(x, z);
                    }
                }
            }
            if (source != null) source.rememberExact(x, z, biome);
            if (biome != null) return biome;
        }
        // Outside a generation region's chunks there is no heightmap to read: sample at sea level.
        // A generation worker must not ask the real level for a chunk: that waits on the main thread, which may be
        // waiting for this very chunk (a self-test or player load that generates synchronously).
        boolean offThread = lvl() instanceof net.minecraft.server.level.ServerLevel sl && !sl.getServer().isSameThread();
        if (offThread) {
            var holder = generatorBiome(x, lvl().getSeaLevel(), z);
            var key = holder == null ? null : holder.unwrapKey().map(k -> k.location()).orElse(null);
            var legacy = dev.modding.legacyconnector.v1_7_10.bridge.LegacyEntitySpawns.legacyBiome(key);
            return legacy != null ? legacy : legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase.plains;
        }
        // a server level's chunk counts only when fully loaded now: hasChunk is also true for a chunk still being promoted,
        // and reading its height waits for it (Thaumcraft's entity-join handler asks for the biome of an entity of the chunk
        // being loaded, which hung the server)
        boolean present = lvl() instanceof net.minecraft.server.level.WorldGenRegion region
                ? region.getCenter().x == x >> 4 && region.getCenter().z == z >> 4
                : lvl() instanceof net.minecraft.server.level.ServerLevel sl
                        ? sl.getChunkSource().getChunkNow(x >> 4, z >> 4) != null
                        : lvl().hasChunk(x >> 4, z >> 4);
        // full chunks drop the _WG heightmaps: reading one logs "Unprimed heightmap" (CustomOreGen's debug wireframes, per sample)
        var heightmap = lvl() instanceof net.minecraft.server.level.WorldGenRegion
                ? net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG : net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE;
        int y = present ? lvl().getHeight(heightmap, x, z) : lvl().getSeaLevel();
        net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> holder;
        try {
            // outside a generation region, ask the generator directly: the region throws, after building a whole crash report
            // with a system report (CustomOreGen samples biomes far around each chunk: generation took an hour)
            // (inside it, the chunk's own biome: getBiome's zoom samples neighbours, which may lie outside the region)
            // (the exact 4x4x4 cell, not getBiome's fuzzy zoom: a column a mod set (Thaumcraft's taint spread) must read back as set)
            if (!(lvl() instanceof net.minecraft.server.level.WorldGenRegion)) holder = lvl().getNoiseBiome(x >> 2, y >> 2, z >> 2);
            // only the centre chunk is safe to read: hasChunk covers the whole cache, getChunk only the step's radius
            else holder = present ? lvl().getNoiseBiome(x >> 2, y >> 2, z >> 2) : generatorBiome(x, y, z);
        } catch (RuntimeException e) {
            // A generation region only holds its own chunks: ask the generator's biome source (what vanilla
            // 1.7.10's chunk manager answered for any coordinate).
            holder = generatorBiome(x, y, z);
        }
        var key = holder == null ? null : holder.unwrapKey().map(k -> k.location()).orElse(null);
        var legacy = dev.modding.legacyconnector.v1_7_10.bridge.LegacyEntitySpawns.legacyBiome(key);
        return legacy != null ? legacy : legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase.plains;
    }

    private net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> generatorBiome(int x, int y, int z) {
        try {
            // only the generator's biome source and sampler are read, no chunk
            if (mcc$levelObject() instanceof net.minecraft.server.level.ServerLevel sl) {
                // remembered per cell, as 1.7.10's BiomeCache answered repeated reads (see GeneratorBiomeCache)
                return dev.modding.legacyconnector.core.worldgen.GeneratorBiomeCache.biome(sl, x >> 2, y >> 2, z >> 2);
            }
        } catch (RuntimeException e) {
            // fall through
        }
        return null;
    }

    public legacyconnector.v1_7_10.net.minecraft.world.biome.BiomeGenBase getBiomeGenForCoordsBody(int x, int z) {
        return getBiomeGenForCoords(x, z);
    }

    public legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk getChunkFromBlockCoords(int x, int z) {
        return getChunkFromChunkCoords(x >> 4, z >> 4);
    }

    /**
     * A view of the chunk: a loaded one (or one resting at an earlier generation status). A chunk nobody has loaded is loaded or
     * generated, as 1.7.10's chunk provider did, only inside one explicit action ({@link #mcc$mayLoadChunks}: Extra Utilities'
     * teleporter scans the chunks around its destination for a portal); elsewhere it is the empty chunk, without waiting.
     */
    public legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk getChunkFromChunkCoords(int cx, int cz) {
        var chunk = mcc$chunkOrNull(cx, cz);
        // 1.7.10 never answered null here (Mystcraft's MystWorldGenerator reads isTerrainPopulated of the result): an empty chunk
        // stands in for one a generation region or another thread cannot reach
        return chunk != null ? chunk : new legacyconnector.v1_7_10.net.minecraft.world.chunk.EmptyChunk(this, cx, cz);
    }

    private record McChunkView(net.minecraft.world.level.chunk.ChunkAccess access, legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk view) {}

    /** The last chunk view handed out (one per world; a record, so threads never see half of it). */
    private volatile McChunkView mcc$lastView;

    /**
     * The legacy view of a modern chunk, the same one again for the same chunk: biome layers such as WorldEngine's (Alfheim) ask
     * {@code getChunkFromBlockCoords} once per biome lookup, and every view used to be built anew (with its 16 entity lists): a twelfth of
     * the generation workers' time on arrival in fresh Alfheim land.
     */
    private legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk mcc$view(net.minecraft.world.level.chunk.ChunkAccess access) {
        McChunkView last = mcc$lastView;
        if (last != null && last.access() == access) return last.view();
        var view = new legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk(this, access);
        mcc$lastView = new McChunkView(access, view);
        return view;
    }

    /** {@link #getChunkFromChunkCoords} for the layer's own code: null where the chunk is not available. */
    public legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk mcc$chunkOrNull(int cx, int cz) {
        if (lvl() == null) return null; // a mod's own world without a modern level behind it
        if (lvl() instanceof net.minecraft.server.level.ServerLevel sl && !sl.getServer().isSameThread()) {
            // another thread (the render thread reading the integrated server's world, as BuildCraft's RenderTank does): the level would
            // block until the busy server thread answers; 1.7.10 read the loaded chunk directly and had nothing for an unloaded one
            var loaded = dev.modding.legacyconnector.core.ReadyChunks.now(sl, cx, cz);
            return loaded == null ? new legacyconnector.v1_7_10.net.minecraft.world.chunk.EmptyChunk(this, cx, cz)
                    : mcc$view(loaded);
        }
        if (lvl() instanceof net.minecraft.server.level.ServerLevel sl) {
            // the server thread: never wait on a chunk a generation worker is still working on (LOTR's chunk-unwatch handler read a
            // chunk that was being generated and stood the server still for 40 s behind the workers)
            var holder = dev.modding.legacyconnector.core.ReadyChunks.holder(sl, cx, cz);
            if (holder != null) {
                net.minecraft.world.level.chunk.ChunkAccess now = dev.modding.legacyconnector.core.ReadyChunks.now(sl, cx, cz);
                if (now == null) now = holder.getLastAvailable(); // a border chunk resting at an earlier status, as before
                if (now != null) return mcc$view(now);
            }
            if (lvl() != mcc$liveLevel()) return null;
            var loaded = mcc$loadCold(sl, cx, cz);
            return loaded == null ? null : mcc$view(loaded);
        }
        net.minecraft.world.level.chunk.ChunkAccess access;
        try {
            access = lvl().getChunk(cx, cz, net.minecraft.world.level.chunk.ChunkStatus.EMPTY, false);
        } catch (net.minecraft.ReportedException e) {
            // a generation region asked for a chunk beyond its radius ("Exception generating new chunk"): not available, as for any unloaded chunk
            // (OreSpawn's mosquito nests write into the neighbour of a chunk at the edge of the region)
            access = null;
        }
        return access == null ? null : mcc$view(access);
    }

    /**
     * Whether a legacy read on this thread may load a chunk nobody has loaded and wait for it: only on the server thread inside one
     * explicit action ({@link #MCC_LOAD_ON_READ}: a teleporter, a command, a packet a player sent), as 1.7.10's chunk provider loaded
     * every chunk it was asked for. Everywhere else (tile entity and entity ticks, events such as LOTR's chunk-unwatch handler, which
     * stood a flying player's server still until the watchdog killed it) an unloaded chunk reads as not loaded, without waiting.
     */
    public static boolean mcc$mayLoadChunks(net.minecraft.server.level.ServerLevel level) {
        return mcc$inLoadScope() && level.getServer().isSameThread() && level.getServer().isRunning();
    }

    /** Whether this thread runs one explicit action ({@link #mcc$loadingReads}); false for every tick, event and worker. */
    public static boolean mcc$inLoadScope() {
        return MCC_LOAD_ON_READ.get() == Boolean.TRUE;
    }

    /** A chunk nobody has loaded, read on the server thread: loaded now inside one explicit action ({@link #mcc$mayLoadChunks}), else null. */
    private static net.minecraft.world.level.chunk.ChunkAccess mcc$loadCold(net.minecraft.server.level.ServerLevel sl, int cx, int cz) {
        return mcc$mayLoadChunks(sl) && dev.modding.legacyconnector.core.worldgen.LegacySearches.mayLoad(sl, cx, cz) ? sl.getChunk(cx, cz) : null;
    }

    public boolean chunkExists(int cx, int cz) {
        // a generation region only hands out the chunks of its own radius at their generation status: report exactly those, so that
        // chunkExists/provideChunk agree (Mystcraft asks the provider for each chunk that exists and dereferences it)
        if (lvl() instanceof net.minecraft.server.level.WorldGenRegion region) {
            return dev.modding.legacyconnector.core.worldgen.RegionChunks.readable(region, cx, cz) && region.getChunk(cx, cz, net.minecraft.world.level.chunk.ChunkStatus.EMPTY, false) != null;
        }
        return lvl() instanceof ServerLevel sl ? mcc$chunkReady(sl, cx, cz) : lvl().hasChunk(cx, cz);
    }

    /** The world's chunks as a 1.7.10 chunk provider (only chunks that are loaded or generating here are provided). */
    public legacyconnector.v1_7_10.net.minecraft.world.chunk.IChunkProvider getChunkProvider() {
        var provider = mcc$chunkProvider;
        if (provider == null) mcc$chunkProvider = provider = new legacyconnector.v1_7_10.net.minecraft.world.gen.ChunkProviderServer(this);
        return provider;
    }

    /** One provider per world, as in 1.7.10 (mods keep it and read its fields). */
    private legacyconnector.v1_7_10.net.minecraft.world.gen.ChunkProviderServer mcc$chunkProvider;

    /** A provider a mod installs ({@code theChunkProviderServer = ...}). */
    public void mcc$setChunkProvider(legacyconnector.v1_7_10.net.minecraft.world.gen.ChunkProviderServer provider) {
        mcc$chunkProvider = provider;
    }

    public EntityPlayer func_152378_a(java.util.UUID id) {
        var p = id == null ? null : lvl().getPlayerByUUID(id);
        return p == null ? null : (EntityPlayer) EntityBridge.wrap(p);
    }

    public EntityPlayer getPlayerEntityByName(String name) {
        for (var p : lvl().players()) {
            if (p.getGameProfile().getName().equals(name)) return (EntityPlayer) EntityBridge.wrap(p);
        }
        return null;
    }

    public EntityPlayer getPlayerEntityByUUID(java.util.UUID uuid) {
        var p = lvl().getPlayerByUUID(uuid);
        return p == null ? null : (EntityPlayer) EntityBridge.wrap(p);
    }

    public Entity getEntityByID(int id) {
        Level level = mcc$liveLevel();
        if (level == null) return null;
        var e = level.getEntity(id);
        return e == null ? null : EntityBridge.wrap(e);
    }

    public legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition rayTraceBlocks(legacyconnector.v1_7_10.net.minecraft.util.Vec3 start, legacyconnector.v1_7_10.net.minecraft.util.Vec3 end) {
        return rayTraceBlocks(start, end, false, false, false);
    }

    public legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition rayTraceBlocks(legacyconnector.v1_7_10.net.minecraft.util.Vec3 start, legacyconnector.v1_7_10.net.minecraft.util.Vec3 end, boolean liquids) {
        return rayTraceBlocks(start, end, liquids, false, false);
    }

    /**
     * Null on a miss, as in 1.7.10. The modern clip stands in for the block-by-block walk over each block's collisionRayTrace:
     * by default every block is hit through its selection box (OUTLINE: nodes, torches, flowers, which items such as
     * Thaumcraft's wand target); {@code ignoreNoBoundingBox} skips blocks without a collision box (COLLIDER, projectiles).
     */
    public legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition rayTraceBlocks(legacyconnector.v1_7_10.net.minecraft.util.Vec3 start,
            legacyconnector.v1_7_10.net.minecraft.util.Vec3 end, boolean liquids, boolean ignoreNoBoundingBox, boolean returnLastUncollidable) {
        // per-tick traces (HEE's Compendium every player tick) must not load and wait for chunks; an explicit action may (see unloaded)
        net.minecraft.world.level.BlockGetter view = lvl() instanceof ServerLevel sl && !(MCC_LOAD_ON_READ.get() == Boolean.TRUE && sl.getServer().isSameThread())
                ? new dev.modding.legacyconnector.v1_7_10.adapter.ReadyChunksView(sl) : lvl();
        var hit = view.clip(new net.minecraft.world.level.ClipContext(start.mcc$modern(), end.mcc$modern(),
                ignoreNoBoundingBox ? net.minecraft.world.level.ClipContext.Block.COLLIDER : net.minecraft.world.level.ClipContext.Block.OUTLINE,
                liquids ? net.minecraft.world.level.ClipContext.Fluid.ANY : net.minecraft.world.level.ClipContext.Fluid.NONE,
                null));
        if (liquids) {
            var source = mcc$legacyLiquidSource(view, start, end, hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? null : hit.getLocation());
            if (source != null) return source;
        }
        if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return null;
        var pos = hit.getBlockPos();
        var at = hit.getLocation();
        return new legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition(pos.getX(), pos.getY(), pos.getZ(), hit.getDirection().get3DDataValue(),
                legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(at.x, at.y, at.z));
    }

    /**
     * The first source block (meta 0) of a legacy liquid on the ray before {@code before}: mod fluids have no modern fluid state,
     * so the fluid clip does not see them, but 1.7.10's trace with stopOnLiquid stopped there (buckets, fluid pickers).
     */
    private legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition mcc$legacyLiquidSource(net.minecraft.world.level.BlockGetter view, legacyconnector.v1_7_10.net.minecraft.util.Vec3 start,
            legacyconnector.v1_7_10.net.minecraft.util.Vec3 end, net.minecraft.world.phys.Vec3 before) {
        var from = start.mcc$modern();
        var to = before != null ? before : end.mcc$modern();
        double length = from.distanceTo(to);
        if (length <= 0 || length > 512) return null;
        var dir = to.subtract(from).normalize();
        var cursor = new net.minecraft.core.BlockPos.MutableBlockPos();
        long last = Long.MIN_VALUE;
        for (double d = 0; d <= length; d += 0.05) {
            var at = from.add(dir.scale(d));
            cursor.set(at.x, at.y, at.z);
            if (cursor.asLong() == last) continue;
            last = cursor.asLong();
            var state = view.getBlockState(cursor); // the trace's view: per-tick traces stop at unready chunks
            if (state.getBlock() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter && state.liquid()
                    && dev.modding.legacyconnector.v1_7_10.bridge.BlockBridge.legacyMeta(state) == 0) {
                // the face entered: the axis whose cell boundary was crossed last
                var prev = from.add(dir.scale(Math.max(0, d - 0.05)));
                int side = Math.floor(prev.y) != cursor.getY() ? (prev.y < cursor.getY() ? 0 : 1)
                        : Math.floor(prev.z) != cursor.getZ() ? (prev.z < cursor.getZ() ? 2 : 3) : prev.x < cursor.getX() ? 4 : 5;
                return new legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition(cursor.getX(), cursor.getY(), cursor.getZ(), side,
                        legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(at.x, at.y, at.z));
            }
        }
        return null;
    }

    /** Boxes of the blocks colliding with {@code box} (entity colliders such as boats are not included). */
    public List getCollidingBoundingBoxes(Entity entity, AxisAlignedBB box) {
        List<AxisAlignedBB> out = new ArrayList<>();
        var modernEntity = entity == null ? null : entity.mcc$entity();
        for (var shape : lvl().getBlockCollisions(modernEntity, box.mcc$modern())) {
            for (AABB part : shape.toAabbs()) out.add(AxisAlignedBB.mcc$of(part));
        }
        return out;
    }

    @Override
    public int mcc$blockTint(int x, int y, int z, int kind) {
        return BlockAccessView.tint(lvl(), x, y, z, kind);
    }

    public List getEntitiesWithinAABB(Class type, AxisAlignedBB box) {
        return selectEntitiesWithinAABB(type, box, null);
    }

    public List selectEntitiesWithinAABB(Class type, AxisAlignedBB box, legacyconnector.v1_7_10.net.minecraft.command.IEntitySelector selector) {
        List<Entity> out = new ArrayList<>();
        if (lvl() == null) return out;
        AABB modern = box.mcc$modern();
        for (var e : lvl().getEntities((net.minecraft.world.entity.Entity) null, modern, World::visibleToLegacy)) {
            if (e instanceof dev.modding.legacyconnector.core.host.LegacyPartEntity) continue; // only the query below knew the parts of multi-part entities
            Entity legacy = EntityBridge.wrap(e);
            if (type.isInstance(legacy) && (selector == null || selector.isEntityApplicable(legacy))) out.add(legacy);
        }
        return out;
    }

    public List getEntitiesWithinAABBExcludingEntity(Entity except, AxisAlignedBB box) {
        List<Entity> out = new ArrayList<>();
        if (lvl() == null) return out;
        var exceptModern = except == null ? null : except.mcc$entity();
        for (var e : lvl().getEntities(exceptModern, box.mcc$modern(), World::visibleToLegacy)) {
            if (e instanceof dev.modding.legacyconnector.core.host.LegacyPartEntity part && (part.getParent() == exceptModern || part.legacy() == except || !part.stands())) continue;
            out.add(EntityBridge.wrap(e));
        }
        return out;
    }

    /**
     * Item entities whose stack is empty (merged into another stack, removed on the next tick) are not reported: in 1.7.10 an
     * item entity always held a stack, and mods read {@code getEntityItem().getItem()} without a check.
     */
    private static boolean visibleToLegacy(net.minecraft.world.entity.Entity e) {
        return !(e instanceof net.minecraft.world.entity.item.ItemEntity item) || !item.getItem().isEmpty();
    }

    public List getEntitiesWithinAABBExcludingEntity(Entity except, AxisAlignedBB box, legacyconnector.v1_7_10.net.minecraft.command.IEntitySelector selector) {
        List<Entity> out = new ArrayList<>();
        for (Object o : getEntitiesWithinAABBExcludingEntity(except, box)) {
            if (selector == null || selector.isEntityApplicable((Entity) o)) out.add((Entity) o);
        }
        return out;
    }

    public Entity findNearestEntityWithinAABB(Class type, AxisAlignedBB box, Entity entity) {
        Entity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Object o : getEntitiesWithinAABB(type, box)) {
            Entity e = (Entity) o;
            if (e == entity) continue;
            double d = e.getDistanceSqToEntity(entity);
            if (d <= bestDist) {
                best = e;
                bestDist = d;
            }
        }
        return best;
    }

    public int countEntities(Class type) {
        int n = 0;
        for (Object o : mcc$get$loadedEntityList(this)) if (type.isInstance(o)) n++;
        return n;
    }

    public boolean checkNoEntityCollision(AxisAlignedBB box) {
        return checkNoEntityCollision(box, null);
    }

    public boolean checkNoEntityCollision(AxisAlignedBB box, Entity except) {
        if (lvl() == null) return true; // a mod's own world without a level holds no modern entities (BlockRenderer6343 places machines in one)
        var exceptModern = except == null ? null : except.mcc$entity();
        return lvl().isUnobstructed(exceptModern, net.minecraft.world.phys.shapes.Shapes.create(box.mcc$modern()));
    }

    private static final java.util.Set<String> MCC_BOX_FAILURES = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public boolean canPlaceEntityOnSide(Block block, int x, int y, int z, boolean skipCollision, int side, Entity placer, ItemStack stack) {
        Block existing = getBlock(x, y, z);
        AxisAlignedBB box = null;
        if (!skipCollision) {
            try {
                box = block.getCollisionBoundingBoxFromPool(this, x, y, z);
            } catch (NullPointerException e) {
                // The block is asked for its box at a position it does not occupy yet, so a block reading its tile entity there
                // (Blood Magic's mimic block, which 1.7.10 only ever placed from its ritual) finds none. Placement goes on without
                // a collision check; once placed the tile exists and the block answers properly.
                if (MCC_BOX_FAILURES.add(block.getClass().getName())) {
                    org.slf4j.LoggerFactory.getLogger("LegacyConnector/World").warn("{} threw asking for its collision box before it was placed; placing it without a collision check", block.getClass().getName(), e);
                }
            }
        }
        if (box != null && !checkNoEntityCollision(box, placer)) return false;
        return existing.isReplaceable(this, x, y, z) && block.canReplace(this, x, y, z, side, stack);
    }

    // ------------------------------------------------------------------ sound, particles, explosions

    /*
     * A 1.7.10 client world was silent for the three server calls below (its RenderGlobal's sound methods were empty): code running
     * on both sides, as every ItemBlock placement does, is heard once through the server's packet. Client code that wants to be
     * heard calls {@link #playSound(double, double, double, String, float, float, boolean)} or the local player's playSound.
     */
    public void playSoundEffect(double x, double y, double z, String name, float volume, float pitch) {
        Level level = mcc$liveLevel();
        if (level != null && !level.isClientSide()) SoundBridge.play(level, null, x, y, z, name, volume, pitch);
    }

    public void playSoundAtEntity(Entity entity, String name, float volume, float pitch) {
        Level level = mcc$liveLevel();
        if (level != null && !level.isClientSide()) SoundBridge.play(level, null, entity.mcc$x(), entity.mcc$y(), entity.mcc$z(), name, volume, pitch,
                entity.mcc$entity != null ? entity.mcc$entity.getSoundSource() : net.minecraft.sounds.SoundSource.NEUTRAL);
    }

    /** Forge 1.6 hook: the client world returns the updater that plays a minecart's rolling sound, a server world null; the modern game plays that sound itself. */
    public legacyconnector.v1_7_10.net.minecraft.server.gui.IUpdatePlayerListBox getMinecartSoundUpdater(legacyconnector.v1_7_10.net.minecraft.entity.item.EntityMinecart minecart) {
        return null;
    }

    public void playSoundToNearExcept(EntityPlayer player, String name, float volume, float pitch) {
        Level level = mcc$liveLevel();
        if (level != null && !level.isClientSide()) SoundBridge.play(level, player.mcc$player(), player.mcc$x(), player.mcc$y(), player.mcc$z(), name, volume, pitch);
    }

    public void playSound(double x, double y, double z, String name, float volume, float pitch, boolean distanceDelay) {
        Level level = mcc$liveLevel();
        if (level != null) SoundBridge.play(level, null, x, y, z, name, volume, pitch);
    }

    /** A world effect by its 1.7.10 id; the ids (and some data values) changed, so it is translated to the modern level event. */
    public void playAuxSFX(int type, int x, int y, int z, int data) {
        playAuxSFXAtEntity(null, type, x, y, z, data);
    }

    public void playAuxSFXAtEntity(EntityPlayer player, int type, int x, int y, int z, int data) {
        int[] modern = dev.modding.legacyconnector.v1_7_10.bridge.LevelEvents1710.toModern(lvl(), type, data);
        if (modern == null) return;
        lvl().levelEvent(player == null ? null : player.mcc$player(), modern[0], pos(x, y, z), modern[1]);
    }

    public void spawnParticle(String name, double x, double y, double z, double vx, double vy, double vz) {
        // renderers that spawn particles while they draw run a second time in Iris's shadow pass (client only: the flag is global)
        if (isRemote && dev.modding.legacyconnector.compat.IrisState.compatShadowPass()) return;
        SoundBridge.particle(lvl(), name, x, y, z, vx, vy, vz);
    }

    public Explosion createExplosion(Entity entity, double x, double y, double z, float strength, boolean smoke) {
        return newExplosion(entity, x, y, z, strength, false, smoke);
    }

    public Explosion newExplosion(Entity entity, double x, double y, double z, float strength, boolean fire, boolean smoke) {
        Level level = mcc$liveLevel();
        if (level == null) return new Explosion(this, entity, x, y, z, strength);
        var modern = level.explode(entity == null ? null : entity.mcc$entity(), x, y, z, strength, fire,
                smoke ? Level.ExplosionInteraction.TNT : Level.ExplosionInteraction.NONE);
        Explosion done = new Explosion(this, entity, x, y, z, strength);
        done.isFlaming = fire;
        done.isSmoking = smoke;
        if (modern != null) done.mcc$hit(modern);
        return done;
    }

    // ------------------------------------------------------------------ time and weather

    public long getTotalWorldTime() {
        var info = mcc$modInfo();
        if (info != null) return info.getWorldTotalTime();
        return lvl() == null ? 0 : lvl().getLevelData().getGameTime();
    }

    public long getWorldTime() {
        var info = mcc$modInfo();
        if (info != null) return info.getWorldTime();
        return lvl() == null ? 0 : lvl().getLevelData().getDayTime();
    }

    public void setWorldTime(long time) {
        var info = mcc$modInfo();
        if (info != null) info.setWorldTime(time);
        else if (mcc$levelObject() instanceof ServerLevel s) s.setDayTime(time);
    }

    /**
     * The world info a mod put in place of this world's own ({@code worldInfo} replaced by reflection), or null. 1.7.10's world asked its info for
     * the time: LOTR's Middle-earth info runs LOTR's own clock (48000-tick days, the Shire date counts those) and ignores setWorldTime.
     */
    private legacyconnector.v1_7_10.net.minecraft.world.storage.WorldInfo mcc$modInfo() {
        var info = worldInfo;
        return info == null || info.getClass() == legacyconnector.v1_7_10.net.minecraft.world.storage.WorldInfo.class ? null : info;
    }

    /** The day time of a mod's world info put in place of this world's own, or {@code fallback} (DimensionTime1710: the modern level's day time). */
    public long mcc$modWorldTime(long fallback) {
        var info = mcc$modInfo();
        return info == null ? fallback : info.getWorldTime();
    }

    public boolean isDaytime() {
        Level level = mcc$levelObject();
        return level != null && level.isDay();
    }

    /** Registers a listener for world changes. */
    public void addWorldAccess(IWorldAccess access) {
        worldAccesses.add(access);
    }

    public void removeWorldAccess(IWorldAccess access) {
        worldAccesses.remove(access);
    }

    private final java.util.List<IWorldAccess> worldAccesses = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Both block changes and explicit markBlockForUpdate calls reach Level.sendBlockUpdated.
     * Notify synchronously: a builder may check the block it just placed before returning from the same tick. */
    public static void mcc$blockUpdated(Level level, BlockPos pos) {
        World view = dev.modding.legacyconnector.core.perf.Perf.WORLD_VIEW_CACHE
                ? (World) ((dev.modding.legacyconnector.core.perf.LegacySlot) level).legacyconnector$slot1710()
                : VIEWS.get(level);
        if (view == null || view.worldAccesses.isEmpty()) return;
        for (IWorldAccess access : view.worldAccesses) {
            try {
                access.markBlockForUpdate(pos.getX(), pos.getY(), pos.getZ());
            } catch (RuntimeException | LinkageError e) {
                dev.modding.legacyconnector.core.degraded.Ledgers.swallowed("1.7.10 block update listener", access, e);
            }
        }
    }

    public boolean isRaining() {
        Level level = mcc$levelObject();
        return level != null && level.isRaining();
    }

    public boolean isThundering() {
        Level level = mcc$levelObject();
        return level != null && level.isThundering();
    }

    public boolean canLightningStrikeAt(int x, int y, int z) {
        Level level = mcc$liveLevel();
        return level != null && level.isRainingAt(pos(x, y, z));
    }

    /** Phantom field: how far the rain has come up. */
    @Deprecated
    public float rainingStrength;

    public static float mcc$get$rainingStrength(World e) {
        Level l = e.mcc$levelObject();
        return l == null ? 0.0F : l.rainLevel;
    }

    public static void mcc$set$rainingStrength(World e, float v) {
        Level l = e.mcc$levelObject();
        if (l != null) l.rainLevel = v;
    }

    /** Phantom field: how far the thunderstorm has come up. */
    @Deprecated
    public float thunderingStrength;

    public static float mcc$get$thunderingStrength(World e) {
        Level l = e.mcc$levelObject();
        return l == null ? 0.0F : l.thunderLevel;
    }

    public static void mcc$set$thunderingStrength(World e, float v) {
        Level l = e.mcc$levelObject();
        if (l != null) l.thunderLevel = v;
    }

    /** Phantom field: ticks the sky is lit by lightning (a client world's; mods set 2 to flash it). */
    @Deprecated
    public int lastLightningBolt;

    public static int mcc$get$lastLightningBolt(World e) {
        Level l = e.mcc$levelObject();
        return l == null || !l.isClientSide ? 0 : dev.modding.legacyconnector.v1_7_10.client.SkyFlash1710.get(l);
    }

    public static void mcc$set$lastLightningBolt(World e, int v) {
        Level l = e.mcc$levelObject();
        if (l != null) l.setSkyFlashTime(v);
    }

    public float getRainStrength(float partial) {
        Level level = mcc$levelObject();
        return level == null ? 0 : level.getRainLevel(partial);
    }

    public int getMoonPhase() {
        return lvl().getMoonPhase();
    }

    public float getCelestialAngle(float partial) {
        return lvl().getTimeOfDay(partial);
    }

    /** Forge's {@code World.getSeed()} is {@code provider.getSeed()}: a mod dimension's provider answers it (Caveworld loads its dimension data there). */
    public long getSeed() {
        WorldProvider p = mcc$get$provider(this);
        if (p != null && dev.modding.legacyconnector.v1_7_10.dimension.LegacyChunkGenerator.providerOverridesSeed(p)) return p.getSeed();
        return mcc$levelSeed();
    }

    /** The seed of the level itself (what the shim's default {@code WorldProvider.getSeed} returns). */
    public long mcc$levelSeed() {
        if (lvl() instanceof WorldGenLevel g) return g.getSeed();
        return mcc$levelObject() instanceof ServerLevel s ? s.getSeed() : 0L;
    }

    /** 1.7.10's {@code World.worldInfo} ({@code field_72986_A}): mods replace it by reflection (LOTR swaps in its own LOTRWorldInfo). */
    protected legacyconnector.v1_7_10.net.minecraft.world.storage.WorldInfo worldInfo;

    public legacyconnector.v1_7_10.net.minecraft.world.storage.WorldInfo getWorldInfo() {
        if (worldInfo == null) worldInfo = new legacyconnector.v1_7_10.net.minecraft.world.storage.WorldInfo(this);
        return worldInfo;
    }

    public ChunkCoordinates getSpawnPoint() {
        Level level = mcc$levelObject();
        BlockPos spawn = level == null ? BlockPos.ZERO : level.getSharedSpawnPos();
        return new ChunkCoordinates(spawn.getX(), spawn.getY(), spawn.getZ());
    }

    public String getProviderName() {
        return mcc$get$provider(this).getDimensionName();
    }

    /** A world event every player hears wherever they are (the wither's spawn, the dragon's death). */
    public void playBroadcastSound(int type, int x, int y, int z, int data) {
        Level level = mcc$liveLevel();
        if (level != null) level.globalLevelEvent(type, pos(x, y, z), data);
    }

    /** The block changes legacy code recorded for an item use (Forge's snapshot list; the modern snapshots are separate). */
    public java.util.ArrayList capturedBlockSnapshots = new java.util.ArrayList();

    /** Phantom: redirected to {@link #mcc$get$captureBlockSnapshots}. Forge's flag that block changes are being recorded for an item use. */
    @Deprecated
    public boolean captureBlockSnapshots;

    public static boolean mcc$get$captureBlockSnapshots(World w) {
        Level level = w.mcc$fullLevel();
        return level != null && level.captureBlockSnapshots;
    }

    /**
     * Legacy code turns the capture off around changes that must apply at once (bonemeal effects). Turning it on is ignored: the
     * modern snapshots would never be replayed or cleared by legacy code, which reads its own snapshot list.
     */
    public static void mcc$set$captureBlockSnapshots(World w, boolean capture) {
        Level level = w.mcc$fullLevel();
        if (level != null && !capture) level.captureBlockSnapshots = false;
    }

    // ------------------------------------------------------------------ sky, sun and stars (World asks the provider, which answers with the *Body methods)

    private static float clamp01(float f) {
        return f < 0.0F ? 0.0F : Math.min(f, 1.0F);
    }

    /** The day-light curve 1.7.10 used for the sky: cos of the sun angle, scaled and clamped to 0..1. */
    private float mcc$daylight(float partial, float offset) {
        return clamp01(net.minecraft.util.Mth.cos(getCelestialAngle(partial) * (float) Math.PI * 2.0F) * 2.0F + offset);
    }

    public legacyconnector.v1_7_10.net.minecraft.util.Vec3 getSkyColor(Entity entity, float partial) {
        return mcc$get$provider(this).getSkyColor(entity, partial);
    }

    /** Vanilla's sky colour: the biome's sky colour darkened at night and greyed by rain and thunder. */
    public legacyconnector.v1_7_10.net.minecraft.util.Vec3 getSkyColorBody(Entity entity, float partial) {
        float light = mcc$daylight(partial, 0.5F);
        int color = 0x78A7FF;
        try {
            if (entity != null) {
                BlockPos p = BlockPos.containing(entity.mcc$x(), entity.mcc$y(), entity.mcc$z());
                if (mcc$hasChunkAt(p)) color = lvl().getBiome(p).value().getSkyColor();
            }
        } catch (RuntimeException e) {
            // no biome here: the default sky
        }
        float r = (color >> 16 & 255) / 255.0F * light;
        float g = (color >> 8 & 255) / 255.0F * light;
        float b = (color & 255) / 255.0F * light;
        float rain = getRainStrength(partial);
        if (rain > 0.0F) {
            float grey = (r * 0.3F + g * 0.59F + b * 0.11F) * 0.6F;
            float keep = 1.0F - rain * 0.75F;
            r = r * keep + grey * (1.0F - keep);
            g = g * keep + grey * (1.0F - keep);
            b = b * keep + grey * (1.0F - keep);
        }
        float thunder = getWeightedThunderStrength(partial);
        if (thunder > 0.0F) {
            float grey = (r * 0.3F + g * 0.59F + b * 0.11F) * 0.2F;
            float keep = 1.0F - thunder * 0.75F;
            r = r * keep + grey * (1.0F - keep);
            g = g * keep + grey * (1.0F - keep);
            b = b * keep + grey * (1.0F - keep);
        }
        return legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(r, g, b);
    }

    public legacyconnector.v1_7_10.net.minecraft.util.Vec3 getCloudColour(float partial) {
        return mcc$get$provider(this).drawClouds(partial);
    }

    /** Vanilla's cloud colour: white, darker at night and grey in rain and thunder. */
    public legacyconnector.v1_7_10.net.minecraft.util.Vec3 drawCloudsBody(float partial) {
        float light = mcc$daylight(partial, 0.5F);
        float r = 1.0F, g = 1.0F, b = 1.0F;
        float rain = getRainStrength(partial);
        if (rain > 0.0F) {
            float grey = (r * 0.3F + g * 0.59F + b * 0.11F) * 0.6F;
            float keep = 1.0F - rain * 0.95F;
            r = r * keep + grey * (1.0F - keep);
            g = g * keep + grey * (1.0F - keep);
            b = b * keep + grey * (1.0F - keep);
        }
        r *= light * 0.9F + 0.1F;
        g *= light * 0.9F + 0.1F;
        b *= light * 0.85F + 0.15F;
        float thunder = getWeightedThunderStrength(partial);
        if (thunder > 0.0F) {
            float grey = (r * 0.3F + g * 0.59F + b * 0.11F) * 0.2F;
            float keep = 1.0F - thunder * 0.95F;
            r = r * keep + grey * (1.0F - keep);
            g = g * keep + grey * (1.0F - keep);
            b = b * keep + grey * (1.0F - keep);
        }
        return legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(r, g, b);
    }

    public legacyconnector.v1_7_10.net.minecraft.util.Vec3 getFogColor(float partial) {
        return mcc$get$provider(this).getFogColor(getCelestialAngle(partial), partial);
    }

    public float getStarBrightness(float partial) {
        return mcc$get$provider(this).getStarBrightness(partial);
    }

    public float getStarBrightnessBody(float partial) {
        float f = 1.0F - mcc$daylight(partial, 0.25F);
        return f * f * 0.5F;
    }

    public float getSunBrightness(float partial) {
        return mcc$get$provider(this).getSunBrightness(partial);
    }

    /** How bright the sun makes the world (0.2 at night .. 1 at noon), dimmed by rain and thunder. */
    public float getSunBrightnessBody(float partial) {
        float f = mcc$daylight(partial, 0.2F);
        f *= 1.0F - getRainStrength(partial) * 5.0F / 16.0F;
        f *= 1.0F - getWeightedThunderStrength(partial) * 5.0F / 16.0F;
        return f * 0.8F + 0.2F;
    }

    /** Forge: the raw daylight factor (0 at night .. 1 at noon) after rain and thunder. */
    public float getSunBrightnessFactor(float partial) {
        float f = mcc$daylight(partial, 0.5F);
        f = (float) (f * (1.0D - getRainStrength(partial) * 5.0F / 16.0D));
        f = (float) (f * (1.0D - getWeightedThunderStrength(partial) * 5.0F / 16.0D));
        return f;
    }

    /** Phantom: how much darker than full daylight the sky is (0 by day, 11 at night). */
    @Deprecated
    public int skylightSubtracted;

    public static int mcc$get$skylightSubtracted(World w) {
        return w.lvl().getSkyDarken();
    }

    /** Kept until the level works it out again next tick, as 1.7.10's did. */
    public static void mcc$set$skylightSubtracted(World w, int v) {
        dev.modding.legacyconnector.core.SkyDarken.set(w.mcc$liveLevel(), v);
    }

    public int calculateSkylightSubtracted(float partial) {
        return (int) ((1.0F - getSunBrightnessFactor(partial)) * 11.0F);
    }

    /** The height the sky's horizon is drawn at (the provider's: 63, or 0 in flat worlds). */
    public double getHorizon() {
        return mcc$get$provider(this).getHorizon();
    }

    public void setRainStrength(float strength) {
        Level level = mcc$fullLevel();
        if (level != null) level.setRainLevel(strength);
    }

    public void setThunderStrength(float strength) {
        Level level = mcc$fullLevel();
        if (level != null) level.setThunderLevel(strength);
    }

    // ------------------------------------------------------------------ weather, snow and ice

    /** Weather runs in the modern level; a provider's {@code updateWeather} reaches this and leaves it to the level. */
    public void updateWeatherBody() {
    }

    public void updateWeather() {
        mcc$get$provider(this).updateWeather();
    }

    /** The rain and thunder strength start at the saved weather (the modern level does this when it loads). */
    public void calculateInitialWeatherBody() {
        Level level = mcc$fullLevel();
        if (level == null) return;
        level.setRainLevel(level.getLevelData().isRaining() ? 1.0F : 0.0F);
        level.setThunderLevel(level.getLevelData().isThundering() ? 1.0F : 0.0F);
    }

    public void calculateInitialWeather() {
        mcc$get$provider(this).calculateInitialWeather();
    }

    /** Sky light is computed by the modern light engine; only the time-of-day darkening is set as 1.7.10's did. */
    public void calculateInitialSkylight() {
        int i = calculateSkylightSubtracted(1.0F);
        if (i != mcc$get$skylightSubtracted(this)) mcc$set$skylightSubtracted(this, i);
    }

    public boolean canBlockFreeze(int x, int y, int z, boolean byWater) {
        return mcc$get$provider(this).canBlockFreeze(x, y, z, byWater);
    }

    /** Whether still water here turns to ice: a cold biome, dim light, and (with {@code byWater}) not surrounded by water. */
    public boolean canBlockFreezeBody(int x, int y, int z, boolean byWater) {
        try {
            BlockPos p = pos(x, y, z);
            if (!mcc$hasChunkAt(p)) return false;
            return lvl().getBiome(p).value().shouldFreeze(lvl(), p, byWater);
        } catch (RuntimeException e) {
            return false;
        }
    }

    public boolean isBlockFreezableNaturally(int x, int y, int z) {
        return canBlockFreeze(x, y, z, true);
    }

    /** Whether a snow layer may form here: a cold biome, dim light, air above a block snow can rest on. */
    public boolean canSnowAtBody(int x, int y, int z, boolean checkLight) {
        try {
            BlockPos p = pos(x, y, z);
            if (!mcc$hasChunkAt(p)) return false;
            var biome = lvl().getBiome(p).value();
            if (checkLight) return biome.shouldSnow(lvl(), p);
            return !biome.warmEnoughToRain(p) && lvl().getBlockState(p).isAir()
                    && net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState().canSurvive(lvl(), p);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Whether the biome here is humid (rainfall above 0.85: jungles and swamps). */
    public boolean isBlockHighHumidity(int x, int y, int z) {
        var biome = getBiomeGenForCoords(x, z);
        return biome != null && biome.isHighHumidity();
    }

    /** Whether the player may break the block (spawn protection and world border on a server). */
    public boolean canMineBlockBody(EntityPlayer player, int x, int y, int z) {
        Level level = mcc$liveLevel();
        if (level == null || player == null || player.mcc$player() == null) return true;
        return level.mayInteract(player.mcc$player(), pos(x, y, z));
    }

    /** Puts out the fire on the given side of the block (the player punched it), as vanilla did. */
    public boolean extinguishFire(EntityPlayer player, int x, int y, int z, int side) {
        switch (side) {
            case 0 -> y--;
            case 1 -> y++;
            case 2 -> z--;
            case 3 -> z++;
            case 4 -> x--;
            case 5 -> x++;
            default -> { }
        }
        if (getBlock(x, y, z) != legacyconnector.v1_7_10.net.minecraft.init.Blocks.fire) return false;
        playAuxSFXAtEntity(player, 1004, x, y, z, 0);
        setBlockToAir(x, y, z);
        return true;
    }

    // ------------------------------------------------------------------ light and heights

    /** The light level of the block (sky light less the time of day, or block light), as {@link #getBlockLightValue}. */
    public int getBlockLightValue_do(int x, int y, int z, boolean useNeighbours) {
        if (y < mcc$buildBottom()) return 0;
        return getBlockLightValue(x, y, z);
    }

    /** The lowest value of the chunk's height map (where sky light may reach the lowest). */
    public int getChunkHeightMapMinimum(int x, int z) {
        var chunk = lvl().getChunk(x >> 4, z >> 4, net.minecraft.world.level.chunk.ChunkStatus.EMPTY, false);
        if (chunk == null) return 0;
        int min = Integer.MAX_VALUE;
        for (int cx = 0; cx < 16; cx++) {
            for (int cz = 0; cz < 16; cz++) min = Math.min(min, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, cx, cz) + 1);
        }
        return legacyY(min);
    }

    /** Sky light of a column changed between two heights: the modern engine relights the blocks. */
    public void markBlocksDirtyVertical(int x, int z, int y1, int y2) {
        if (y1 > y2) {
            int t = y1;
            y1 = y2;
            y2 = t;
        }
        var engine = lvl().getLightEngine();
        if (engine != null && !mcc$get$provider(this).hasNoSky) {
            for (int y = y1; y <= y2 && y - y1 < 512; y++) engine.checkBlock(pos(x, y, z));
        }
        markBlockRangeForRenderUpdate(x, y1, z, x, y2, z);
    }

    /**
     * The local difficulty (1.7.10's {@code func_147473_B}): grows with the time players spent in the chunk and the moon phase, scaled
     * by the difficulty setting.
     */
    public float func_147473_B(int x, int y, int z) {
        // a World without a level (entities built during init to read their settings): no chunk, no time spent in it
        if (lvl() == null) return 0.0F;
        var difficulty = lvl().getDifficulty();
        boolean hard = difficulty == net.minecraft.world.Difficulty.HARD;
        float f = 0.0F;
        var chunk = lvl().getChunk(x >> 4, z >> 4, net.minecraft.world.level.chunk.ChunkStatus.EMPTY, false);
        if (chunk != null) {
            f += clamp01(chunk.getInhabitedTime() / 3600000.0F) * (hard ? 1.0F : 0.75F);
            f += getCurrentMoonPhaseFactor() * 0.25F;
        }
        if (difficulty == net.minecraft.world.Difficulty.EASY || difficulty == net.minecraft.world.Difficulty.PEACEFUL) {
            f *= difficulty.getId() / 2.0F;
        }
        return Math.max(0.0F, Math.min(f, hard ? 1.5F : 1.0F));
    }

    // ------------------------------------------------------------------ ticks and updates the modern level runs itself

    /** The world's tick (weather and spawning) is run by the modern level. */
    public void tick() {
    }

    /** Scheduled block updates are run by the modern level; nothing is pending here. */
    public boolean tickUpdates(boolean runAll) {
        return false;
    }

    /** Entities and tile entities are ticked by the modern level. */
    public void updateEntities() {
    }

    /** A scheduled update read back from a save ({@code func_147446_b}): scheduled like any other. */
    public void func_147446_b(int x, int y, int z, Block block, int delay, int priority) {
        scheduleBlockUpdate(x, y, z, block, delay);
    }

    /** Runs one tick of the entity now (1.7.10: updateEntityWithOptionalForce(entity, true)). */
    public void updateEntity(Entity entity) {
        updateEntityWithOptionalForce(entity, true);
    }

    /** Tile entities added in bulk (a chunk's, after a move): each joins the world at its position. */
    public void func_147448_a(java.util.Collection tiles) {
        if (tiles == null) return;
        for (Object o : tiles) {
            if (o instanceof TileEntity te) addTileEntity(te);
        }
    }

    /**
     * 1.7.10 took the tile entity off the ticking list at the end of the tick, leaving it in its chunk (multiparts do this when they
     * stop needing ticks). The modern host block entity decides ticking from {@code canUpdate()}, so the tile stays as it is.
     */
    public void markTileEntityForRemoval(TileEntity te) {
    }

    /** Notifies the world listeners that static entities (paintings, item frames) changed. */
    public void func_147450_X() {
        for (IWorldAccess access : worldAccesses) {
            try {
                access.onStaticEntitiesChanged();
            } catch (RuntimeException | LinkageError e) {
                // a listener that fails is skipped
            }
        }
    }

    /** Sets the total world time ({@code func_82738_a}; the game time of the server level). */
    public void func_82738_a(long time) {
        if (mcc$fullLevel() instanceof ServerLevel s && s.getLevelData() instanceof net.minecraft.world.level.storage.ServerLevelData data) {
            data.setGameTime(time);
        }
    }

    /** Session locks belong to the modern save; there is no lock to lose here. */
    public void checkSessionLock() {
    }

    /** Disconnecting is handled by the modern client. */
    public void sendQuittingDisconnectingPacket() {
    }

    // ------------------------------------------------------------------ entities

    public List getLoadedEntityList() {
        return mcc$get$loadedEntityList(this);
    }

    public String getDebugLoadedEntities() {
        return "All: " + mcc$get$loadedEntityList(this).size();
    }

    /** Entities joining the world in bulk (moved in from another dimension or a saved area): each is spawned if not yet in it. */
    public void addLoadedEntities(List entities) {
        if (entities == null) return;
        for (Object o : new ArrayList<>(entities)) {
            if (o instanceof Entity e) joinEntityInSurroundings(e);
        }
    }

    /** Entities leaving the world without dying (moved elsewhere): removed from the level. Players are left to the server. */
    public void unloadEntities(List entities) {
        if (entities == null) return;
        for (Object o : new ArrayList<>(entities)) {
            if (o instanceof Entity e && e.mcc$entity != null && !(e.mcc$entity instanceof net.minecraft.world.entity.player.Player)) {
                e.mcc$entity.remove(net.minecraft.world.entity.Entity.RemovalReason.CHANGED_DIMENSION);
            }
        }
    }

    /** Spawns the entity unless the world already has it (vanilla also loaded the chunks around it). */
    public void joinEntityInSurroundings(Entity entity) {
        if (entity == null) return;
        if (entity.mcc$entity != null && !entity.mcc$entity.isRemoved() && entity.mcc$entity.level() == mcc$fullLevel()
                && mcc$fullLevel() instanceof ServerLevel s && s.getEntity(entity.mcc$entity.getUUID()) != null) {
            return;
        }
        spawnEntityInWorld(entity);
    }

    /** Removes the entity at once (vanilla: without the end-of-tick cleanup). Players stay: the server removes them when they leave. */
    public void removePlayerEntityDangerously(Entity entity) {
        if (entity == null) return;
        if (entity.mcc$entity != null && entity.mcc$entity instanceof net.minecraft.world.entity.player.Player) return;
        entity.setDead();
    }

    /** How many entities of the spawn category the world holds ({@code forSpawnCount}: only those that count against the mob cap). */
    public int countEntities(legacyconnector.v1_7_10.net.minecraft.entity.EnumCreatureType type, boolean forSpawnCount) {
        // the server thread only (see mcc$get$loadedEntityList): a generator's spawn checks count nothing rather than race the entity storage
        if (type == null || !(mcc$levelObject() instanceof ServerLevel s) || !s.getServer().isSameThread()) return 0;
        var category = type.mcc$modern();
        int n = 0;
        for (var e : s.getAllEntities()) {
            if (e.getType().getCategory() != category) continue;
            if (forSpawnCount && e instanceof net.minecraft.world.entity.Mob mob && (mob.isPersistenceRequired() || mob.requiresCustomPersistence())) continue;
            n++;
        }
        return n;
    }

    /** Sets whether hostile and peaceful mobs spawn naturally in this world; the provider decides, as in Forge. */
    public void setAllowedSpawnTypes(boolean hostile, boolean peaceful) {
        WorldProvider p = mcc$get$provider(this);
        if (p != null && p.worldObj != null) p.setAllowedSpawnTypes(hostile, peaceful);
        else mcc$applySpawnTypes(hostile, peaceful);
    }

    public void mcc$applySpawnTypes(boolean hostile, boolean peaceful) {
        Level level = mcc$fullLevel();
        if (level != null) level.setSpawnSettings(hostile, peaceful);
    }

    /** A path for the entity to another entity (to its feet), as {@link #getEntityPathToXYZ}. */
    public legacyconnector.v1_7_10.net.minecraft.pathfinding.PathEntity getPathEntityToEntity(Entity entity, Entity target, float distance,
            boolean passOpenDoors, boolean openDoors, boolean avoidWater, boolean swim) {
        // a coremod that took this method over answers first (1.7.10 never routed this method through getEntityPathToXYZ, so that one's hooks stay out)
        Object[] hooked = dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesMobs.pathToEntity(this, entity, target, distance, passOpenDoors, openDoors,
                avoidWater, swim);
        if (hooked != null) return (legacyconnector.v1_7_10.net.minecraft.pathfinding.PathEntity) hooked[0];
        if (target == null) return null;
        return mcc$pathToXYZ(entity, (int) Math.floor(target.mcc$x()), (int) Math.floor(target.mcc$y()), (int) Math.floor(target.mcc$z()), distance,
                passOpenDoors, openDoors, avoidWater, swim);
    }

    /** Whether any block that is not air overlaps the box. */
    public boolean checkBlockCollision(AxisAlignedBB box) {
        int x1 = (int) Math.floor(box.minX), x2 = (int) Math.floor(box.maxX + 1.0D);
        int y1 = (int) Math.floor(box.minY), y2 = (int) Math.floor(box.maxY + 1.0D);
        int z1 = (int) Math.floor(box.minZ), z2 = (int) Math.floor(box.maxZ + 1.0D);
        if (box.minX < 0.0D) x1--;
        if (box.minY < 0.0D) y1--;
        if (box.minZ < 0.0D) z1--;
        for (int x = x1; x < x2; x++) {
            for (int y = y1; y < y2; y++) {
                for (int z = z1; z < z2; z++) {
                    Block block = getBlock(x, y, z);
                    if (block != null && block.getMaterial() != legacyconnector.v1_7_10.net.minecraft.block.material.Material.air) return true;
                }
            }
        }
        var site = dev.modding.legacyconnector.v1_7_10.bridge.CoremodSites.BLOCK_COLLISION_EXTRA; // coremod hook site (no-op unless listed)
        return site.listed() && dev.modding.legacyconnector.v1_7_10.bridge.CoremodSites.blockCollisionExtra(this, box);
    }

    /** The world's crash report section: its name, chunk statistics and level data. */
    public legacyconnector.v1_7_10.net.minecraft.crash.CrashReportCategory addWorldInfoToCrashReport(legacyconnector.v1_7_10.net.minecraft.crash.CrashReport report) {
        var category = report.makeCategoryDepth("Affected level", 1);
        category.addCrashSection("Level name", getWorldInfo().getWorldName());
        category.addCrashSectionCallable("All players", () -> mcc$get$playerEntities(this).size() + " total");
        category.addCrashSectionCallable("Chunk stats", () -> getChunkProvider().makeString());
        category.addCrashSection("Level", String.valueOf(lvl()));
        return category;
    }

    // ------------------------------------------------------------------ spawn and structures

    /** Sets the world spawn to the first surface block from (8, 64, 8) (vanilla's default spawn search). */
    public void setSpawnLocation() {
        setSpawnLocation(8, 64, 8);
    }

    public void setSpawnLocation(int x, int y, int z) {
        if (mcc$levelObject() instanceof ServerLevel s) s.setDefaultSpawnPos(new BlockPos(x, y, z), 0.0F);
    }

    /**
     * The nearest structure of a legacy name ("Stronghold", "Village", "Mineshaft", "Temple", "Fortress", "Monument"): the modern
     * structure locator (what eyes of ender use), within 100 chunks. Null when there is none or this is not the server thread.
     */
    public ChunkPosition findClosestStructure(String name, int x, int y, int z) {
        // 1.7.10: World.func_147440_a asked the chunk provider; a mod dimension's provider answers for the structures it generates itself
        var legacy = dev.modding.legacyconnector.v1_7_10.dimension.LegacyChunkGenerator.legacyProviderOf(this);
        if (legacy != null && dev.modding.legacyconnector.v1_7_10.dimension.LegacyChunkGenerator.providerOverridesLocate(legacy)) {
            try {
                return name == null ? null : dev.modding.legacyconnector.core.worldgen.LegacySearches.run(legacy, name, x, z, true, () -> legacy.findClosestStructure(this, name, x, y, z));
            } catch (RuntimeException | LinkageError failure) {
                dev.modding.legacyconnector.core.degraded.Ledgers.swallowed("legacy findClosestStructure", legacy, failure);
                return null;
            }
        }
        return mcc$locateStructure(name, x, y, z);
    }

    /** What the game itself knows: the modern structure locator (the default answer of a chunk provider that has none of its own). */
    public ChunkPosition mcc$locateStructure(String name, int x, int y, int z) {
        if (name == null || !(mcc$liveLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) return null;
        String[] ids = switch (name) {
            case "Stronghold" -> new String[] {"stronghold"};
            case "Village" -> new String[] {"village_plains", "village_desert", "village_savanna", "village_snowy", "village_taiga"};
            case "Mineshaft" -> new String[] {"mineshaft", "mineshaft_mesa"};
            case "Temple" -> new String[] {"desert_pyramid", "jungle_pyramid", "swamp_hut", "igloo"};
            case "Fortress" -> new String[] {"fortress"};
            case "Monument" -> new String[] {"monument"};
            default -> new String[0];
        };
        try {
            var registry = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
            List<net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure>> holders = new ArrayList<>();
            for (String id : ids) {
                registry.getHolder(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.STRUCTURE,
                        new net.minecraft.resources.ResourceLocation("minecraft", id))).ifPresent(holders::add);
            }
            if (holders.isEmpty()) return null;
            var found = level.getChunkSource().getGenerator().findNearestMapStructure(level, net.minecraft.core.HolderSet.direct(holders), pos(x, y, z), 100, false);
            if (found == null) return null;
            BlockPos at = found.getFirst();
            return new ChunkPosition(at.getX(), legacyY(at.getY()), at.getZ());
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ helpers used by other shims

    public int mcc$maxBuildHeight() {
        LevelAccessor level = lvl();
        return level == null ? mcc$buildTop() : level.getMaxBuildHeight(); // a mod's own world (BlockRenderer6343's previews) has no level
    }

    public void mcc$playPlaceSound(Block block, int x, int y, int z) {
        playSoundEffect(x + 0.5, y + 0.5, z + 0.5, block.stepSound.getPlaceSound(), (block.stepSound.getVolume() + 1.0F) / 2.0F,
                block.stepSound.getPitch() * 0.8F);
    }

    public void mcc$dropXp(int x, int y, int z, int amount) {
        if (mcc$liveLevel() instanceof ServerLevel s && amount > 0) {
            net.minecraft.world.entity.ExperienceOrb.award(s, net.minecraft.world.phys.Vec3.atCenterOf(pos(x, y, z)), amount);
        }
    }

    @Override
    public String toString() {
        return "LegacyWorld{" + lvl() + "}";
    }

    /** Forge: chunks held loaded by chunk-loading tickets. */
    public com.google.common.collect.ImmutableSetMultimap<ChunkCoordIntPair, legacyconnector.v1_7_10.net.minecraftforge.common.ForgeChunkManager.Ticket> getPersistentChunks() {
        return legacyconnector.v1_7_10.net.minecraftforge.common.ForgeChunkManager.getPersistentChunksFor(this);
    }

    public GameRules getGameRules() {
        return GameRules.mcc$of(mcc$levelObject());
    }

    /** Whether any block overlapping the box has the given material (vanilla: water checks of items, entities). */
    public boolean isMaterialInBB(legacyconnector.v1_7_10.net.minecraft.util.AxisAlignedBB box,
            legacyconnector.v1_7_10.net.minecraft.block.material.Material material) {
        int x1 = (int) Math.floor(box.minX), x2 = (int) Math.floor(box.maxX + 1.0);
        int y1 = (int) Math.floor(box.minY), y2 = (int) Math.floor(box.maxY + 1.0);
        int z1 = (int) Math.floor(box.minZ), z2 = (int) Math.floor(box.maxZ + 1.0);
        for (int x = x1; x < x2; x++) {
            for (int y = y1; y < y2; y++) {
                for (int z = z1; z < z2; z++) {
                    var block = getBlock(x, y, z);
                    if (block != null && block.getMaterial() == material) return true;
                }
            }
        }
        return false;
    }

    /** Whether any block overlapping the box is a liquid. */
    public boolean isAnyLiquid(legacyconnector.v1_7_10.net.minecraft.util.AxisAlignedBB box) {
        int x1 = (int) Math.floor(box.minX), x2 = (int) Math.floor(box.maxX + 1.0);
        int y1 = (int) Math.floor(box.minY), y2 = (int) Math.floor(box.maxY + 1.0);
        int z1 = (int) Math.floor(box.minZ), z2 = (int) Math.floor(box.maxZ + 1.0);
        for (int x = x1; x < x2; x++) {
            for (int y = Math.max(mcc$buildBottom(), y1); y < y2; y++) {
                for (int z = z1; z < z2; z++) {
                    var block = getBlock(x, y, z);
                    if (block != null && block.getMaterial().isLiquid()) return true;
                }
            }
        }
        return false;
    }

    /** The calendar date (vanilla: the real clock; mods time-limit features by it). */
    public java.util.Calendar getCurrentDate() {
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.setTimeInMillis(System.currentTimeMillis());
        return calendar;
    }

    /**
     * 1.7.10's {@code func_147453_f} under its later MCP name (what translated mods call): tells the comparators beside the block, and
     * those behind a solid neighbour, that its output may have changed. Nothing else is notified. {@code TileEntity.markDirty} calls it
     * on every save; notifying all neighbours there made tiles that react to neighbour changes by saving (DragonAPI's redstone check,
     * then {@code syncAllData}) update each other in an endless chain that stalled the server.
     */
    public void updateNeighborsAboutBlockChange(int x, int y, int z, Block block) {
        func_147453_f(x, y, z, block);
    }

    public boolean restoringBlockSnapshots;

    public boolean updateLightByType(EnumSkyBlock type, int x, int y, int z) {
        LevelAccessor level = lvl();
        if (level instanceof Level live) dev.modding.legacyconnector.core.network.LightRecheck.check(live, pos(x, y, z));
        else if (level.getLightEngine() != null) level.getLightEngine().checkBlock(pos(x, y, z));
        return true;
    }

    public void setEntityState(Entity entity, byte state) {
        if (entity.mcc$entity != null && entity.mcc$entity.level() instanceof net.minecraft.server.level.ServerLevel server) {
            server.broadcastEntityEvent(entity.mcc$entity, state);
        }
    }

    /** Phantom: redirected to {@link #mcc$get$weatherEffects}. Mods add lightning to it directly (Mystcraft's lightning effect). */
    @Deprecated
    public List weatherEffects;
    private List mcc$weatherEffects;

    /** A list whose additions strike: 1.7.10 ticked and sent every entity in it. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static List mcc$get$weatherEffects(World w) {
        if (w.mcc$weatherEffects == null) {
            w.mcc$weatherEffects = new java.util.ArrayList() {
                @Override
                public boolean add(Object o) {
                    if (o instanceof Entity e) w.addWeatherEffect(e);
                    return true;
                }
            };
        }
        return w.mcc$weatherEffects;
    }

    /** Lightning a mod creates strikes as a modern lightning bolt (fire, damage, sound and flash included). */
    public boolean addWeatherEffect(Entity entity) {
        if (!(entity instanceof legacyconnector.v1_7_10.net.minecraft.entity.effect.EntityLightningBolt)
                || !(mcc$liveLevel() instanceof net.minecraft.server.level.ServerLevel level)) {
            return false;
        }
        var bolt = net.minecraft.world.entity.EntityType.LIGHTNING_BOLT.create(level);
        if (bolt == null) return false;
        bolt.moveTo(Entity.mcc$get$posX(entity), Entity.mcc$get$posY(entity), Entity.mcc$get$posZ(entity));
        // a mod's bolt with its own update (no fire, its own damage): the game only draws it, the mod's code runs the rest
        if (((legacyconnector.v1_7_10.net.minecraft.entity.effect.EntityLightningBolt) entity).mcc$ownUpdate()) {
            bolt.setVisualOnly(true);
            dev.modding.legacyconnector.v1_7_10.bridge.WeatherEffects1710.add(level, entity);
        }
        return level.addFreshEntity(bolt);
    }

    /** The legacy entity update; see {@link dev.modding.legacyconnector.core.EntityUpdates}. */
    public void updateEntityWithOptionalForce(Entity entity, boolean force) {
        if (entity != null) dev.modding.legacyconnector.core.EntityUpdates.tick(entity.mcc$entity, force);
    }

    /** The server counts its sleepers again (a mod that puts a player to bed or wakes him itself calls this for the night to pass); empty on a client. */
    public void updateAllPlayersSleepingFlag() {
        if (mcc$levelObject() instanceof net.minecraft.server.level.ServerLevel server) server.updateSleepingPlayerList();
    }

    public void onEntityRemoved(Entity entity) {
    }

    /** An entity joined the world: 1.7.10 told its world listeners; the modern level tracks entities itself (see {@link IWorldAccess}). */
    public void onEntityAdded(Entity entity) {
    }

    /**
     * Block-change notifications after a block was set ({@code setBlock} called this in Forge): clients with flag 2 (unless
     * flag 4 on a client world), neighbours with flag 1, and comparators reading the new block.
     */
    public void markAndNotifyBlock(int x, int y, int z, legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk chunk, Block oldBlock, Block newBlock,
            int flags) {
        if ((flags & 2) != 0 && (!isRemote || (flags & 4) == 0)) markBlockForUpdate(x, y, z);
        if (!isRemote && (flags & 1) != 0) {
            notifyBlockChange(x, y, z, oldBlock);
            if (newBlock != null && newBlock.hasComparatorInputOverride()) func_147453_f(x, y, z, newBlock);
        }
    }

    /**
     * A path for the entity to the block, at most {@code distance} blocks long, found by a ground navigator with the given door
     * and swimming abilities (water avoidance is the entity's own). Null for entities that cannot path (not mobs) or on clients.
     */
    public legacyconnector.v1_7_10.net.minecraft.pathfinding.PathEntity getEntityPathToXYZ(Entity entity, int x, int y, int z, float distance,
            boolean passOpenDoors, boolean openDoors, boolean avoidWater, boolean swim) {
        // a coremod that took this method over answers first
        Object[] hooked = dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesMobs.pathToXYZ(this, entity, x, y, z, distance, passOpenDoors, openDoors,
                avoidWater, swim);
        if (hooked != null) return (legacyconnector.v1_7_10.net.minecraft.pathfinding.PathEntity) hooked[0];
        return mcc$pathToXYZ(entity, x, y, z, distance, passOpenDoors, openDoors, avoidWater, swim);
    }

    /** The path search itself, without the coremod place (the shim's PathFinder calls this: a hook that took the world's method over builds one). */
    public legacyconnector.v1_7_10.net.minecraft.pathfinding.PathEntity mcc$pathToXYZ(Entity entity, int x, int y, int z, float distance,
            boolean passOpenDoors, boolean openDoors, boolean avoidWater, boolean swim) {
        if (entity == null || !(entity.mcc$entity instanceof net.minecraft.world.entity.Mob mob) || !(mob.level() instanceof ServerLevel level)) return null;
        var navigation = new net.minecraft.world.entity.ai.navigation.GroundPathNavigation(mob, level) {
            net.minecraft.world.level.pathfinder.Path mcc$find(BlockPos target, float range) {
                return createPath(java.util.Set.of(target), 8, false, 0, range);
            }
        };
        navigation.setCanPassDoors(passOpenDoors);
        navigation.setCanOpenDoors(openDoors);
        navigation.setCanFloat(swim);
        var path = navigation.mcc$find(new BlockPos(x, y, z), distance);
        return path == null ? null : new legacyconnector.v1_7_10.net.minecraft.pathfinding.PathEntity(path);
    }

    /**
     * Pushes the entity along the flow of the liquid of {@code material} it overlaps (vanilla: water currents); true if it
     * touches any. Vanilla liquids flow as the modern fluid does, mod liquids by their {@code velocityToAddToEntity}.
     */
    public boolean handleMaterialAcceleration(AxisAlignedBB box, legacyconnector.v1_7_10.net.minecraft.block.material.Material material, Entity entity) {
        int x1 = (int) Math.floor(box.minX), x2 = (int) Math.floor(box.maxX + 1.0D);
        int y1 = (int) Math.floor(box.minY), y2 = (int) Math.floor(box.maxY + 1.0D);
        int z1 = (int) Math.floor(box.minZ), z2 = (int) Math.floor(box.maxZ + 1.0D);
        if (!checkChunksExist(x1, y1, z1, x2, y2, z2)) return false;
        boolean inside = false;
        legacyconnector.v1_7_10.net.minecraft.util.Vec3 flow = legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(0.0D, 0.0D, 0.0D);
        for (int x = x1; x < x2; x++) {
            for (int y = y1; y < y2; y++) {
                for (int z = z1; z < z2; z++) {
                    Block block = getBlock(x, y, z);
                    if (block == null || block.getMaterial() != material) continue;
                    double surface = y + 1 - legacyconnector.v1_7_10.net.minecraft.block.BlockLiquid.getLiquidHeightPercent(getBlockMetadata(x, y, z));
                    if (y2 < surface) continue;
                    inside = true;
                    if (block.mcc$vanilla != null) {
                        BlockPos p = pos(x, y, z);
                        var fluid = lvl().getFluidState(p);
                        if (!fluid.isEmpty()) {
                            var v = fluid.getFlow(lvl(), p);
                            flow.xCoord += v.x;
                            flow.yCoord += v.y;
                            flow.zCoord += v.z;
                        }
                    } else {
                        block.velocityToAddToEntity(this, x, y, z, entity, flow);
                    }
                }
            }
        }
        boolean pushed = entity == null || entity.mcc$entity == null || entity.mcc$entity.isPushedByFluid();
        if (flow.lengthVector() > 0.0D && pushed && entity != null) {
            flow = flow.normalize();
            Entity.mcc$set$motionX(entity, Entity.mcc$get$motionX(entity) + flow.xCoord * 0.014D);
            Entity.mcc$set$motionY(entity, Entity.mcc$get$motionY(entity) + flow.yCoord * 0.014D);
            Entity.mcc$set$motionZ(entity, Entity.mcc$get$motionZ(entity) + flow.zCoord * 0.014D);
        }
        return inside;
    }

    /**
     * The view distance in chunks (1.7.10's func_152379_p, abstract there): the server's view distance on a server world, the client's
     * render distance on a client world. Mods call it by reflection to size work done around players.
     */
    protected int getRenderDistanceChunks() {
        if (mcc$liveLevel() instanceof ServerLevel s) return s.getServer().getPlayerList().getViewDistance();
        if (isRemote) return legacyconnector.v1_7_10.net.minecraft.client.settings.GameSettings.mcc$get$renderDistanceChunks(null);
        return 8;
    }

    /**
     * 1.7.10 put the tile entity on the world's ticking list. A mod that moves a block with its tile entity sets the block at the new place
     * (which makes a fresh tile entity there), gives its own tile entity the new coordinates and adds it here, so the moved one, with its
     * state, kept ticking. The layer ticks a tile entity through the block entity at its position: the moved one replaces an empty slot or
     * a tile entity of its own class there (a fresh copy), and so is also the one saved. A tile entity of another class there is kept.
     */
    public void addTileEntity(legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntity tile) {
        if (tile == null || tile.isInvalid()) return;
        BlockPos p = pos(tile.xCoord, tile.yCoord, tile.zCoord);
        if (outsideRegion(p) || lvl().isOutsideBuildHeight(p)) return;
        if (tile.worldObj == null) tile.worldObj = this;
        legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntity there = TileEntityBridge.legacyAt(this, p);
        if (there == tile) {
            // in the world already: 1.7.10 only put it (back) into the ticking list
            if (tile.mcc$unlisted) mcc$get$loadedTileEntityList(this).add(tile);
            return;
        }
        if (there == null || there.getClass() == tile.getClass()) TileEntityBridge.setAt(this, p, tile);
    }

    public int getBlockLightOpacity(int x, int y, int z) {
        return getBlock(x, y, z).getLightOpacity(this, x, y, z);
    }

    public float getCelestialAngleRadians(float partial) {
        return getCelestialAngle(partial) * (float) Math.PI * 2.0F;
    }

    public boolean isAABBInMaterial(AxisAlignedBB box, legacyconnector.v1_7_10.net.minecraft.block.material.Material material) {
        int x0 = (int) Math.floor(box.minX);
        int x1 = (int) Math.floor(box.maxX + 1.0D);
        int y0 = (int) Math.floor(box.minY);
        int y1 = (int) Math.floor(box.maxY + 1.0D);
        int z0 = (int) Math.floor(box.minZ);
        int z1 = (int) Math.floor(box.maxZ + 1.0D);
        for (int x = x0; x < x1; x++) {
            for (int y = y0; y < y1; y++) {
                for (int z = z0; z < z1; z++) {
                    if (getBlock(x, y, z).getMaterial() != material) continue;
                    int meta = getBlockMetadata(x, y, z); // a flowing liquid does not fill its block
                    if (y + 1 - (meta < 8 ? meta / 8.0D : 0.0D) >= box.minY) return true;
                }
            }
        }
        return false;
    }

    public java.util.List func_147461_a(AxisAlignedBB box) {
        return getCollidingBoundingBoxes(null, box);
    }

    /** The scheduled block updates of the chunk (and two blocks around it), optionally removing them; null when there are none. */
    public java.util.List getPendingBlockUpdates(legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk chunk, boolean remove) {
        if (chunk == null) return null;
        int x1 = (chunk.xPosition << 4) - 2, z1 = (chunk.zPosition << 4) - 2;
        // the whole height of the column: modern worlds reach below 0 and above 255
        return func_147491_a(new legacyconnector.v1_7_10.net.minecraft.world.gen.structure.StructureBoundingBox(x1, -4096, z1, x1 + 18, 4096, z1 + 18), remove);
    }

    /**
     * The scheduled block updates inside the box (x and z exclusive of the maximum), as {@link NextTickListEntry}s with their due time and
     * priority; with {@code remove} they are taken off the schedule (a mod moving the blocks schedules them again). Null when there are none.
     */
    public java.util.List func_147491_a(legacyconnector.v1_7_10.net.minecraft.world.gen.structure.StructureBoundingBox box, boolean remove) {
        if (box == null || !(mcc$liveLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) return null;
        java.util.List<NextTickListEntry> out = new ArrayList<>();
        for (int cx = box.minX >> 4; cx <= (box.maxX - 1) >> 4; cx++) {
            for (int cz = box.minZ >> 4; cz <= (box.maxZ - 1) >> 4; cz++) {
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null || !(chunk.getBlockTicks() instanceof net.minecraft.world.ticks.LevelChunkTicks<net.minecraft.world.level.block.Block> ticks)) continue;
                ticks.getAll().forEach(t -> {
                    BlockPos p = t.pos();
                    if (p.getX() < box.minX || p.getX() >= box.maxX || p.getZ() < box.minZ || p.getZ() >= box.maxZ) return;
                    if (p.getY() < box.minY || p.getY() > box.maxY) return;
                    var entry = new NextTickListEntry(p.getX(), p.getY(), p.getZ(), BlockBridge.legacyBlock(t.type().defaultBlockState()));
                    entry.setScheduledTime(t.triggerTick());
                    entry.setPriority(t.priority().getValue());
                    out.add(entry);
                });
            }
        }
        if (out.isEmpty()) return null;
        if (remove) {
            level.getBlockTicks().clearArea(new net.minecraft.world.level.levelgen.structure.BoundingBox(box.minX, Math.max(level.getMinBuildHeight(), box.minY),
                    box.minZ, box.maxX - 1, Math.min(level.getMaxBuildHeight(), box.maxY), box.maxZ - 1));
        }
        return out;
    }

    /** Whether snow may settle here; the dimension's provider decides (by default {@link #canSnowAtBody}). */
    public boolean canSnowAt(int x, int y, int z, boolean checkLight) {
        return mcc$get$provider(this).canSnowAt(x, y, z, checkLight);
    }

    /** Whether still water here freezes (any water, not only at a shore). */
    public boolean isBlockFreezable(int x, int y, int z) {
        return canBlockFreeze(x, y, z, false);
    }

    public int getSkyBlockTypeBrightness(EnumSkyBlock type, int x, int y, int z) {
        if (type == EnumSkyBlock.Sky) return getSavedLightValue(type, x, y, z);
        LevelAccessor level = lvl();
        BlockPos p = pos(x, y, z);
        int light = level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, p);
        // Enchanting tables gained level 7 emission in 1.17. Keep the modern light engine
        // intact, but exclude that source from legacy light queries, including its spill.
        return light > 0 && light <= 7 && mcc$tableLightOnly(level, p, light) ? 0 : light;
    }

    private static boolean mcc$tableLightOnly(LevelAccessor level, BlockPos p, int light) {
        if (!level.hasChunkAt(p)) return false;
        BlockState state = level.getBlockState(p);
        if (light == 7) return state.is(net.minecraft.world.level.block.Blocks.ENCHANTING_TABLE);
        if (state.getLightEmission(level, p) >= light) return false;
        boolean found = false;
        for (int side = 0; side < 6; side++) {
            BlockPos next = p.relative(Direction.from3DDataValue(side));
            int brighter = level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, next);
            if (brighter <= light) continue;
            if (brighter > 7 || !mcc$tableLightOnly(level, next, brighter)) return false;
            found = true;
        }
        return found;
    }

    /** Shows the cracks of a block being broken (progress 0-9, anything else takes them away) to everyone near but the breaker with that entity id. */
    public void destroyBlockInWorldPartially(int breakerId, int x, int y, int z, int progress) {
        Level level = mcc$liveLevel();
        if (level != null) level.destroyBlockProgress(breakerId, pos(x, y, z), progress);
    }

    /** Plays the record of that song name at the position (null or empty stops it), as the client's RenderGlobal did. */
    public void playRecord(String name, int x, int y, int z) {
        if (name == null || name.isEmpty()) {
            if (isRemote) dev.modding.legacyconnector.v1_7_10.client.NamedRecords.play(null, x, y, z);
            playAuxSFX(1005, x, y, z, 0);
            return;
        }
        var disc = legacyconnector.v1_7_10.net.minecraft.item.ItemRecord.getRecord(name.startsWith("records.") ? name.substring(8) : name);
        if (disc != null) {
            if (isRemote) dev.modding.legacyconnector.v1_7_10.client.NamedRecords.play(null, x, y, z);
            playAuxSFX(1005, x, y, z, legacyconnector.v1_7_10.net.minecraft.item.Item.getIdFromItem(disc));
        } else if (isRemote) {
            // no disc of that name: 1.7.10's client renderer played the name itself as a sound event
            dev.modding.legacyconnector.v1_7_10.client.NamedRecords.play(name, x, y, z);
        }
    }

    /** How full the moon is (1 full .. 0 new), vanilla's per-phase table. */
    public float getCurrentMoonPhaseFactor() {
        return net.minecraft.world.level.dimension.DimensionType.MOON_BRIGHTNESS_PER_PHASE[Math.floorMod(getMoonPhase(), 8)];
    }

    /** Forge's overridable body of {@link #getCurrentMoonPhaseFactor} (dimensions' providers can change the moon). */
    public float getCurrentMoonPhaseFactorBody() {
        return getCurrentMoonPhaseFactor();
    }

    /**
     * The share of sample points of the box that see {@code origin} without a block in between, as 1.7.10 counted the exposure of an
     * entity to an explosion (mods' own explosions, grenades and blasts scale their damage and push by it: through a wall the
     * answer is 0, behind cover it is partial).
     */
    public float getBlockDensity(legacyconnector.v1_7_10.net.minecraft.util.Vec3 origin, AxisAlignedBB box) {
        if (origin == null || box == null) return 1.0F;
        double stepX = 1.0D / ((box.maxX - box.minX) * 2.0D + 1.0D);
        double stepY = 1.0D / ((box.maxY - box.minY) * 2.0D + 1.0D);
        double stepZ = 1.0D / ((box.maxZ - box.minZ) * 2.0D + 1.0D);
        if (stepX < 0.0D || stepY < 0.0D || stepZ < 0.0D) return 0.0F;
        int seen = 0;
        int total = 0;
        for (float fx = 0.0F; fx <= 1.0F; fx = (float) (fx + stepX)) {
            for (float fy = 0.0F; fy <= 1.0F; fy = (float) (fy + stepY)) {
                for (float fz = 0.0F; fz <= 1.0F; fz = (float) (fz + stepZ)) {
                    double x = box.minX + (box.maxX - box.minX) * fx;
                    double y = box.minY + (box.maxY - box.minY) * fy;
                    double z = box.minZ + (box.maxZ - box.minZ) * fz;
                    if (rayTraceBlocks(legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(x, y, z), origin, false, true, false) == null) seen++;
                    total++;
                }
            }
        }
        return total == 0 ? 1.0F : (float) seen / (float) total;
    }

    public void makeFireworks(double x, double y, double z, double motionX, double motionY, double motionZ, legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound tag) {
        if (!isRemote) return;
        net.minecraft.nbt.CompoundTag fireworks = tag == null ? new net.minecraft.nbt.CompoundTag() : tag.mcc$modern();
        if (lvl() instanceof net.minecraft.world.level.Level level) level.createFireworks(x, y, z, motionX, motionY, motionZ, fireworks);
    }

    /** Whether any fluid block is inside the box (vanilla's func_147470_e). */
    public boolean func_147470_e(legacyconnector.v1_7_10.net.minecraft.util.AxisAlignedBB box) {
        return isAnyLiquid(box);
    }

    /** Sets the light level stored for a block position; the modern engine computes light itself, so this does nothing. */
    public void setLightValue(EnumSkyBlock type, int x, int y, int z, int value) {
    }

    /** The local difficulty at the point ({@link #func_147473_B} of its block). */
    public float getTensionFactorForBlock(double x, double y, double z) {
        return func_147473_B((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    // Members125 batch 1: members of Minecraft 1.2.5's World that 1.3 renamed or moved (the loader names them mcc125$<Feather name>)

    /** 1.2.5 {@code World.getEntity(id)} (1.3: {@code getEntityByID}). */
    public Entity mcc125$getEntity(int id) {
        return getEntityByID(id);
    }

    /** 1.2.5 {@code World.getMoonPhase(partialTicks)}: the phase 0 to 7 (the modern level answers the phase of the current day). */
    public int getMoonPhase(float partialTicks) {
        return getMoonPhase();
    }

    /** Phantom field {@code World.isNew} (1.2.5 {@code isNewWorld}): true while the world was created in this session (its first minute). */
    public static boolean mcc$get$mcc125$isNew(World w) {
        return w.getTotalWorldTime() < 1200L;
    }

    public static void mcc$set$mcc125$isNew(World w, boolean v) {
    }

    /** 1.2.5 {@code World.isSolidRender(x, y, z)} (Feather name; {@code isBlockOpaqueCube}): the block there is a full opaque cube. */
    public boolean mcc125$isSolidRender(int x, int y, int z) {
        Block block = getBlock(x, y, z);
        return block != null && block.isOpaqueCube();
    }

    private int mcc$lastSaveTime;

    /**
     * Phantom field {@code lastSaveTime} (1.2.5's autosave countdown of a world: mods push it forward so the world does not save while a sleep fast-forwards the clock). The modern server
     * autosaves on its own schedule that a mod cannot move, so the value is kept per world and has no other effect.
     */
    public static int mcc$get$mcc125$lastSaveTime(World w) {
        return w.mcc$lastSaveTime;
    }

    public static void mcc$set$mcc125$lastSaveTime(World w, int v) {
        w.mcc$lastSaveTime = v;
    }

    /** 1.2.5 {@code World.save(flush, progress)}: saves the world's chunks and level data of a server world; a client world has nothing to save. */
    public void mcc125$save(boolean flush, legacyconnector.v1_7_10.net.minecraft.util.IProgressUpdate progress) {
        if (this instanceof WorldServer server) server.saveAllChunks(flush, progress);
    }

    /** 1.2.5 {@code World.forceSave(progress)}: a full save (the 1.2.5 {@code save(true, progress)}). */
    public void mcc125$forceSave(legacyconnector.v1_7_10.net.minecraft.util.IProgressUpdate progress) {
        mcc125$save(true, progress);
    }

    // members of Minecraft 1.0's and 1.1's World (named mcc125$<Feather name> like 1.2.5's)

    /** 1.0 to 1.2.5 {@code isBlockProvidingPowerTo} as a boolean (1.3 made it a strength). */
    public boolean mcc125$hasDirectSignal(int x, int y, int z, int side) {
        return isBlockProvidingPowerTo(x, y, z, side) > 0;
    }

    /** 1.0 and 1.1 {@code getWorldChunkManager}. */
    public legacyconnector.v1_7_10.net.minecraft.world.biome.WorldChunkManager mcc125$getBiomeSource() {
        return getWorldChunkManager();
    }

    /** 1.0 and 1.1 {@code isAirBlock}. */
    public boolean mcc125$isAir(int x, int y, int z) {
        return isAirBlock(x, y, z);
    }

    /** Phantom field {@code height} (1.0 and 1.1 {@code worldHeight}): the build height; those releases kept it per world, a mod cannot change it here. */
    public static int mcc$get$mcc125$height(World w) {
        return w.getHeight();
    }

    public static void mcc$set$mcc125$height(World w, int v) {
    }

    /** Phantom field {@code maxY} (1.0 and 1.1 {@code worldMaxY}): the highest block position. */
    public static int mcc$get$mcc125$maxY(World w) {
        return w.getHeight() - 1;
    }

    public static void mcc$set$mcc125$maxY(World w, int v) {
    }

    /** 1.0 and 1.1 {@code getPathToEntity}: without the door and water options 1.2 added. */
    public legacyconnector.v1_7_10.net.minecraft.pathfinding.PathEntity mcc125$findPath(Entity entity, Entity target, float distance) {
        return getPathEntityToEntity(entity, target, distance, true, false, false, true);
    }

    /** 1.0 and 1.1 {@code getEntityPathToXYZ}: without the door and water options 1.2 added. */
    public legacyconnector.v1_7_10.net.minecraft.pathfinding.PathEntity mcc125$findPath(Entity entity, int x, int y, int z, float distance) {
        return getEntityPathToXYZ(entity, x, y, z, distance, true, false, false, true);
    }

    /** 1.0 to 1.2.5 {@code scheduleLightingUpdate(type, x1, y1, z1, x2, y2, z2)}: recomputes the light of a box (an area over 32768 blocks is left to the light engine). */
    public void mcc125$updateLight(EnumSkyBlock type, int x1, int y1, int z1, int x2, int y2, int z2) {
        long volume = Math.max(0L, (long) x2 - x1 + 1) * Math.max(0L, (long) y2 - y1 + 1) * Math.max(0L, (long) z2 - z1 + 1);
        if (volume == 0 || volume > 32768) return;
        for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) for (int y = y1; y <= y2; y++) updateLightByType(type, x, y, z);
    }

    /** 1.0 and 1.1 {@code setSpawnPoint(coordinates)}. */
    public void mcc125$setSpawnPoint(ChunkCoordinates spawn) {
        if (spawn != null) setSpawnLocation(spawn.posX, spawn.posY, spawn.posZ);
    }
}
