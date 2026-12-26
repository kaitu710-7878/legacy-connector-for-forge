package dev.modding.legacyconnector.v1_7_10.bridge;

import legacyconnector.v1_7_10.cofh.api.energy.IEnergyConnection;
import legacyconnector.v1_7_10.cofh.api.energy.IEnergyContainerItem;
import legacyconnector.v1_7_10.cofh.api.energy.IEnergyProvider;
import legacyconnector.v1_7_10.cofh.api.energy.IEnergyReceiver;
import legacyconnector.v1_7_10.net.minecraft.item.Item;
import legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntity;
import legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.energy.IEnergyStorage;

/**
 * CoFH RF API -> NeoForge Energy capability (1 RF = 1 FE). Legacy RF tiles and items expose {@code IEnergyStorage},
 * so modern cables, machines and chargers can push and pull energy.
 */
public final class EnergyBridge {
    private EnergyBridge() {}

    private static final ResourceLocation RF_ITEM_CAP_ID = new ResourceLocation("legacyconnector", "rf_item_1710");

    public static void onAttachItemCapabilities(AttachCapabilitiesEvent<ItemStack> event) {
        ItemStack stack = event.getObject();
        if (stack == null || stack.isEmpty()) return;
        Item legacy = ItemBridge.legacyItemOf(stack);
        if (!(legacy instanceof IEnergyContainerItem container)) return;
        event.addCapability(RF_ITEM_CAP_ID, new ICapabilityProvider() {
            private final LazyOptional<IEnergyStorage> opt = LazyOptional.of(() -> new ItemStorage(container, stack));
            @Override
            public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                return cap == ForgeCapabilities.ENERGY ? opt.cast() : LazyOptional.empty();
            }
        });
    }

    public static IEnergyStorage forTile(TileEntity legacy, Direction side) {
        if (!(legacy instanceof IEnergyReceiver) && !(legacy instanceof IEnergyProvider)) return null;
        if (side != null) {
            ForgeDirection from = ForgeDirection.getOrientation(side.get3DDataValue());
            return legacy instanceof IEnergyConnection c && !c.canConnectEnergy(from) ? null : new TileStorage(legacy, from);
        }
        // Sideless queries (modern probes, tooltips) must not pass ForgeDirection.UNKNOWN (ordinal 6)
        // because many 1.7.10 RF tiles index a 6-element side array directly.
        for (ForgeDirection from : ForgeDirection.VALID_DIRECTIONS) {
            if (!(legacy instanceof IEnergyConnection c) || c.canConnectEnergy(from)) return new TileStorage(legacy, from);
        }
        return null;
    }

    public record TileStorage(TileEntity tile, ForgeDirection from) implements IEnergyStorage {
        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            return amount > 0 && tile instanceof IEnergyReceiver r ? dev.modding.legacyconnector.api.internal.BuiltinAdapters.clampTransfer(amount, r.receiveEnergy(from, amount, simulate)) : 0;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            return amount > 0 && tile instanceof IEnergyProvider p ? dev.modding.legacyconnector.api.internal.BuiltinAdapters.clampTransfer(amount, p.extractEnergy(from, amount, simulate)) : 0;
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

    public record ItemStorage(IEnergyContainerItem item, net.minecraft.world.item.ItemStack stack) implements IEnergyStorage {
        private legacyconnector.v1_7_10.net.minecraft.item.ItemStack view() {
            return legacyconnector.v1_7_10.net.minecraft.item.ItemStack.mcc$wrap(stack);
        }

        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            return amount <= 0 ? 0 : dev.modding.legacyconnector.api.internal.BuiltinAdapters.clampTransfer(amount, item.receiveEnergy(view(), amount, simulate));
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            return amount <= 0 ? 0 : dev.modding.legacyconnector.api.internal.BuiltinAdapters.clampTransfer(amount, item.extractEnergy(view(), amount, simulate));
        }

        @Override
        public int getEnergyStored() {
            return Math.max(0, item.getEnergyStored(view()));
        }

        @Override
        public int getMaxEnergyStored() {
            return Math.max(0, item.getMaxEnergyStored(view()));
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
