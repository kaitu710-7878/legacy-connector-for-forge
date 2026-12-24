package dev.modding.legacyconnector.v1_12_2.adapter;

import legacyconnector.v1_12_2.net.minecraft.block.state.IBlockState;
import legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagCompound;
import legacyconnector.v1_12_2.net.minecraft.nbt.NBTUtil;
import legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntity;
import legacyconnector.v1_12_2.net.minecraft.util.ITickable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import dev.modding.legacyconnector.v1_12_2.bridge.StatesBridge1122;
import dev.modding.legacyconnector.v1_12_2.bridge.TileEntityBridge1122;
import dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Modern block entity hosting a 1.12.2 tile entity; the legacy NBT is stored verbatim under "legacy". */
public class Legacy1122BlockEntity extends net.minecraft.world.level.block.entity.BlockEntity
        implements dev.modding.legacyconnector.core.perf.StaticTickers.Host {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/TileEntities");
    private TileEntity legacy;
    private CompoundTag pending;
    private boolean failed;

    public Legacy1122BlockEntity(BlockPos pos, BlockState state) {
        super(TileEntityBridge1122.type(), pos, state);
    }

    /**
     * The legacy state of the {@code World.setBlockState} that is placing a block right now. A modern state keeps only the block's meta, but 1.12 asked
     * the tile entity of the block for the full state (a colour property that is not part of the meta: Colored Redstone's dust is told its colour that way).
     */
    private static final ThreadLocal<IBlockState> PLACING = new ThreadLocal<>();
    private IBlockState placedState;

    public static void mcc$placing(IBlockState state) {
        if (state == null) PLACING.remove();
        else PLACING.set(state);
    }

    /** The state being placed if it is one of {@code block}, else null. */
    public static IBlockState mcc$placingOf(legacyconnector.v1_12_2.net.minecraft.block.Block block) {
        IBlockState s = PLACING.get();
        return s != null && s.getBlock() == block ? s : null;
    }

    /** Called when the block creates this entity: takes over the state being placed, if it is a state of this entity's block. */
    public void mcc$adoptPlacing() {
        IBlockState s = PLACING.get();
        if (s != null && s.getBlock() == StatesBridge1122.legacyBlock(getBlockState())) placedState = s;
    }

    /** The full legacy state (including tile-held properties such as IC2's machine type) for the client and saves. */
    private CompoundTag legacyStateTag() {
        IBlockState state = placedState;
        if (state == null && legacy != null) {
            try {
                var m = legacy.getClass().getMethod("getBlockState");
                if (m.getParameterCount() == 0 && m.getReturnType() == IBlockState.class) state = (IBlockState) m.invoke(legacy);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // not a tile entity that carries its state
            }
        }
        if (state == null || state.getBlock() == null) return null;
        return NBTUtil.writeBlockState(new NBTTagCompound(), state).mcc$modern().copy();
    }

    private void readLegacyState(CompoundTag tag) {
        if (tag == null || !tag.contains("legacyState")) return;
        try {
            IBlockState state = NBTUtil.readBlockState(new NBTTagCompound(tag.getCompound("legacyState")));
            if (state != null && state.getBlock() == StatesBridge1122.legacyBlock(getBlockState())) placedState = state;
        } catch (RuntimeException | LinkageError e) {
            LOG.debug("Could not read the legacy state of the tile entity at {}: {}", getBlockPos(), e.toString());
        }
    }

    private static final java.util.Set<String> MISSING_REPORTED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The legacy tile entity if it has been created. */
    public TileEntity mcc$legacyIfPresent() {
        return legacy;
    }

    /** The legacy tile entity, created on first use (its creation may need the world). */
    public TileEntity legacy() {
        if (legacy == null && !failed && !creating && level != null) create(WorldBridge1122.wrap(level));
        return legacy;
    }

    /**
     * The tile entity of a block a legacy generator has just placed in a chunk still being generated (no level yet), made with the
     * generator's world: generators fill it right away (Techguns' structure spawners get their mobs and limits, dungeon chests their loot),
     * as 1.12 made it on the spot. It moves to the real level when the chunk is finished ({@link #setLevel}).
     */
    public TileEntity mcc$legacyForGeneration(legacyconnector.v1_12_2.net.minecraft.world.World world) {
        if (level != null) return legacy();
        if (legacy == null && !failed && !creating && world != null) create(world);
        return legacy;
    }

    /** The state changed under a kept tile entity: 1.12 called updateContainingBlockInfo for that too. */
    @Override
    @SuppressWarnings("deprecation")
    public void setBlockState(net.minecraft.world.level.block.state.BlockState state) {
        super.setBlockState(state);
        if (legacy == null) return;
        try {
            legacy.updateContainingBlockInfo();
        } catch (RuntimeException | LinkageError e) {
            dev.modding.legacyconnector.core.degraded.LegacyCall.failed("updateContainingBlockInfo", legacy, e, null);
        }
    }

    @Override
    public void setLevel(net.minecraft.world.level.Level level) {
        if (this.level != null && this.level != level) CLIENT_HOSTS.remove(this.level, this);
        super.setLevel(level);
        if (level != null && level.isClientSide) CLIENT_HOSTS.add(level, this);
        if (legacy != null) legacy.setWorld(WorldBridge1122.wrap(level));
    }

    /**
     * Set while {@link #create} runs. A tile entity's readFromNBT may ask a neighbour, whose own creation asks back (IC2's Matter
     * Fabricators read their redstone input while loading): in 1.12 a tile entity being read was not in its chunk yet, so the neighbour
     * found none there; here it gets null too instead of starting a second creation, which recursed until the stack overflowed.
     */
    private boolean creating;

    private void create(legacyconnector.v1_12_2.net.minecraft.world.World world) {
        creating = true;
        try {
            try {
                var block = StatesBridge1122.legacyBlock(getBlockState());
                var state = StatesBridge1122.toLegacy(getBlockState());
                boolean fresh = pending == null;
                if (pending != null) {
                    legacy = TileEntityBridge1122.createAndLoad(block, world, placedState != null ? placedState : state, new NBTTagCompound(pending));
                    pending = null;
                } else if (block != null && block.hasTileEntity(placedState != null ? placedState : state)) {
                    legacy = block.createTileEntity(world, placedState != null ? placedState : state);
                }
                if (legacy != null) {
                    bind(legacy, world);
                    // 1.12's Chunk.setBlockState told a newly placed tile entity about its block (RedstoneControl's gates take their
                    // orientation there); a loaded one restores that from its data
                    if (fresh) legacy.updateContainingBlockInfo();
                }
            } catch (RuntimeException | LinkageError e) {
                failed = true;
                if (e instanceof NoClassDefFoundError missing) {
                    // a tile entity needing an absent optional mod (NTM-CE's OpenComputers cable without OpenComputers): the block stays
                    // inert, named once per missing class instead of a stack trace per placement
                    if (MISSING_REPORTED.add(String.valueOf(missing.getMessage()))) {
                        LOG.warn("Legacy tile entity at {} needs {}, which is not installed; the block stays inert", getBlockPos(), missing.getMessage());
                    }
                } else {
                    LOG.error("Legacy tile entity at {} could not be created", getBlockPos(), e);
                }
            }
        } finally {
            creating = false;
        }
    }

    /** {@code World.setTileEntity}: this block entity now hosts the given tile entity. */
    public void mcc$setLegacy(TileEntity te) {
        if (te == null || te == legacy) return;
        if (legacy != null) {
            try {
                legacy.invalidate();
            } catch (RuntimeException | LinkageError e) {
                // replaced regardless
            }
        }
        legacy = te;
        failed = false;
        pending = null;
        bind(te, level == null ? null : WorldBridge1122.wrap(level));
        setChanged();
        tickerMayChange();
    }

    /** The data of a tile entity a generator filled before the block existed (a stand-in) becomes this one's. */
    public void mcc$loadFrom(TileEntity standIn) {
        CompoundTag tag = standIn.writeToNBT(new NBTTagCompound()).mcc$modern().copy();
        tag.putInt("x", worldPosition.getX());
        tag.putInt("y", worldPosition.getY());
        tag.putInt("z", worldPosition.getZ());
        legacy = null;
        failed = false;
        pending = tag;
        setChanged();
        tickerMayChange();
    }

    private void bind(TileEntity te, legacyconnector.v1_12_2.net.minecraft.world.World world) {
        te.mcc$host = this;
        if (world != null) te.setWorld(world);
        te.setPos(new legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos(worldPosition.getX(), worldPosition.getY(), worldPosition.getZ()));
        te.validate();
    }

    /** Modern machines (hoppers, pipes, energy cables) see a legacy tile's Forge capabilities. */
    @Override
    public <T> net.minecraftforge.common.util.LazyOptional<T> getCapability(net.minecraftforge.common.capabilities.Capability<T> cap, net.minecraft.core.Direction side) {
        TileEntity te = legacy();
        if (te != null) {
            try {
                if (cap == net.minecraftforge.common.capabilities.ForgeCapabilities.ITEM_HANDLER) {
                    return optional(dev.modding.legacyconnector.api.internal.BuiltinAdapters.items1122(te, side, this));
                }
                if (cap == net.minecraftforge.common.capabilities.ForgeCapabilities.FLUID_HANDLER) {
                    return optional(dev.modding.legacyconnector.api.internal.BuiltinAdapters.fluids1122(te, side, this));
                }
                if (cap == net.minecraftforge.common.capabilities.ForgeCapabilities.ENERGY) {
                    return optional(dev.modding.legacyconnector.api.internal.BuiltinAdapters.energy1122(te, side, this));
                }
            } catch (RuntimeException | LinkageError e) {
                LOG.debug("Legacy tile entity {} failed to answer a capability: {}", te.getClass().getName(), e.toString());
            }
        }
        return super.getCapability(cap, side);
    }

    @SuppressWarnings("unchecked")
    private static <T> net.minecraftforge.common.util.LazyOptional<T> optional(Object handler) {
        return handler == null ? net.minecraftforge.common.util.LazyOptional.empty()
                : net.minecraftforge.common.util.LazyOptional.of(() -> (T) handler).cast();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        TileEntity te = legacy();
        if (te != null) {
            try {
                te.onLoad();
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Legacy tile entity {} failed in onLoad: {}", te.getClass().getName(), e.toString());
            }
        }
    }

    /** The hosts of client levels, whose chunks cannot be walked as the server's can (see {@code World.loadedTileEntityList}). */
    private static final dev.modding.legacyconnector.core.HostedTiles<Legacy1122BlockEntity> CLIENT_HOSTS = new dev.modding.legacyconnector.core.HostedTiles<>();

    /** The legacy tile entities in the loaded chunks of a client level, on the client's own thread. */
    public static java.util.List<TileEntity> mcc$loadedOnClient(net.minecraft.world.level.Level level) {
        java.util.List<TileEntity> out = new java.util.ArrayList<>();
        for (Legacy1122BlockEntity host : CLIENT_HOSTS.hosts(level)) {
            if (!dev.modding.legacyconnector.core.HostedTiles.inChunk(level, host)) continue;
            TileEntity te = host.legacy();
            if (te != null) out.add(te);
        }
        return out;
    }

    @Override
    public void setRemoved() {
        if (legacy != null) {
            try {
                legacy.invalidate();
            } catch (RuntimeException | LinkageError e) {
                // the block entity goes away regardless
            }
        }
        super.setRemoved();
    }

    /** Block events (addBlockEvent: chest lids, pistons) reach the legacy tile entity as 1.12's BlockContainer passed them on. */
    @Override
    public boolean triggerEvent(int id, int type) {
        TileEntity te = legacy();
        if (te != null) {
            try {
                if (te.receiveClientEvent(id, type)) return true;
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Legacy tile entity {} failed in receiveClientEvent: {}", te.getClass().getName(), e.toString());
            }
        }
        return super.triggerEvent(id, type);
    }

    @Override
    public void onChunkUnloaded() {
        CLIENT_HOSTS.remove(level, this);
        super.onChunkUnloaded();
        TileEntity te = legacy;
        if (te != null) {
            try {
                te.onChunkUnload();
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Legacy tile entity {} failed in onChunkUnload: {}", te.getClass().getName(), e.toString());
            }
        }
    }

    // ------------------------------------------------------------------ perf.staticTileEntities

    /** The tile entity whose update() threw (it stops ticking, as the log says). */
    private TileEntity tickFailed;
    /** The chunk was told to drop this host's ticker. */
    private boolean tickerDropped;

    /** 1.12.2's World ticked only ITickable tile entities: any other one (or one that crashed while ticking) needs no ticker. */
    @Override
    public boolean legacyconnector$isStatic() {
        TileEntity te = legacy;
        if (te == null) return failed && pending == null; // creation failed: none will be made
        return !(te instanceof ITickable) || te == tickFailed;
    }

    /** The tile entity changed: a ticker dropped for the old one is restored (the chunk asks {@link #legacyconnector$isStatic} again). */
    private void tickerMayChange() {
        if (tickerDropped && !legacyconnector$isStatic()) {
            tickerDropped = false;
            dev.modding.legacyconnector.core.perf.StaticTickers.refresh(this);
        }
    }

    public void tick() {
        if (dev.modding.legacyconnector.core.VirtualLevels.skipTick(level)) return;
        TileEntity te = legacy();
        boolean perf = dev.modding.legacyconnector.core.perf.Perf.STATIC_TILE_ENTITIES;
        if (perf && (te == null ? failed : !(te instanceof ITickable) || te == tickFailed)) {
            if (!tickerDropped) {
                tickerDropped = true;
                dev.modding.legacyconnector.core.perf.StaticTickers.refresh(this);
            }
            return;
        }
        if (te instanceof ITickable t && !te.isInvalid() && !te.mcc$untickable && !(perf && te == tickFailed)) {
            try {
                // coremod hook site (no-op unless listed): World.updateEntities' tick call, which a hook may stand in for
                if (!dev.modding.legacyconnector.v1_12_2.bridge.CoremodSitesGame1122.tileTicked(t)) t.update();
            } catch (RuntimeException | LinkageError e) {
                dev.modding.legacyconnector.core.degraded.Ledgers.swallowed("1.12.2 tile entity tick", te, e);
                if (!failed) LOG.error("Legacy tile entity {} failed while ticking; it stops ticking", te.getClass().getName(), e);
                failed = true;
                tickFailed = te;
            }
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        CompoundTag legacyState = legacyStateTag();
        if (legacyState != null) tag.put("legacyState", legacyState);
        TileEntity te = legacy;
        if (te != null) {
            // a throwing writeNBT (or a tag the chunk writer rejects) must neither fail the chunk save nor wipe the tile's data: save the last good copy
            CompoundTag fresh = dev.modding.legacyconnector.core.NbtSaveGuard.attempt(() -> te.writeToNBT(new NBTTagCompound()).mcc$modern(),
                    te, net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(getType()), getBlockPos().toShortString());
            if (fresh != null) {
                fresh.putString("legacyClass", te.getClass().getName());
                lastGood = fresh;
            }
            if (lastGood != null) tag.put("legacy", lastGood);
        } else if (pending != null) {
            tag.put("legacy", pending);
        }
    }

    /** What the client is told about this tile entity: the legacy update tag (its own idea of what the client needs). */
    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        CompoundTag legacyState = legacyStateTag();
        if (legacyState != null) tag.put("legacyState", legacyState);
        TileEntity te = legacy();
        if (te != null) {
            try {
                CompoundTag update = te.getUpdateTag().mcc$modern();
                if (!update.contains("id")) update = te.writeToNBT(new NBTTagCompound()).mcc$modern();
                update.putString("legacyClass", te.getClass().getName());
                tag.put("legacy", update);
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Legacy tile entity {} failed to build its update tag: {}", te.getClass().getName(), e.toString());
            }
        }
        return tag;
    }

    /**
     * The tile entity's own update packet when it makes one (its data and type travel in the modern block entity packet and reach
     * its {@code onDataPacket} on the client), else the update tag.
     */
    @Override
    public net.minecraft.network.protocol.Packet<net.minecraft.network.protocol.game.ClientGamePacketListener> getUpdatePacket() {
        TileEntity te = legacy();
        if (te != null) {
            try {
                var packet = te.getUpdatePacket();
                if (packet != null) {
                    CompoundTag tag = new CompoundTag();
                    CompoundTag legacyState = legacyStateTag();
                    if (legacyState != null) tag.put("legacyState", legacyState);
                    tag.putInt("mcc$type", packet.getTileEntityType());
                    if (packet.getNbtCompound() != null) {
                        CompoundTag data = packet.getNbtCompound().mcc$modern().copy();
                        data.putString("legacyClass", te.getClass().getName());
                        tag.put("mcc$packet", data);
                    }
                    return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this, be -> tag);
                }
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Legacy tile entity {} failed to build its update packet: {}", te.getClass().getName(), e.toString());
            }
        }
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    private static final java.util.concurrent.atomic.AtomicInteger DELIVERY_FAILURES = new java.util.concurrent.atomic.AtomicInteger();

    @Override
    public void onDataPacket(net.minecraft.network.Connection net, net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket pkt) {
        CompoundTag tag = pkt.getTag();
        if (tag == null || !tag.contains("mcc$type")) {
            super.onDataPacket(net, pkt);
            return;
        }
        readLegacyState(tag);
        if (legacy == null && tag.contains("mcc$packet")) {
            pending = tag.getCompound("mcc$packet").copy();
        }
        TileEntity te = legacy();
        if (te == null) return;
        var pos = new legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos(worldPosition.getX(), worldPosition.getY(), worldPosition.getZ());
        NBTTagCompound data = tag.contains("mcc$packet") ? new NBTTagCompound(tag.getCompound("mcc$packet")) : null;
        try {
            te.onDataPacket(legacyconnector.v1_12_2.net.minecraft.network.NetworkManager.mcc$of(net),
                    new legacyconnector.v1_12_2.net.minecraft.network.play.server.SPacketUpdateTileEntity(pos, tag.getInt("mcc$type"), data));
        } catch (RuntimeException | LinkageError e) {
            // a mod's packet handler throwing must not disconnect the player
            if (DELIVERY_FAILURES.incrementAndGet() <= 10) LOG.warn("{} failed to handle its update packet", te.getClass().getName(), e);
        }
    }

    /**
     * The chunk's tile entity tags on the client (and any update tag): 1.12 handed each to {@code TileEntity.handleUpdateTag}, which a mod overrides to
     * take the data its own packet system carries (CoFH's {@code TileCore.getUpdateTag} adds the tile packet and its {@code handleUpdateTag} applies it,
     * so Thermal Dynamics ducts showed no connections after a reload). Without an override the shim's default reads the tag, as before. The tag
     * arrives before the chunk is stored, when the client world cannot find this block entity yet and a handler that looks its tile entity up by
     * coordinates finds nothing: delivery waits until it can be found.
     */
    @Override
    public void handleUpdateTag(CompoundTag tag) {
        readLegacyState(tag);
        if (!tag.contains("legacy") || level == null) {
            super.handleUpdateTag(tag);
            return;
        }
        if (legacy == null && pending == null) {
            pending = tag.getCompound("legacy").copy();
            if (pending.contains("x") && (pending.getInt("x") != worldPosition.getX() || pending.getInt("y") != worldPosition.getY()
                    || pending.getInt("z") != worldPosition.getZ())) {
                pending.putInt("x", worldPosition.getX());
                pending.putInt("y", worldPosition.getY());
                pending.putInt("z", worldPosition.getZ());
            }
        }
        if (legacy == null && pending == null) legacy();
        if (legacy == null) {
            super.handleUpdateTag(tag);
            return;
        }
        deliverUpdateTag(tag.getCompound("legacy").copy(), 0);
    }

    private void deliverUpdateTag(CompoundTag data, int tries) {
        if (level == null || isRemoved()) return;
        if (level.isClientSide && level.getBlockEntity(worldPosition) != this && tries < 400) {
            net.minecraft.client.Minecraft.getInstance().tell(() -> deliverUpdateTag(data, tries + 1));
            return;
        }
        TileEntity te = legacy();
        if (te == null) return;
        try {
            te.handleUpdateTag(new NBTTagCompound(data));
        } catch (RuntimeException | LinkageError e) {
            if (DELIVERY_FAILURES.incrementAndGet() <= 10) LOG.warn("{} failed to handle its update tag", te.getClass().getName(), e);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        readLegacyState(tag);
        CompoundTag flat = tag.contains("legacy") ? null : flatLegacyTag(tag);
        if (tag.contains("legacy") || flat != null) {
            // a tag in the 1.12 shape (fields of the tile entity at the top level: /setblock ...{color:5}, /data merge, a structure template, an item's
            // BlockEntityTag) is the legacy tile entity's own data; the layer's saves keep it under "legacy"
            pending = flat != null ? flat : tag.getCompound("legacy");
            // Saved at another position (Create contraptions and Sable/Create Aeronautics sub-levels load a moved block's tag into a new
            // block entity, fixing only the modern x/y/z): readFromNBT must see where the tile entity is now.
            if (pending.contains("x") && (pending.getInt("x") != worldPosition.getX() || pending.getInt("y") != worldPosition.getY()
                    || pending.getInt("z") != worldPosition.getZ())) {
                pending = pending.copy();
                pending.putInt("x", worldPosition.getX());
                pending.putInt("y", worldPosition.getY());
                pending.putInt("z", worldPosition.getZ());
            }
            lastGood = pending;
            legacy = null;
            failed = false;
        }
    }

    /** The keys every modern block entity tag may carry; anything else at the top level is a 1.12 tile entity field. */
    private static final java.util.Set<String> MODERN_KEYS = java.util.Set.of("x", "y", "z", "id", "ForgeData", "ForgeCaps", "keepPacked");

    /** The tag as the legacy tile entity's data when it holds fields of its own, else null. */
    private static CompoundTag flatLegacyTag(CompoundTag tag) {
        for (String key : tag.getAllKeys()) {
            if (!MODERN_KEYS.contains(key)) return tag.copy();
        }
        return null;
    }

    /** The legacy NBT of the last successful save or load (see NbtSaveGuard). */
    private CompoundTag lastGood;
}
