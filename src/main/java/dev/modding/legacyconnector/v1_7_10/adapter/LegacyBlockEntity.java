package dev.modding.legacyconnector.v1_7_10.adapter;

import legacyconnector.v1_7_10.net.minecraft.block.Block;
import legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound;
import legacyconnector.v1_7_10.net.minecraft.network.NetworkManager;
import legacyconnector.v1_7_10.net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntity;
import legacyconnector.v1_7_10.net.minecraft.world.World;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import dev.modding.legacyconnector.v1_7_10.bridge.TileEntityBridge;
import org.slf4j.LoggerFactory;

/**
 * Modern block entity hosting a 1.7.10 {@link TileEntity}. Persists the legacy NBT verbatim under {@code "legacy"},
 * so the legacy tile entity sees exactly the data it wrote, and forwards ticking and description packets.
 */
public class LegacyBlockEntity extends BlockEntity implements dev.modding.legacyconnector.core.perf.StaticTickers.Host {
    private TileEntity legacy;
    private CompoundTag pending;
    private boolean tickFailed;

    public LegacyBlockEntity(BlockPos pos, BlockState state) {
        super(TileEntityBridge.type(), pos, state);
    }

    /** Read-only lookup: do not create a tile or consume pending NBT on another thread. */
    public TileEntity existingLegacy() {
        return legacy;
    }

    /** The legacy tile entity, created on first use (legacy createTileEntity may need the world). */
    public TileEntity legacy() {
        return legacy(null);
    }

    /** As {@link #legacy()}; {@code fallback} is the world to create the tile entity in while this block entity has no level yet (world generation). */
    public TileEntity legacy(World fallback) {
        if (legacy == null && !createFailed) {
            try {
                CompoundTag saved = null;
                if (pending != null) {
                    // the object a generator set up before this chunk was written mid-generation (GenerationTiles), else from the saved data
                    net.minecraft.world.level.Level in = level != null ? level
                            : fallback != null && fallback.mcc$level() instanceof net.minecraft.server.level.WorldGenRegion r ? r.getLevel() : null;
                    TileEntity kept = in == null ? null : GenerationTiles.take(in, worldPosition, pending.getString("id"));
                    if (kept == null && level instanceof net.minecraft.server.level.ServerLevel server && server.getServer().isSameThread()) {
                        // A hosted tile may rebuild its network in readFromNBT. Publish it before it looks up its own position.
                        legacy = TileEntityBridge.create(pending.getString("id"));
                        if (legacy != null) saved = pending;
                    } else {
                        legacy = kept != null ? kept : TileEntityBridge.createAndLoad(new NBTTagCompound(pending));
                    }
                }
                if (legacy == null && (level != null || fallback != null)) {
                    Block block = (Block) ((LegacyBlockAdapter) getBlockState().getBlock()).legacy();
                    if (!block.hasTileEntity(LegacyBlockAdapter.metaOf(getBlockState()))) return null;
                    legacy = block.createTileEntity(level != null ? World.mcc$wrap(level) : fallback, LegacyBlockAdapter.metaOf(getBlockState()));
                }
                if (legacy != null) attach(legacy, saved);
                pending = null;
            } catch (RuntimeException | LinkageError | AssertionError e) {
                // A tile entity that cannot be created must not take the server down (this runs while chunks are sent
                // and saved): the block stays, without its tile entity.
                createFailed = true;
                legacy = null;
                Object block = getBlockState().getBlock() instanceof LegacyBlockAdapter a ? a.legacy() : getBlockState().getBlock();
                if (CREATE_FAILURES.add(block.getClass().getName())) {
                    org.slf4j.LoggerFactory.getLogger("LegacyConnector/TileEntities").error("Legacy tile entity of {} could not be created; such blocks have none",
                            block.getClass().getName(), e);
                }
            }
        }
        return legacy;
    }

    private static final java.util.Set<String> CREATE_FAILURES = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private boolean createFailed;
    private boolean chunkUnloading;

    /** Whether creating the legacy tile entity threw (as opposed to the block having none for this metadata). */
    public boolean createFailed() {
        return createFailed;
    }

