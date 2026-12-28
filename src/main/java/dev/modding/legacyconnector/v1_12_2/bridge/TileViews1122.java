package dev.modding.legacyconnector.v1_12_2.bridge;

import java.util.Map;
import java.util.WeakHashMap;
import legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_12_2.net.minecraft.entity.player.InventoryPlayer;
import legacyconnector.v1_12_2.net.minecraft.inventory.Container;
import legacyconnector.v1_12_2.net.minecraft.item.ItemStack;
import legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntity;
import legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityLockableLoot;
import legacyconnector.v1_12_2.net.minecraft.util.NonNullList;
import legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos;
import legacyconnector.v1_12_2.net.minecraft.world.World;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Legacy views of the game's own block entities, so 1.12.2 code that asks a world for the tile entity at a chest, furnace, sign or
 * spawner gets the 1.12 class ({@code TileEntityChest}, {@code TileEntityFurnace}, ...) reading and writing the modern one. One view per
 * block entity, refreshed each time it is handed out. Any other block entity with an inventory is a plain lockable inventory view.
 */
public final class TileViews1122 {
    private static final Map<BlockEntity, TileEntity> VIEWS = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    static {
        // the views hold their block entity (and through it its level): dropped when the game is done with it
        if (dev.modding.legacyconnector.core.ViewLiveness.sweepDeadViews()) {
            dev.modding.legacyconnector.core.ViewSweeper.register("1.12.2 game block entity", VIEWS,
                    dev.modding.legacyconnector.core.ViewLiveness::blockEntityGone);
        }
    }

    private TileViews1122() {}

    /** The legacy view of a game block entity (null for one no legacy class stands for). */
    public static TileEntity view(World world, BlockEntity be) {
        if (be == null) return null;
        TileEntity view;
        synchronized (VIEWS) {
            view = VIEWS.computeIfAbsent(be, TileViews1122::create);
        }
        if (view == null) return null;
        var p = be.getBlockPos();
        view.mcc$bind(world, new BlockPos(p.getX(), p.getY(), p.getZ()), be);
        refresh(view);
        return view;
    }

    private static void refresh(TileEntity view) {
        try {
            if (view instanceof legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityChest c) c.mcc$refresh();
            else if (view instanceof legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityFurnace f) f.mcc$refresh();
            else if (view instanceof Refreshable r) r.mcc$refresh();
        } catch (RuntimeException e) {
            // a view shows what it last read
        }
    }

    /** A view that reads state from its block entity when handed out. */
    public interface Refreshable {
        void mcc$refresh();
    }

    private static TileEntity create(BlockEntity be) {
        try {
            for (var factory : FACTORIES) {
                TileEntity t = factory.apply(be);
                if (t != null) return t;
            }
            if (be instanceof net.minecraft.world.level.block.entity.SignBlockEntity s) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntitySign(s);
            if (be instanceof net.minecraft.world.level.block.entity.SkullBlockEntity s) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntitySkull(s);
            if (be instanceof net.minecraft.world.level.block.entity.BannerBlockEntity b) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityBanner(b);
            if (be instanceof net.minecraft.world.level.block.entity.SpawnerBlockEntity s) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityMobSpawner(s);
            if (be instanceof net.minecraft.world.level.block.entity.HopperBlockEntity h) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityHopper(h);
            if (be instanceof net.minecraft.world.level.block.entity.DropperBlockEntity d) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityDropper(d);
            if (be instanceof net.minecraft.world.level.block.entity.DispenserBlockEntity d) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityDispenser(d);
            if (be instanceof net.minecraft.world.level.block.entity.BedBlockEntity b) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityBed(b);
            if (be instanceof net.minecraft.world.level.block.piston.PistonMovingBlockEntity p) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityPiston(p);
            if (be instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity s) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityShulkerBox(s);
            if (be instanceof net.minecraft.world.level.block.entity.ComparatorBlockEntity c) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityComparator(c);
            if (be instanceof net.minecraft.world.level.block.entity.TheEndGatewayBlockEntity g) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityEndGateway(g);
            if (be instanceof net.minecraft.world.level.block.entity.TheEndPortalBlockEntity) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityEndPortal();
            if (be instanceof net.minecraft.world.level.block.entity.BeaconBlockEntity b) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityBeacon(b);
            if (be instanceof net.minecraft.world.level.block.entity.CommandBlockEntity c) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityCommandBlock(c);
            if (be instanceof net.minecraft.world.level.block.entity.StructureBlockEntity s) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityStructure(s);
            if (be instanceof net.minecraft.world.level.block.entity.EnderChestBlockEntity) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityEnderChest();
            if (be instanceof net.minecraft.world.level.block.entity.DaylightDetectorBlockEntity) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityDaylightDetector();
            if (be instanceof net.minecraft.world.level.block.entity.EnchantmentTableBlockEntity) return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityEnchantmentTable();
            if (be instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
                return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityChest(chest);
            }
            if (be instanceof net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity furnace) {
                return new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntityFurnace(furnace);
            }
            if (be instanceof net.minecraft.world.WorldlyContainer w) return new SidedInventoryView(w);
            if (be instanceof net.minecraft.world.Container c) return new InventoryView(c);
            // a modern chest or machine that is no Container but offers an item handler: the view answers the item handler capability
            if (ModernItems1122.offers(be) || ModernFluids1122.offers(be)) return new ItemsTile(be);
            // a modern machine without an inventory but with the energy capability: legacy generators and cables push into it
            if (ModernEnergy1122.offers(be)) return new ModernEnergy1122.EnergyTile(be);
        } catch (RuntimeException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/TileEntities").debug("No legacy view of {}: {}", be.getClass().getName(), e.toString());
        }
        return null;
    }

