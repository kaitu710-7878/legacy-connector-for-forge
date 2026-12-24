package dev.modding.legacyconnector.v1_12_2.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import legacyconnector.v1_12_2.net.minecraft.block.Block;
import legacyconnector.v1_12_2.net.minecraft.block.state.IBlockState;
import legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagCompound;
import legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntity;
import legacyconnector.v1_12_2.net.minecraft.world.World;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntityType;
import dev.modding.legacyconnector.core.registry.LegacyRegistrar;
import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122BlockEntity;
import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122EntityHost;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Tile entity registration ({@code GameRegistry.registerTileEntity}), the host block entity type and tile entity lookup. */
public final class TileEntityBridge1122 {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/TileEntities");
    private static final Map<String, Class<? extends TileEntity>> BY_NAME = new HashMap<>();
    private static final List<Legacy1122EntityHost> BLOCKS = new ArrayList<>();
    private static BlockEntityType<Legacy1122BlockEntity> type;

    private TileEntityBridge1122() {}

    public static synchronized void registerClass(Class<? extends TileEntity> cls, String name) {
        BY_NAME.put(name, cls);
        BY_CLASS.putIfAbsent(cls, name);
    }

    private static final Map<Class<?>, String> BY_CLASS = new HashMap<>();

    /** The registered name of a tile entity class (as it was registered, e.g. "modid:machine"), or null. */
    public static synchronized String nameOf(Class<?> cls) {
        return BY_CLASS.get(cls);
    }

    public static synchronized Class<? extends TileEntity> classOf(String name) {
        var c = BY_NAME.get(name);
        if (c == null && name != null && name.indexOf(':') < 0) c = BY_NAME.get("minecraft:" + name);
        return c;
    }

    public static synchronized void addBlock(Legacy1122EntityHost block) {
        BLOCKS.add(block);
    }

    public static BlockEntityType<Legacy1122BlockEntity> type() {
        return type;
    }

    /** Registers the host type once all legacy blocks exist (end of legacy loading). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static synchronized void registerType() {
        if (type != null) return;
        var blocks = BLOCKS.toArray(new net.minecraft.world.level.block.Block[0]);
        BlockEntityType<Legacy1122BlockEntity> built = BlockEntityType.Builder.of(Legacy1122BlockEntity::new, blocks).build(null);
        LegacyRegistrar.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, new ResourceLocation("legacyconnector", "legacy_tile_1_12_2"),
                (BlockEntityType<?>) built);
        type = built;
    }

    /** A tile entity loaded from saved data: its class is found by the "id" the legacy writeToNBT stored, else the block creates it. */
    public static TileEntity createAndLoad(Block block, World world, IBlockState state, NBTTagCompound tag) {
        TileEntity te = null;
        if (block != null && block.hasTileEntity(state)) te = block.createTileEntity(world, state);
        if (te == null && tag.hasKey("id")) {
            Class<? extends TileEntity> cls = BY_NAME.get(tag.getString("id"));
            if (cls != null) te = instantiate(cls);
        }
        if (te == null && tag.hasKey("legacyClass")) {
            try {
                Class<? extends TileEntity> cls = Class.forName(tag.getString("legacyClass"), true, Thread.currentThread().getContextClassLoader())
                        .asSubclass(TileEntity.class);
                te = instantiate(cls);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                LOG.debug("Cannot create the synced legacy tile entity {}: {}", tag.getString("legacyClass"), e.toString());
            }
        }
        if (te != null) {
            te.setWorld(world);
            te.mcc$worldCreate(world);
            te.readFromNBT(tag);
        }
        return te;
    }

    /** A tile entity by class: IC2's TileEntityBlock.instantiate sets its block type from the class registry; otherwise the no-arg constructor. */
    private static TileEntity instantiate(Class<? extends TileEntity> cls) {
        try {
            for (Class<?> c = cls; c != null && c != TileEntity.class; c = c.getSuperclass()) {
                try {
                    var m = c.getDeclaredMethod("instantiate", Class.class);
                    if (java.lang.reflect.Modifier.isStatic(m.getModifiers()) && TileEntity.class.isAssignableFrom(m.getReturnType())) {
                        m.setAccessible(true);
                        return (TileEntity) m.invoke(null, cls);
                    }
                } catch (NoSuchMethodException ignored) {
                }
            }
            var ctor = cls.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.error("Cannot create the legacy tile entity {}", cls.getName(), e);
            return null;
        }
    }

    /** The legacy tile entity at a position of a modern level, or null. */
    public static TileEntity legacyAt(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        var be = level.getBlockEntity(pos);
        return be instanceof Legacy1122BlockEntity l ? l.legacy() : null;
    }
}