    /**
     * 1.7.10's Chunk.setBlock: when the metadata of the block changes, the tile entity is dropped if it asks to be refreshed, and the
     * block creates the one for the new metadata on next access (a table becoming a research table gets a TileResearchTable).
     */
    public void refreshForMeta(int oldMeta, int newMeta) {
        if (legacy == null || oldMeta == newMeta) return;
        // Minecraft 1.4.7 and older never recreated a tile entity for a metadata change (Railcraft's client track lost its kind when
        // the rail turned, and drew as plain track until the chunk was sent again)
        if (dev.modding.legacyconnector.v1_7_10.gui.LegacyMenu.isPreDragEraClass(legacy.getClass())) return;
        boolean refresh;
        try {
            Block block = (Block) ((LegacyBlockAdapter) getBlockState().getBlock()).legacy();
            refresh = legacy.shouldRefresh(block, block, oldMeta, newMeta, legacy.worldObj, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ());
        } catch (RuntimeException | LinkageError e) {
            refresh = false;
        }
        if (!refresh) return;
        invalidateLegacy(legacy);
        legacy = null;
        HOSTS.changed(level);
        pending = null;
        createFailed = false;
        tickerMayChange();
    }

    /** Client: a metadata change from the server is 1.7.10's client-side setBlock, which refreshes the tile entity as on the server. */
    @Override
    public void setBlockState(BlockState state) {
        BlockState old = getBlockState();
        super.setBlockState(state);
        // the same legacy block: one modern block, or two flattened subtype blocks of it (a metadata change across subtypes)
        boolean sameLegacyBlock = old.getBlock() instanceof LegacyBlockAdapter && LegacyBlockAdapter.sameFamily(old.getBlock(), state.getBlock());
        int oldMeta = LegacyBlockAdapter.metaOf(old), newMeta = LegacyBlockAdapter.metaOf(state);
        if (level != null && level.isClientSide && sameLegacyBlock) {
            refreshForMeta(oldMeta, newMeta);
        }
        // 1.7.10's Chunk.setBlockMetadata told a kept tile entity its new metadata (updateContainingBlockInfo, blockMetadata = meta);
        // a cached getBlockMetadata() otherwise stays at the value read first. Witchery's fume funnel caches 0 before its facing
        // is set on placement and never draws the pipes to the oven beside it.
        if (legacy != null && sameLegacyBlock && oldMeta != newMeta) {
            try {
                legacy.updateContainingBlockInfo();
            } catch (RuntimeException | LinkageError ignored) {
                // a mod's override that needs more world than it has here
            }
            legacy.blockMetadata = newMeta;

        }
    }

    public void replaceLegacy(TileEntity te) {
        if (legacy != null) invalidateLegacy(legacy);
        legacy = te;
        if (te != null) attach(te, null);
        setChanged();
        tickerMayChange();
    }

    private void attach(TileEntity te, CompoundTag saved) {
        // IC2 saves physical slots with a nine-column stride. Once attached, InvSlotReactor interprets
        // those indices as the visible chamber layout instead. Restore before setWorldObj as in 1.7.10.
        if (saved != null && te.getClass().getName().equals("ic2.core.block.reactor.tileentity.TileEntityNuclearReactorElectric")) {
            te.readFromNBT(new NBTTagCompound(saved));
            saved = null;
        }
        te.mcc$host = this;
        te.mcc$unlisted = false; // a tile entity set into the world is in its list again
        HOSTS.changed(level);
        te.xCoord = worldPosition.getX();
        te.yCoord = worldPosition.getY();
        te.zCoord = worldPosition.getZ();
        try {
            if (level != null) te.setWorldObj(World.mcc$wrap(level));
        } catch (RuntimeException | LinkageError e) {
            // setWorldObj runs mod code (MineFactory Reloaded's grinder builds a fake WorldServer there; a missing constructor was a
            // NoSuchMethodError raised while saving a chunk and took the whole server down): the tile entity keeps running without it
            if (CREATE_FAILURES.add("setWorldObj:" + te.getClass().getName())) {
                LoggerFactory.getLogger("LegacyConnector/TileEntity").error("Legacy tile entity {} failed in setWorldObj()", te.getClass().getName(), e);
            }
        }
        if (saved != null) te.readFromNBT(new NBTTagCompound(saved));
        try {
            te.validate();
        } catch (RuntimeException | LinkageError e) {
            // e.g. multiblock registration using an API this world view lacks: the tile entity still exists and ticks.
            if (CREATE_FAILURES.add("validate:" + te.getClass().getName())) {
                LoggerFactory.getLogger("LegacyConnector/TileEntity").error("Legacy tile entity {} failed in validate()", te.getClass().getName(), e);
            }
        }
        try {
            te.cofh_validate();
        } catch (RuntimeException | LinkageError e) {
            if (CREATE_FAILURES.add("cofh_validate:" + te.getClass().getName())) {
                LoggerFactory.getLogger("LegacyConnector/TileEntity").error("Legacy tile entity {} failed in cofh_validate()", te.getClass().getName(), e);
            }
        }
    }