    /**
     * Views of blocks the game keeps no block entity for (a note block, a flower pot), per level and position. Held weakly: a view holds its world, and
     * reads the block again each time it is handed out, so it is kept only while legacy code has it.
     */
    private static final Map<net.minecraft.world.level.LevelAccessor, Map<Long, TileEntity>> BLOCK_VIEWS = new WeakHashMap<>();
    /** Per modern block: the 1.12.2 tile entity class its vanilla block had (from the vanilla table), or null. */
    private static final Map<net.minecraft.world.level.block.Block, java.util.Optional<Class<? extends TileEntity>>> BLOCK_TILES =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The view of a block that had a tile entity in 1.12.2 and has no block entity now (the note block keeps its note in the block state,
     * the flower pot its plant in the block): the class named by the vanilla table, bound to the position, or null.
     */
    public static TileEntity blockView(World world, net.minecraft.world.level.LevelAccessor level, net.minecraft.core.BlockPos p) {
        if (level == null) return null;
        var block = level.getBlockState(p).getBlock();
        if (block instanceof net.minecraft.world.level.block.EntityBlock) return null;
        var type = BLOCK_TILES.computeIfAbsent(block, TileViews1122::vanillaTile);
        if (type.isEmpty()) return null;
        TileEntity view;
        synchronized (BLOCK_VIEWS) {
            var at = BLOCK_VIEWS.computeIfAbsent(level, k -> new com.google.common.collect.MapMaker().weakValues().makeMap());
            view = at.get(p.asLong());
            if (view == null || view.getClass() != type.get()) {
                try {
                    view = type.get().getConstructor().newInstance();
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    return null;
                }
                at.put(p.asLong(), view);
            }
        }
        view.mcc$bind(world, new BlockPos(p.getX(), p.getY(), p.getZ()), null);
        refresh(view);
        return view;
    }

    private static java.util.Optional<Class<? extends TileEntity>> vanillaTile(net.minecraft.world.level.block.Block modern) {
        try {
            // only the game's own blocks: 1.12.2's vanilla blocks are among them
            var id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(modern);
            if (id == null || !"minecraft".equals(id.getNamespace())) return java.util.Optional.empty();
            var back = StatesBridge1122.toLegacy(modern.defaultBlockState());
            var legacy = back == null ? null : back.getBlock();
            String name = legacy == null || legacy.mcc$vanilla == null ? null : legacy.mcc$vanilla.get("te");
            if (name == null) return java.util.Optional.empty();
            Class<?> c = Class.forName("legacyconnector.v1_12_2.net.minecraft.tileentity." + name, false, TileViews1122.class.getClassLoader());
            return TileEntity.class.isAssignableFrom(c) ? java.util.Optional.of(c.asSubclass(TileEntity.class)) : java.util.Optional.empty();
        } catch (ClassNotFoundException | RuntimeException | LinkageError e) {
            return java.util.Optional.empty();
        }
    }

    /** Views of further block entity kinds, tried in order before the built-in ones. */
    private static final java.util.List<java.util.function.Function<BlockEntity, TileEntity>> FACTORIES = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void addFactory(java.util.function.Function<BlockEntity, TileEntity> factory) {
        FACTORIES.add(factory);
    }

