package dev.modding.legacyconnector.v1_12_2.bridge;

import legacyconnector.v1_12_2.cofh.redstoneflux.api.IEnergyConnection;
import legacyconnector.v1_12_2.cofh.redstoneflux.api.IEnergyContainerItem;
import legacyconnector.v1_12_2.cofh.redstoneflux.api.IEnergyProvider;
import legacyconnector.v1_12_2.cofh.redstoneflux.api.IEnergyReceiver;
import legacyconnector.v1_12_2.net.minecraft.item.Item;
import legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntity;
import legacyconnector.v1_12_2.net.minecraft.util.EnumFacing;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.energy.IEnergyStorage;
import dev.modding.legacyconnector.api.internal.BuiltinAdapters;

/**
 * Redstone Flux (the 1.12.2 {@code cofh.redstoneflux.api}: the {@code IEnergyReceiver}/{@code IEnergyProvider} tiles and
 * {@code IEnergyContainerItem} items of Thermal Expansion, Thermal Dynamics, Mekanism's RF support, ...) as NeoForge's energy
 * capability, 1 RF = 1 FE. Forge Energy (a tile answering {@code CapabilityEnergy.ENERGY}) is handled before this by
 * {@code BuiltinAdapters.energy1122}; this is the fallback for tiles that only implement the RF interfaces.
 */
public final class EnergyBridge1122 {
    private EnergyBridge1122() {}

    /** The RF view of a tile for a side, or null when it is not an RF tile or does not connect on that side. */
    public static IEnergyStorage forTile(TileEntity tile, Direction side) {
        if (!(tile instanceof IEnergyReceiver) && !(tile instanceof IEnergyProvider)) return null;
        if (side != null) {
            EnumFacing from = EnumFacing.mcc$of(side);
            return tile instanceof IEnergyConnection c && !c.canConnectEnergy(from) ? null : new TileStorage(tile, from);
        }
        // a sideless query (a modern cable, a jade tooltip): Redstone Flux has no "unknown" side and its tiles index arrays by it,
        // so use the first side the tile connects on
        for (EnumFacing from : EnumFacing.values()) {
            if (!(tile instanceof IEnergyConnection c) || c.canConnectEnergy(from)) return new TileStorage(tile, from);
        }
        return null;
    }

    private static final ResourceLocation RF_ITEM_CAP_ID = new ResourceLocation("legacyconnector", "rf_item_1122");

    /** Attaches the energy item capability for 1.12.2 items implementing Redstone Flux's {@code IEnergyContainerItem}. */
    public static void onAttachItemCapabilities(AttachCapabilitiesEvent<ItemStack> event) {
        ItemStack stack = event.getObject();
        if (stack == null || stack.isEmpty()) return;
        Item legacy = ItemBridge1122.legacyOf(stack.getItem());
        if (!(legacy instanceof IEnergyContainerItem container)) return;
        event.addCapability(RF_ITEM_CAP_ID, new ICapabilityProvider() {
            private final LazyOptional<IEnergyStorage> opt = LazyOptional.of(() -> new ItemStorage(container, stack));
            @Override
            public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                return cap == ForgeCapabilities.ENERGY ? opt.cast() : LazyOptional.empty();
            }
        });
    }

    /** An RF tile as energy storage; every call goes to the live tile. */
    public record TileStorage(TileEntity tile, EnumFacing from) implements IEnergyStorage {
        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            return amount > 0 && tile instanceof IEnergyReceiver r ? BuiltinAdapters.clampTransfer(amount, r.receiveEnergy(from, amount, simulate)) : 0;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            return amount > 0 && tile instanceof IEnergyProvider p ? BuiltinAdapters.clampTransfer(amount, p.extractEnergy(from, amount, simulate)) : 0;
        }

        @Override
        public int getEnergyStored() {
            if (tile instanceof IEnergyReceiver r) return Math.max(0, r.getEnergyStored(from));
            return tile instanceof IEnergyProvider p ? Math.max(0, p.getEnergyStored(from)) : 0;
        }

        @Override
        public int getMaxEnergyStored() {
            if (tile instanceof IEnergyReceiver r) return Math.max(0, r.getMaxEnergyStored(from));
            return tile instanceof IEnergyProvider p ? Math.max(0, p.getMaxEnergyStored(from)) : 0;
        }

        @Override
        public boolean canExtract() {
            return tile instanceof IEnergyProvider;
        }

        @Override
        public boolean canReceive() {
            return tile instanceof IEnergyReceiver;
        }
    }

    /** An RF item stack as energy storage. The stack's data is the legacy item's state, so changes are flushed to it. */
    public record ItemStorage(IEnergyContainerItem item, net.minecraft.world.item.ItemStack stack) implements IEnergyStorage {
        private legacyconnector.v1_12_2.net.minecraft.item.ItemStack view() {
            return Stacks1122.fromModern(stack);
        }

        /** What the item changes has to reach the stack itself, not a copy. */
        private legacyconnector.v1_12_2.net.minecraft.item.ItemStack view(boolean simulate) {
            return simulate ? view() : Stacks1122.view(stack);
        }

        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            if (amount <= 0) return 0;
            int r = BuiltinAdapters.clampTransfer(amount, item.receiveEnergy(view(simulate), amount, simulate));
            if (!simulate && r > 0) Stacks1122.flushViews();
            return r;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            if (amount <= 0) return 0;
            int r = BuiltinAdapters.clampTransfer(amount, item.extractEnergy(view(simulate), amount, simulate));
            if (!simulate && r > 0) Stacks1122.flushViews();
            return r;
        }

        @Override
        public int getEnergyStored() {
            return Math.max(0, item.getEnergyStored(Stacks1122.view(stack)));
        }

        @Override
        public int getMaxEnergyStored() {
            return Math.max(0, item.getMaxEnergyStored(Stacks1122.view(stack)));
        }

        @Override
        public boolean canExtract() {
            return true;
        }

        @Override
        public boolean canReceive() {
            return true;
        }
    }
}