    /** {@code invalidate()}, then the hook CoFH Core's patched world called when a tile entity left its list. */
    private static void invalidateLegacy(TileEntity te) {
        te.invalidate();
        try {
            te.cofh_invalidate();
        } catch (RuntimeException | LinkageError e) {
            if (CREATE_FAILURES.add("cofh_invalidate:" + te.getClass().getName())) {
                LoggerFactory.getLogger("LegacyConnector/TileEntity").error("Legacy tile entity {} failed in cofh_invalidate()", te.getClass().getName(), e);
            }
        }
    }

    @Override
    public void setLevel(Level level) {
        if (this.level != null && this.level != level) HOSTS.remove(this.level, this);
        super.setLevel(level);
        HOSTS.add(level, this);
        if (legacy != null) {
            GenerationTiles.forget(level, worldPosition, legacy);
            legacy.setWorldObj(World.mcc$wrap(level));
        }
        if (level instanceof net.minecraft.server.level.ServerLevel) {
            listenForSaves();
        }
    }

    // ------------------------------------------------------------------ saving

    /** The hosts by level, both sides (removed when the host is removed or its chunk unloads). */
    private static final dev.modding.legacyconnector.core.HostedTiles<LegacyBlockEntity> HOSTS = new dev.modding.legacyconnector.core.HostedTiles<>();
    private static boolean listening;