    /** A modern block entity with an item/fluid handler capability and no container, as a legacy tile entity answering capabilities and RF. */
    public static final class ItemsTile extends TileEntity
            implements legacyconnector.v1_12_2.cofh.redstoneflux.api.IEnergyReceiver,
                       legacyconnector.v1_12_2.cofh.redstoneflux.api.IEnergyProvider {
        private final BlockEntity modern;

        ItemsTile(BlockEntity modern) {
            this.modern = modern;
        }

        @Override
        public boolean hasCapability(legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.Capability<?> capability,
                legacyconnector.v1_12_2.net.minecraft.util.EnumFacing facing) {
            if (capability == legacyconnector.v1_12_2.net.minecraftforge.items.CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return ModernItems1122.modern(modern, facing) != null;
            if (capability == legacyconnector.v1_12_2.net.minecraftforge.energy.CapabilityEnergy.ENERGY) return ModernEnergy1122.modern(modern, facing) != null;
            if (capability == legacyconnector.v1_12_2.net.minecraftforge.fluids.capability.CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) return ModernFluids1122.modern(modern, facing) != null;
            return super.hasCapability(capability, facing);
        }

        @Override
        public <T> T getCapability(legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.Capability<T> capability,
                legacyconnector.v1_12_2.net.minecraft.util.EnumFacing facing) {
            T items = ModernItems1122.capability(modern, capability, facing);
            if (items != null) return items;
            T fluids = ModernFluids1122.capability(modern, capability, facing);
            if (fluids != null) return fluids;
            T energy = ModernEnergy1122.capability(modern, capability, facing);
            return energy != null ? energy : super.getCapability(capability, facing);
        }

        @Override
        public boolean canConnectEnergy(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from) {
            return ModernEnergy1122.modern(modern, from) != null;
        }

        @Override
        public int receiveEnergy(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from, int maxReceive, boolean simulate) {
            var e = ModernEnergy1122.modern(modern, from);
            return e != null && maxReceive > 0 && e.canReceive() ? e.receiveEnergy(maxReceive, simulate) : 0;
        }

        @Override
        public int extractEnergy(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from, int maxExtract, boolean simulate) {
            var e = ModernEnergy1122.modern(modern, from);
            return e != null && maxExtract > 0 && e.canExtract() ? e.extractEnergy(maxExtract, simulate) : 0;
        }

        @Override
        public int getEnergyStored(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from) {
            var e = ModernEnergy1122.modern(modern, from);
            return e == null ? 0 : e.getEnergyStored();
        }

        @Override
        public int getMaxEnergyStored(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from) {
            var e = ModernEnergy1122.modern(modern, from);
            return e == null ? 0 : e.getMaxEnergyStored();
        }
    }

    /** A game block entity with an inventory (a barrel, a brewing stand, a mod's modern container) as a legacy inventory tile entity. */
    public static class InventoryView extends TileEntityLockableLoot
            implements legacyconnector.v1_12_2.cofh.redstoneflux.api.IEnergyReceiver,
                       legacyconnector.v1_12_2.cofh.redstoneflux.api.IEnergyProvider {
        private final net.minecraft.world.Container modern;
        private final NonNullList<ItemStack> items;

        InventoryView(net.minecraft.world.Container modern) {
            this.modern = modern;
            this.items = new ModernStackList1122(modern);
        }

        @Override
        protected NonNullList<ItemStack> getItems() {
            return items;
        }

        @Override
        public int getSizeInventory() {
            return modern.getContainerSize();
        }

        /** 1.12.2's limit was 64 (the modern default is 99). */
        @Override
        public int getInventoryStackLimit() {
            return Math.min(64, modern.getMaxStackSize());
        }

        /** The block entity's progress values (brewing time, fuel...): 1.12.2's getField/setField/getFieldCount. */
        private net.minecraft.world.inventory.ContainerData data() {
            for (Class<?> c = modern.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (var f : c.getDeclaredFields()) {
                    if (!net.minecraft.world.inventory.ContainerData.class.isAssignableFrom(f.getType()) || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                    try {
                        f.setAccessible(true);
                        return (net.minecraft.world.inventory.ContainerData) f.get(modern);
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        return null;
                    }
                }
            }
            return null;
        }

        @Override
        public int getField(int id) {
            var d = data();
            return d != null && id >= 0 && id < d.getCount() ? d.get(id) : 0;
        }

        @Override
        public void setField(int id, int value) {
            var d = data();
            if (d != null && id >= 0 && id < d.getCount()) d.set(id, value);
        }

        @Override
        public int getFieldCount() {
            var d = data();
            return d == null ? 0 : d.getCount();
        }

        @Override
        public boolean isItemValidForSlot(int index, ItemStack stack) {
            return modern.canPlaceItem(index, Stacks1122.toModern(stack));
        }

        @Override
        public String getName() {
            if (!(modern instanceof net.minecraft.world.Nameable n)) return "container";
            // 1.12.2 answered the translation key until the container was named (container.brewing)
            if (!n.hasCustomName() && n.getName().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t) return t.getKey();
            return n.getName().getString();
        }

        @Override
        public boolean hasCustomName() {
            return modern instanceof net.minecraft.world.Nameable n && n.hasCustomName();
        }

        @Override
        public void markDirty() {
            modern.setChanged();
        }

        @Override
        public boolean hasCapability(legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.Capability<?> capability,
                legacyconnector.v1_12_2.net.minecraft.util.EnumFacing facing) {
            if (modern instanceof BlockEntity be) {
                if (capability == legacyconnector.v1_12_2.net.minecraftforge.energy.CapabilityEnergy.ENERGY) return ModernEnergy1122.modern(be, facing) != null;
                if (capability == legacyconnector.v1_12_2.net.minecraftforge.items.CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) {
                    return ModernItems1122.modern(be, facing) != null || super.hasCapability(capability, facing);
                }
                if (capability == legacyconnector.v1_12_2.net.minecraftforge.fluids.capability.CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) {
                    return ModernFluids1122.modern(be, facing) != null;
                }
            }
            return super.hasCapability(capability, facing);
        }

        /** A modern machine with an inventory and the energy capability answers Forge Energy. */
        @Override
        public <T> T getCapability(legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.Capability<T> capability,
                legacyconnector.v1_12_2.net.minecraft.util.EnumFacing facing) {
            if (modern instanceof BlockEntity be) {
                T energy = ModernEnergy1122.capability(be, capability, facing);
                if (energy != null) return energy;
                // the block entity's own handler of the side (a barrel, a modern mod's chest), else the whole inventory
                T items = ModernItems1122.capability(be, capability, facing);
                if (items != null) return items;
                T fluids = ModernFluids1122.capability(be, capability, facing);
                if (fluids != null) return fluids;
            }
            return super.getCapability(capability, facing);
        }

        @Override
        public String getGuiID() {
            return "minecraft:container";
        }

        @Override
        public Container createContainer(InventoryPlayer playerInventory, EntityPlayer playerIn) {
            return null;
        }

        @Override
        public boolean canConnectEnergy(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from) {
            return modern instanceof BlockEntity be && ModernEnergy1122.modern(be, from) != null;
        }

        @Override
        public int receiveEnergy(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from, int maxReceive, boolean simulate) {
            var e = modern instanceof BlockEntity be ? ModernEnergy1122.modern(be, from) : null;
            return e != null && maxReceive > 0 && e.canReceive() ? e.receiveEnergy(maxReceive, simulate) : 0;
        }

        @Override
        public int extractEnergy(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from, int maxExtract, boolean simulate) {
            var e = modern instanceof BlockEntity be ? ModernEnergy1122.modern(be, from) : null;
            return e != null && maxExtract > 0 && e.canExtract() ? e.extractEnergy(maxExtract, simulate) : 0;
        }

        @Override
        public int getEnergyStored(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from) {
            var e = modern instanceof BlockEntity be ? ModernEnergy1122.modern(be, from) : null;
            return e == null ? 0 : e.getEnergyStored();
        }

        @Override
        public int getMaxEnergyStored(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing from) {
            var e = modern instanceof BlockEntity be ? ModernEnergy1122.modern(be, from) : null;
            return e == null ? 0 : e.getMaxEnergyStored();
        }
    }

    /** A game block entity whose slots differ per side (a brewing stand) as a legacy sided inventory. */
    public static final class SidedInventoryView extends InventoryView implements legacyconnector.v1_12_2.net.minecraft.inventory.ISidedInventory {
        private final net.minecraft.world.WorldlyContainer sided;

        SidedInventoryView(net.minecraft.world.WorldlyContainer modern) {
            super(modern);
            this.sided = modern;
        }

        @Override
        public int[] getSlotsForFace(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing side) {
            return sided.getSlotsForFace(side == null ? net.minecraft.core.Direction.UP : side.mcc$modern());
        }

        @Override
        public boolean canInsertItem(int index, ItemStack stack, legacyconnector.v1_12_2.net.minecraft.util.EnumFacing direction) {
            return sided.canPlaceItemThroughFace(index, Stacks1122.toModern(stack), direction == null ? null : direction.mcc$modern());
        }

        @Override
        public boolean canExtractItem(int index, ItemStack stack, legacyconnector.v1_12_2.net.minecraft.util.EnumFacing direction) {
            return sided.canTakeItemThroughFace(index, Stacks1122.toModern(stack), direction == null ? net.minecraft.core.Direction.DOWN : direction.mcc$modern());
        }
    }
}
