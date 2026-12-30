package dev.modding.legacyconnector.v1_12_2.bridge;

import legacyconnector.v1_12_2.net.minecraft.item.Item;
import legacyconnector.v1_12_2.net.minecraftforge.energy.CapabilityEnergy;
import legacyconnector.v1_12_2.net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import legacyconnector.v1_12_2.net.minecraftforge.items.CapabilityItemHandler;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.items.IItemHandler;
import dev.modding.legacyconnector.api.internal.BuiltinAdapters;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Items of 1.12.2 mods that attach capabilities in {@code Item.initCapabilities} (fluid containers, battery items, backpacks) as NeoForge
 * item capabilities. Modern stacks are copied and re-created all the time, so nothing is cached: every call looks the legacy provider
 * up again on a view of the stack (the state lives in the stack's data) and writes changes back to it.
 */
public final class ItemCapabilities1122 {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/ItemCaps1122");

    private static final MethodType INIT_TYPE = MethodType.methodType(
            legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.ICapabilityProvider.class,
            legacyconnector.v1_12_2.net.minecraft.item.ItemStack.class,
            legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagCompound.class);
    private static final java.util.concurrent.atomic.AtomicInteger UNREADABLE_CLASSES = new java.util.concurrent.atomic.AtomicInteger();
    private static final ClassValue<Boolean> DECLARES_CAPABILITIES = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) { return inspectCapabilities(type); }
    };

    private ItemCapabilities1122() {}

    private static final ResourceLocation CAP_ID = new ResourceLocation("legacyconnector", "item_caps_1122");

    public static void onAttachItemCapabilities(AttachCapabilitiesEvent<ItemStack> event) {
        ItemStack stack = event.getObject();
        if (stack == null || stack.isEmpty()) return;
        Item legacy = ItemBridge1122.legacyOf(stack.getItem());
        if (legacy == null || !declaresCapabilities(legacy.getClass())) return;
        event.addCapability(CAP_ID, new ICapabilityProvider() {
            @Override
            public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                if (cap == ForgeCapabilities.FLUID_HANDLER_ITEM && holdsFluid(stack)) {
                    var f = FluidBridge1122.forStack(stack);
                    return f == null ? LazyOptional.empty() : LazyOptional.of(() -> f).cast();
                }
                if (cap == ForgeCapabilities.ENERGY && has(stack, CapabilityEnergy.ENERGY)) {
                    return LazyOptional.of(() -> new Energy(stack)).cast();
                }
                if (cap == ForgeCapabilities.ITEM_HANDLER && has(stack, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY)) {
                    return LazyOptional.of(() -> new Items(stack)).cast();
                }
                return LazyOptional.empty();
            }
        });
    }

    public static boolean declaresCapabilities(Class<?> type) {
        return DECLARES_CAPABILITIES.get(type);
    }

    /** Resolve just this method on the actual transformed class, without enumerating client-only signatures. */
    private static boolean inspectCapabilities(Class<?> type) {
        try {
            var lookup = MethodHandles.publicLookup();
            var method = lookup.findVirtual(type, "initCapabilities", INIT_TYPE);
            return lookup.revealDirect(method).getDeclaringClass() != Item.class;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            // a non-public item class: ask with the access of its own package
            try {
                var own = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
                return own.revealDirect(own.findVirtual(type, "initCapabilities", INIT_TYPE)).getDeclaringClass() != Item.class;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError alsoDenied) {
                // a package that is not opened to the layer
            }
            // Their original initCapabilities callback remains the authority when each capability is requested.
            return unreadable(type, failure.toString());
        }
    }

    private static boolean unreadable(Class<?> type, String reason) {
        if (UNREADABLE_CLASSES.incrementAndGet() <= 8) LOG.warn("Cannot resolve capabilities of {}; registering conservatively: {}", type.getName(), reason);
        return true;
    }

    /** A bucket that answers only the item capability keeps the bucket handler {@link FluidBridge1122#registerCapabilities} gives it. */
    private static boolean holdsFluid(ItemStack stack) {
        return has(stack, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY)
                || has(stack, CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY) && !FluidBridge1122.isBucket(stack.getItem());
    }

    private static boolean has(ItemStack stack, legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.Capability<?> capability) {
        try {
            return Stacks1122.view(stack).getCapability(capability, null) != null;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** Read-only queries reuse the cached live view; simulated transfers use a detached copy so buggy providers cannot mutate the slot. */
    private static legacyconnector.v1_12_2.net.minecraft.item.ItemStack readOnlyLegacy(ItemStack stack) {
        return Stacks1122.view(stack);
    }

    /** The stack to ask: its live view when the call changes something, since many providers keep their state in the tag of the stack they were made for. */
    private static legacyconnector.v1_12_2.net.minecraft.item.ItemStack legacy(ItemStack stack, boolean simulate) {
        return simulate ? Stacks1122.fromModern(stack) : Stacks1122.view(stack);
    }

    private record Energy(ItemStack stack) implements IEnergyStorage {
        private legacyconnector.v1_12_2.net.minecraftforge.energy.IEnergyStorage live() {
            var s = readOnlyLegacy(stack).getCapability(CapabilityEnergy.ENERGY, null);
            return s == null ? EMPTY : s;
        }

        private legacyconnector.v1_12_2.net.minecraftforge.energy.IEnergyStorage live(boolean simulate) {
            var s = legacy(stack, simulate).getCapability(CapabilityEnergy.ENERGY, null);
            return s == null ? EMPTY : s;
        }

        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            if (amount <= 0) return 0;
            int r = BuiltinAdapters.clampTransfer(amount, live(simulate).receiveEnergy(amount, simulate));
            if (!simulate) Stacks1122.flushViews();
            return r;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            if (amount <= 0) return 0;
            int r = BuiltinAdapters.clampTransfer(amount, live(simulate).extractEnergy(amount, simulate));
            if (!simulate) Stacks1122.flushViews();
            return r;
        }

        @Override
        public int getEnergyStored() {
            return Math.max(0, live().getEnergyStored());
        }

        @Override
        public int getMaxEnergyStored() {
            return Math.max(0, live().getMaxEnergyStored());
        }

        @Override
        public boolean canExtract() {
            return live().canExtract();
        }

        @Override
        public boolean canReceive() {
            return live().canReceive();
        }
    }

    private static final legacyconnector.v1_12_2.net.minecraftforge.energy.IEnergyStorage EMPTY = new legacyconnector.v1_12_2.net.minecraftforge.energy.EnergyStorage(0);

    private record Items(ItemStack stack) implements IItemHandler {
        private IItemHandler live() {
            var h = readOnlyLegacy(stack).getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
            return h == null ? new net.minecraftforge.items.ItemStackHandler(0) : BuiltinAdapters.wrapItems1122(h);
        }

        private IItemHandler live(boolean simulate) {
            var h = legacy(stack, simulate).getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
            return h == null ? new net.minecraftforge.items.ItemStackHandler(0) : BuiltinAdapters.wrapItems1122(h);
        }

        @Override
        public int getSlots() {
            return live().getSlots();
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return live().getStackInSlot(slot);
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack s, boolean simulate) {
            ItemStack r = live(simulate).insertItem(slot, s, simulate);
            if (!simulate) Stacks1122.flushViews();
            return r;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            ItemStack r = live(simulate).extractItem(slot, amount, simulate);
            if (!simulate) Stacks1122.flushViews();
            return r;
        }

        @Override
        public int getSlotLimit(int slot) {
            return live().getSlotLimit(slot);
        }

        @Override
        public boolean isItemValid(int slot, ItemStack s) {
            return live().isItemValid(slot, s);
        }
    }
}