    /**
     * 1.4.7 to 1.7.10 saved a chunk whenever it was "modified" or held entities and a player was around (Chunk.needsSaving), and most tile entities never
     * called markDirty when a field of theirs changed (an engine's heat, a conduit's liquid, a machine's progress): their state reached the disk with the
     * regular chunk save. A modern chunk is written only when something set it unsaved, so those tile entities lost everything since their chunk was last
     * dirtied. Before a level or a chunk is written, the chunks that hold a live legacy tile entity are therefore marked unsaved.
     */
    private static synchronized void listenForSaves() {
        if (listening) return;
        listening = true;
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.event.level.LevelEvent.Save e) -> {
            if (e.getLevel() instanceof net.minecraft.server.level.ServerLevel sl) markChunksUnsaved(sl);
        });
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.event.level.ChunkEvent.Unload e) -> {
            if (e.getChunk() instanceof net.minecraft.world.level.chunk.LevelChunk chunk && !chunk.getLevel().isClientSide) {
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (be instanceof LegacyBlockEntity host && host.legacy != null) {
                        chunk.setUnsaved(true);
                        break;
                    }
                }
            }
        });
    }

    private static void markChunksUnsaved(net.minecraft.server.level.ServerLevel level) {
        for (LegacyBlockEntity be : HOSTS.hosts(level, h -> h.level == level && !h.isRemoved() && h.legacy != null)) {
            net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunkSource().getChunkNow(be.worldPosition.getX() >> 4, be.worldPosition.getZ() >> 4);
            if (chunk != null) chunk.setUnsaved(true);
        }
    }

    private static final java.util.Map<Class<?>, Boolean> UPDATES = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * IndustrialCraft 2's tile entities return false from {@code canUpdate()} (final) and still do all their work in an
     * {@code updateEntity()} that 1.7.10's world called for them: not a single IC2 machine or generator ran. A tile that
     * overrides {@code updateEntity} outside the shim ticks whatever {@code canUpdate()} says; the default one is empty.
     */
    private static boolean overridesUpdate(Class<?> type) {
        return UPDATES.computeIfAbsent(type, c -> {
            for (Class<?> k = c; k != null && !k.getName().startsWith("legacyconnector."); k = k.getSuperclass()) {
                try {
                    k.getDeclaredMethod("updateEntity");
                    return true;
                } catch (NoSuchMethodException ignored) {
                    // keep looking up the hierarchy
                } catch (LinkageError e) {
                    return false;
                }
            }
            return false;
        });
    }

    // ------------------------------------------------------------------ perf.staticTileEntities

    /** Whether {@link #tickedTile} ticks; decided once per tile entity, as 1.7.10 decided when it added the tile entity to the world. */
    private boolean tileTicks;
    /** The tile entity {@link #tileTicks} was decided for (null: not yet). */
    private TileEntity tickedTile;
    /** The chunk was told to drop this host's ticker. */
    private boolean tickerDropped;

    /** Classes whose {@code updateEntity()} is the shim's empty TileEntity one: ticking them did nothing in 1.7.10 either. */
    private static final ClassValue<Boolean> EMPTY_UPDATE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("updateEntity").getDeclaringClass() == TileEntity.class;
            } catch (NoSuchMethodException | LinkageError | SecurityException e) {
                return false;
            }
        }
    };

    /** Whether 1.7.10 would have ticked this tile entity at all (Forge's canUpdate(), or the IC2 rule of {@link #overridesUpdate}). */
    private static boolean ticks(TileEntity te) {
        if (te.mcc$unlisted || EMPTY_UPDATE.get(te.getClass())) return false;
        try {
            return te.canUpdate() || te.mcc$modTicked || !clientSide(te) && overridesUpdate(te.getClass());
        } catch (RuntimeException | LinkageError e) {
            return true;
        }
    }

    /**
     * A tile entity on the client: the world there ticks only what asked for it ({@code canUpdate()}, or the mod adding it to the
     * world's list). IC2's tiles only ask on the server; ticking the client copies made them simulate on their own (their GUI energy
     * and a generator's active flag drifted away from the server's, which only sends changes).
     */
    private static boolean clientSide(TileEntity te) {
        return te.mcc$host != null && te.mcc$host.getLevel() != null && te.mcc$host.getLevel().isClientSide;
    }

    /** The mod added the tile entity to the world's ticking list (a ticker dropped for it is restored) or took it out. */
    public void mcc$tickingChanged() {
        tickedTile = null;
        HOSTS.changed(level);
        tickerMayChange();
    }

    /** Whether 1.7.10's world had the tile entity in its list: Forge added those that ask for updates, a mod may add or remove any. */
    private static boolean listed(TileEntity te) {
        if (te.mcc$unlisted) return false;
        try {
            return te.mcc$modTicked || te.canUpdate();
        } catch (RuntimeException | LinkageError e) {
            return true;
        }
    }

    /** The list of the level's ticked tile entities, for {@code World.loadedTileEntityList}. */
    public static dev.modding.legacyconnector.v1_7_10.bridge.LoadedTiles1710 mcc$listOf(Level level) {
        return new dev.modding.legacyconnector.v1_7_10.bridge.LoadedTiles1710(new Listing(new java.lang.ref.WeakReference<>(level)));
    }

    /** All loaded legacy tile entities of the level inside the box (inclusive corners), ticking or not. */
    public static java.util.List<TileEntity> mcc$inBox(Level level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        return tiles(level, HOSTS.hosts(level, h -> {
            BlockPos p = h.worldPosition;
            return p.getX() >= minX && p.getX() <= maxX && p.getY() >= minY && p.getY() <= maxY && p.getZ() >= minZ && p.getZ() <= maxZ;
        }), dev.modding.legacyconnector.core.EntityUpdates.onOwnThread(level));
    }

    /** The tile entities of the hosts; {@code create} (the level's own thread only) makes those of loaded chunks that nothing has asked for yet. */
    private static java.util.List<TileEntity> tiles(Level level, java.util.List<LegacyBlockEntity> hosts, boolean create) {
        java.util.List<TileEntity> out = new java.util.ArrayList<>(hosts.size());
        for (LegacyBlockEntity host : hosts) {
            if (host.isRemoved() || host.level != level) continue;
            TileEntity te = host.legacy;
            // a client also holds hosts made for drawing an item: only those a chunk holds are in the world
            if (create && (te == null || level.isClientSide)) {
                if (!dev.modding.legacyconnector.core.HostedTiles.inChunk(level, host)) continue;
                te = host.legacy();
            }
            if (te != null && !te.isInvalid()) out.add(te);
        }
        return out;
    }

    private record Listing(java.lang.ref.WeakReference<Level> of) implements dev.modding.legacyconnector.v1_7_10.bridge.LoadedTiles1710.Source {
        @Override
        public long version() {
            Level level = of.get();
            // once a second as well: canUpdate() of a tile entity may answer differently later, a chunk may have finished loading
            return level == null ? 0 : (level.getGameTime() / 20 << 32) ^ HOSTS.changes(level);
        }

        @Override
        public boolean mayCreate() {
            Level level = of.get();
            return level != null && dev.modding.legacyconnector.core.EntityUpdates.onOwnThread(level);
        }

        @Override
        public java.util.List<TileEntity> tiles(boolean create) {
            Level level = of.get();
            if (level == null) return java.util.List.of();
            java.util.List<TileEntity> out = LegacyBlockEntity.tiles(level, HOSTS.hosts(level), create);
            out.removeIf(te -> !listed(te));
            return out;
        }

        @Override
        public boolean lists(TileEntity te) {
            return te.mcc$host instanceof LegacyBlockEntity host && host.legacy == te && !host.isRemoved() && host.level != null && host.level == of.get()
                    && !te.isInvalid() && listed(te);
        }

        @Override
        public void list(TileEntity te, boolean on) {
            te.mcc$modTicked = on;
            te.mcc$unlisted = !on;
            if (te.mcc$host instanceof LegacyBlockEntity host) host.mcc$tickingChanged();
        }
    }

    @Override
    public boolean legacyconnector$isStatic() {
        if (tickFailed) return true; // crashed while ticking: never ticks again
        if (createFailed && legacy == null) return true; // no tile entity will ever be made (until the metadata changes)
        return legacy != null && legacy == tickedTile && !tileTicks;
    }

    /** The tile entity changed: a ticker dropped for the old one is restored (the chunk asks {@link #legacyconnector$isStatic} again). */
    private void tickerMayChange() {
        if (tickerDropped && !legacyconnector$isStatic()) {
            tickerDropped = false;
            dev.modding.legacyconnector.core.perf.StaticTickers.refresh(this);
        }
    }

    private void dropTicker() {
        if (tickerDropped) return;
        tickerDropped = true;
        dev.modding.legacyconnector.core.perf.StaticTickers.refresh(this);
    }

    void tick() {
        if (tickFailed || dev.modding.legacyconnector.core.VirtualLevels.skipTick(level)) return;
        if (dev.modding.legacyconnector.core.perf.Perf.STATIC_TILE_ENTITIES) {
            TileEntity te = legacy();
            if (te == null) {
                if (createFailed) dropTicker();
                return;
            }
            if (te != tickedTile) {
                tickedTile = te;
                tileTicks = ticks(te);
            }
            if (!tileTicks) {
                dropTicker();
                return;
            }
            if (te.isInvalid()) return;
            update(te);
            return;
        }
        TileEntity te = legacy();
        if (te == null || te.isInvalid() || !ticks(te)) return;
        update(te);
    }

    private void update(TileEntity te) {
        try {
            te.updateEntity();
        } catch (RuntimeException | LinkageError e) {
            tickFailed = true;
            dev.modding.legacyconnector.core.degraded.Ledgers.swallowed("1.7.10 tile entity tick", te, e);
            LoggerFactory.getLogger("LegacyConnector/TileEntity").error("Legacy tile entity {} at {} crashed while ticking; it will no longer tick",
                    te.getClass().getName(), worldPosition, e);
            if (dev.modding.legacyconnector.core.perf.Perf.STATIC_TILE_ENTITIES) dropTicker();
        }
    }

    @Override
    public void setRemoved() {
        // Forge never invalidated a tile entity whose chunk unloaded (only onChunkUnload): BuildCraft's quarry releases its chunk loading ticket in invalidate()
        // and the ticket would be gone from the world's save.
        if (legacy != null && !chunkUnloading) invalidateLegacy(legacy);
        HOSTS.remove(level, this);
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        chunkUnloading = true;
        HOSTS.remove(level, this);
        if (legacy != null) legacy.onChunkUnload();
        super.onChunkUnloaded();
    }

    /**
     * Forge 1.20.1 frustum/distance culling box ({@code IForgeBlockEntity.getRenderBoundingBox()}), queried by vanilla
     * {@code LevelRenderer}, Embeddium, and Chloride's BlockEntity culler. Delegates to the legacy 1.7.10
     * {@code TileEntity.getRenderBoundingBox()}, mapping infinite bounds to {@code INFINITE_EXTENT_AABB}.
     */
    @Override
    public net.minecraft.world.phys.AABB getRenderBoundingBox() {
        if (level == null || !level.isClientSide || dev.modding.legacyconnector.core.VirtualLevels.isVirtual(level)) {
            return new net.minecraft.world.phys.AABB(worldPosition);
        }
        TileEntity te = legacy();
        if (te == null) return new net.minecraft.world.phys.AABB(worldPosition);
        try {
            var box = te.getRenderBoundingBox();
            if (box == null) return new net.minecraft.world.phys.AABB(worldPosition);
            if (Double.isInfinite(box.minX) || Double.isInfinite(box.minY) || Double.isInfinite(box.minZ)
                    || Double.isInfinite(box.maxX) || Double.isInfinite(box.maxY) || Double.isInfinite(box.maxZ)) {
                return INFINITE_EXTENT_AABB;
            }
            return new net.minecraft.world.phys.AABB(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        } catch (RuntimeException | LinkageError e) {
            return new net.minecraft.world.phys.AABB(worldPosition);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("legacy")) {
            CompoundTag data = atThisPosition(tag.getCompound("legacy"));
            // Before Ic2SteamTanks, steam was saved over the condensate and blocked the turbine after reload.
            if ("Steam Kinetic Generator".equals(data.getString("id")) && data.getCompound("SteamTank").isEmpty()) {
                var misplaced = data.getCompound("distilledwaterTank");
                String fluid = misplaced.getString("FluidName");
                if ("ic2steam".equals(fluid) || "ic2superheatedsteam".equals(fluid)) {
                    data = data.copy();
                    var steam = data.getCompound("distilledwaterTank");
                    steam.remove("Empty");
                    data.put("SteamTank", steam);
                    data.remove("distilledwaterTank");
                }
            }
            lastGood = data;
            if (legacy != null) {
                try {
                    legacy.readFromNBT(new NBTTagCompound(data));
                } catch (RuntimeException | LinkageError e) {
                    logNbtFailure("reading", e);
                }
                // readFromNBT set the coordinates from the tag; the tile entity stays where its host is
                legacy.xCoord = worldPosition.getX();
                legacy.yCoord = worldPosition.getY();
                legacy.zCoord = worldPosition.getZ();
            } else {
                pending = data;
            }
        }
    }

    /**
     * The legacy NBT with TileEntity.writeToNBT's "x"/"y"/"z" set to this host's position. They differ when the data was saved at
     * another place: Create contraptions and Sable/Create Aeronautics sub-levels move a block by saving its block entity and loading
     * the tag into a new one at the destination (they fix the modern tag's x/y/z, not the legacy one inside it).
     */
    private CompoundTag atThisPosition(CompoundTag data) {
        if (data.contains("x") && (data.getInt("x") != worldPosition.getX() || data.getInt("y") != worldPosition.getY() || data.getInt("z") != worldPosition.getZ())) {
            data = data.copy();
            data.putInt("x", worldPosition.getX());
            data.putInt("y", worldPosition.getY());
            data.putInt("z", worldPosition.getZ());
        }
        return data;
    }

    /** The legacy NBT of the last successful save or load (see NbtSaveGuard). */
    private CompoundTag lastGood;
    private boolean nbtFailureLogged;

    /** A legacy tile entity throwing while its NBT is read or written must not crash the chunk load or save; log it once per block entity. */
    private void logNbtFailure(String what, Throwable e) {
        if (nbtFailureLogged) return;
        nbtFailureLogged = true;
        org.slf4j.LoggerFactory.getLogger("LegacyConnector/TileEntities").warn("{} threw while {} its NBT at {}: {}", legacy == null ? "A tile entity" : legacy.getClass().getName(), what, getBlockPos(), e.toString());
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        TileEntity te = legacy();
        if (te != null) {
            // a throwing writeToNBT (or a tag the chunk writer rejects) must neither fail the chunk save nor wipe the tile's data: save the last good copy
            CompoundTag fresh = dev.modding.legacyconnector.core.NbtSaveGuard.attempt(() -> {
                NBTTagCompound out = new NBTTagCompound();
                // the tile reads its own block (BuildCraft's engine saves its kind from the metadata) although the saving chunk is not "loaded"
                Object[] previous = legacyconnector.v1_7_10.net.minecraft.world.World.mcc$enterOwnState(getBlockPos(), getBlockState());
                try {
                    te.writeToNBT(out);
                } finally {
                    legacyconnector.v1_7_10.net.minecraft.world.World.mcc$leaveOwnState(previous);
                }
                return out.mcc$modern();
            }, te, net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(getType()), getBlockPos().toShortString());
            if (fresh != null) lastGood = fresh;
            if (lastGood != null) tag.put("legacy", lastGood);
            // saved from a chunk still generating (no level yet): the object keeps what its NBT does not carry (GenerationTiles)
            if (level == null) GenerationTiles.keep(worldPosition, te);
        } else if (pending != null) {
            tag.put("legacy", pending);
        }
    }

    // ------------------------------------------------------------------ client sync (getDescriptionPacket/onDataPacket)

    private CompoundTag descriptionTag() {
        TileEntity te = legacy();
        if (te == null) return null;
        CompoundTag tag = descriptionTag(te);
        if (tag != null) tag.putString("mcc$tileId", TileEntityBridge.idOrFallback(te.getClass()));
        return tag;
    }

    private CompoundTag descriptionTag(TileEntity te) {
        legacyconnector.v1_7_10.net.minecraft.network.Packet p;
        try {
            p = te.getDescriptionPacket();
        } catch (RuntimeException | LinkageError e) {
            // a tile that was never given its state (placed by setBlock, not by its item) can throw here; that must not crash the chunk broadcast
            logNbtFailure("describing", e);
            return null;
        }
        if (p instanceof S35PacketUpdateTileEntity s35 && s35.getNbtCompound() != null) {
            CompoundTag tag = s35.getNbtCompound().mcc$modern().copy();
            tag.putInt("mcc$type", s35.getTileEntityType());
            return tag;
        }
        if (p instanceof S35PacketUpdateTileEntity s35) {
            CompoundTag tag = s35.mcc$subclassTag();
            if (tag != null) return tag;
        }
        if (p instanceof legacyconnector.v1_7_10.cpw.mods.fml.common.network.internal.FMLProxyPacket fml) {
            // Mods like Iron Chest return a custom-channel packet here; carry its bytes inside the BE update.
            CompoundTag tag = new CompoundTag();
            tag.putString("mcc$channel", fml.channel());
            tag.putByteArray("mcc$fml", fml.mcc$bytes());
            return tag;
        }
        var message = legacyconnector.v1_7_10.cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper.mcc$payloadOf(p);
        if (message != null) {
            // wrapper.getPacketFrom(message) (OpenModularTurrets' turret bases, Minechem's decomposer): the channel message goes along and the
            // channel's client handler runs it, as FML handled that packet; it has no legacy wire format of its own
            CompoundTag tag = new CompoundTag();
            tag.putString("mcc$channel", message.channel());
            tag.putInt("mcc$msgId", message.discriminator());
            tag.putByteArray("mcc$msg", message.data());
            return tag;
        }
        if (p != null) {
            // A mod's own Packet subclass (1.4.7 RedPower's Packet211TileDesc, registered with Packet.addIdClassMapping): its legacy wire format
            // (id byte, data) goes along and the client rebuilds it and runs its processPacket, which finds this tile by coordinates.
            try {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                legacyconnector.v1_7_10.net.minecraft.network.Packet.writePacket(p, new java.io.DataOutputStream(bytes));
                CompoundTag tag = new CompoundTag();
                tag.putByteArray("mcc$wire", bytes.toByteArray());
                return tag;
            } catch (java.io.IOException | RuntimeException | LinkageError e) {
                logNbtFailure("describing", e);
            }
        }
        return null;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        CompoundTag tag = descriptionTag();
        return tag == null ? null : ClientboundBlockEntityDataPacket.create(this, be -> tag);
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = descriptionTag();
        return tag == null ? new CompoundTag() : tag;
    }

    @Override
    public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt) {
        deliver(pkt.getTag());
    }

    @Override
    public void handleUpdateTag(CompoundTag tag) {
        if (tag.isEmpty()) return;
        // The client chunk isn't published yet. A description handler can cache air as its tile's block type.
        Object[] previous = World.mcc$enterOwnState(worldPosition, getBlockState());
        try {
            deliver(tag);
        } finally {
            World.mcc$leaveOwnState(previous);
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger DELIVERY_FAILURES = new java.util.concurrent.atomic.AtomicInteger();

    private CompoundTag pendingDescription;
    private static boolean listeningForDescriptions;

    /** Chunk tags precede publication of a new client chunk. Deliver them as soon as it is published, before the next network packet. */
    private static void listenForDescriptions() {
        if (listeningForDescriptions) return;
        listeningForDescriptions = true;
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.event.level.ChunkEvent.Load event) -> {
            if (!event.getLevel().isClientSide() || !(event.getChunk() instanceof net.minecraft.world.level.chunk.LevelChunk chunk)) return;
            for (BlockEntity be : new java.util.ArrayList<>(chunk.getBlockEntities().values())) {
                if (be instanceof LegacyBlockEntity host) host.deliverPendingDescription();
            }
        });
    }

    private void deliverPendingDescription() {
        if (pendingDescription == null || level == null || isRemoved() || level.getBlockEntity(worldPosition) != this) return;
        CompoundTag tag = pendingDescription;
        pendingDescription = null;
        deliver(tag);
    }

    private long lastRemesh = Long.MIN_VALUE;

    /**
     * 1.4.7 handlers of a description packet ended with {@code markBlockForRenderUpdate}, so the block is drawn again with what the packet changed (a copy block that now
     * shows the block it stands for). The packet here is handled by the mod's own code, so the chunk section is rebuilt for it (at most every 20 ticks per tile).
     */
    private void remeshAfterDescription() {
        if (level == null || !level.isClientSide) return;
        long now = level.getGameTime();
        if (now - lastRemesh < 20 && now >= lastRemesh) return;
        lastRemesh = now;
        BlockState state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, 0);
    }

    private void deliver(CompoundTag tag) {
        if (ownPacket(tag) && level != null && level.isClientSide && level.getBlockEntity(worldPosition) != this) {
            // An executor task can run after newer custom-channel updates and overwrite them with this older chunk snapshot.
            pendingDescription = tag.copy();
            listenForDescriptions();
            return;
        }
        // Some blocks create their tile only from a placement callback, so the client has none. A mod's own packet handler may create it from what the
        // packet says (Railcraft's tracks: a stand-in made with the default constructor has no track and the handler fails on it), so the packet goes
        // to the handler first; only when that left the block without a tile entity is one made and the packet delivered again.
        if (tag.contains("mcc$tileId") && legacy() == null) {
            boolean ownHandler = ownPacket(tag);
            if (ownHandler) {
                deliverPayload(tag);
                if (isRemoved() || legacy() != null) return;
            }
            TileEntity created = TileEntityBridge.create(tag.getString("mcc$tileId"));
            if (created == null) return;
            replaceLegacy(created);
        }
        deliverPayload(tag);
    }

    /** A description that is a mod's own packet (custom channel, channel message or legacy wire), handled by the mod's code, not readFromNBT. */
    private static boolean ownPacket(CompoundTag tag) {
        return tag.contains("mcc$fml") || tag.contains("mcc$wire") || tag.contains("mcc$msg");
    }

    private void deliverPayload(CompoundTag tag) {
        if (tag.contains("mcc$msg")) {
            if (dev.modding.legacyconnector.core.VirtualLevels.isVirtual(level)) return;
            legacy(); // the message's handler finds the tile by coordinates
            dev.modding.legacyconnector.v1_7_10.bridge.NetworkBridge.deliverToClient(tag.getString("mcc$channel"), tag.getInt("mcc$msgId"), tag.getByteArray("mcc$msg"));
            remeshAfterDescription();
            return;
        }
        if (tag.contains("mcc$fml")) {
            // The mod's handler finds its tile entity in the client's world by coordinates: for a copy of this block in a moving
            // contraption's render world they are contraption-local and would hit an unrelated block of the real world.
            if (dev.modding.legacyconnector.core.VirtualLevels.isVirtual(level)) return;
            dev.modding.legacyconnector.v1_7_10.bridge.FmlChannelBridge.deliver(tag.getString("mcc$channel"), tag.getByteArray("mcc$fml"),
                    legacyconnector.v1_7_10.cpw.mods.fml.relauncher.Side.CLIENT, legacyconnector.v1_7_10.net.minecraft.client.network.NetHandlerPlayClient.INSTANCE);
            // a block drawn from its tile (a mod's track, whose texture the tile names) was meshed before the packet said what it is
            remeshAfterDescription();
            return;
        }
        if (tag.contains("mcc$wire")) {
            return;
        }
        TileEntity te = legacy();
        if (te == null) return;
        if (tag.contains("mcc$s35")) {
            // a mod's own tile update packet (DragonAPI's sync of changed keys): rebuilt and handed to the tile as the mod sent it
            try {
                S35PacketUpdateTileEntity packet = S35PacketUpdateTileEntity.mcc$readSubclass(tag, te.getClass().getClassLoader(),
                        worldPosition.getX(), worldPosition.getY(), worldPosition.getZ());
                if (packet != null) te.onDataPacket(NetworkManager.MCC_DUMMY, packet);
            } catch (java.io.IOException | RuntimeException | LinkageError e) {
                if (DELIVERY_FAILURES.incrementAndGet() <= 10) {
                    org.slf4j.LoggerFactory.getLogger("LegacyConnector/TileEntities").warn("{} failed to handle its update packet", te.getClass().getName(), e);
                }
            }
            return;
        }
        int type = tag.getInt("mcc$type");
        CompoundTag copy = tag.copy();
        copy.remove("mcc$type");
        copy.remove("mcc$tileId");
        copy.remove("mcc$164");
        try {
            te.onDataPacket(NetworkManager.MCC_DUMMY, new S35PacketUpdateTileEntity(worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), type,
                    new NBTTagCompound(copy)));
        } catch (RuntimeException | LinkageError e) {
            // A mod's packet handler throwing must not disconnect the player ("Network Protocol Error").
            if (DELIVERY_FAILURES.incrementAndGet() <= 10) {
                org.slf4j.LoggerFactory.getLogger("LegacyConnector/TileEntities").warn("{} failed to handle its update packet", te.getClass().getName(), e);
            }
        }
    }
}
