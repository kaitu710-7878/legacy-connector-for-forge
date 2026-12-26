package dev.modding.legacyconnector.api.internal;

import dev.modding.legacyconnector.api.LegacyApi;
import dev.modding.legacyconnector.api.LegacyCapabilities;
import dev.modding.legacyconnector.v1_12_2.bridge.TileEntityBridge1122;
import dev.modding.legacyconnector.v1_7_10.bridge.TileEntityBridge;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Exposes addon capability rules and built-in 1.7.10 / 1.12.2 adapters on Forge 1.20.1
 * via {@link AttachCapabilitiesEvent} for legacy host {@link BlockEntity} instances.
 */
public final class CapabilityRules implements LegacyCapabilities {
    private static final ResourceLocation CAP_ID = new ResourceLocation("legacyconnector", "legacy_tile_capabilities");

    private static final class Rule<T> {
        final String modId;
        final String className;
        final TileAdapter<T> adapter;
        private Class<?> resolved;
        private boolean tried;

        Rule(String modId, String className, TileAdapter<T> adapter) {
            this.modId = modId;
            this.className = className;
            this.adapter = adapter;
        }

        boolean matches(Object tile) {
            if (className == null) return true;
            if (!tried) {
                tried = true;
                resolved = LegacyApi.classOf(modId, className).orElse(null);
            }
            return resolved != null && resolved.isInstance(tile);
        }
    }

    private final Map<Capability<?>, List<Rule<?>>> rules = new LinkedHashMap<>();
    private static volatile Map<Capability<?>, List<Rule<?>>> resolvedRules;

    @Override
    public <T> void forTile(String modId, String tileClassName, Capability<T> capability, TileAdapter<T> adapter) {
        if (capability != null) rules.computeIfAbsent(capability, c -> new ArrayList<>()).add(new Rule<>(modId, tileClassName, adapter));
    }

    @Override
    public <T> void forAnyTile(Capability<T> capability, TileAdapter<T> adapter) {
        if (capability != null) rules.computeIfAbsent(capability, c -> new ArrayList<>()).add(new Rule<>(null, null, adapter));
    }

    public static void register(IEventBus gameBus) {
        gameBus.addGenericListener(BlockEntity.class, CapabilityRules::onAttachBlockEntity);
        gameBus.addGenericListener(net.minecraft.world.item.ItemStack.class, (AttachCapabilitiesEvent<net.minecraft.world.item.ItemStack> event) -> {
            var item = event.getObject().getItem();
            if (item instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyItemHolder) {
                dev.modding.legacyconnector.v1_7_10.bridge.EnergyBridge.onAttachItemCapabilities(event);
                dev.modding.legacyconnector.v1_7_10.bridge.FluidBridge.onAttachItemCapabilities(event);
            } else if (item == net.minecraft.world.item.Items.GLASS_BOTTLE
                    || item == net.minecraft.world.item.Items.POTION
                    || item == net.minecraft.world.item.Items.SPLASH_POTION) {
                dev.modding.legacyconnector.v1_7_10.bridge.FluidBridge.onAttachItemCapabilities(event);
            } else if (dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.legacyOf(item) != null) {
                dev.modding.legacyconnector.v1_12_2.bridge.ItemCapabilities1122.onAttachItemCapabilities(event);
                dev.modding.legacyconnector.v1_12_2.bridge.EnergyBridge1122.onAttachItemCapabilities(event);
            }
        });
    }

    private static Map<Capability<?>, List<Rule<?>>> allRules() {
        Map<Capability<?>, List<Rule<?>>> map = resolvedRules;
        if (map != null) return map;
        synchronized (CapabilityRules.class) {
            if (resolvedRules != null) return resolvedRules;
            CapabilityRules builtins = new CapabilityRules();
            builtins.forAnyTile(ForgeCapabilities.ITEM_HANDLER, LegacyCapabilities.INVENTORY_ITEMS);
            builtins.forAnyTile(ForgeCapabilities.FLUID_HANDLER, LegacyCapabilities.FLUIDS_1710);
            builtins.forAnyTile(ForgeCapabilities.ENERGY, LegacyCapabilities.RF_ENERGY);
            builtins.forAnyTile(ForgeCapabilities.ITEM_HANDLER, LegacyCapabilities.FORGE_ITEMS_1122);
            builtins.forAnyTile(ForgeCapabilities.FLUID_HANDLER, LegacyCapabilities.FORGE_FLUIDS_1122);
            builtins.forAnyTile(ForgeCapabilities.ENERGY, LegacyCapabilities.FORGE_ENERGY_1122);
            builtins.forAnyTile(ForgeCapabilities.ENERGY, LegacyCapabilities.RF_ENERGY_1122);

            CapabilityRules addons = new CapabilityRules();
            AddonHost.registerCapabilities(addons);

            Map<Capability<?>, List<Rule<?>>> combined = new LinkedHashMap<>();
            addons.rules.forEach((cap, list) -> combined.computeIfAbsent(cap, c -> new ArrayList<>()).addAll(list));
            builtins.rules.forEach((cap, list) -> combined.computeIfAbsent(cap, c -> new ArrayList<>()).addAll(list));
            resolvedRules = combined;
            return combined;
        }
    }

    private static void onAttachBlockEntity(AttachCapabilitiesEvent<BlockEntity> event) {
        BlockEntity be = event.getObject();
        BlockEntityType<?> type = be.getType();
        BlockEntityType<?> t1710 = TileEntityBridge.type();
        BlockEntityType<?> t1122 = TileEntityBridge1122.type();
        if ((t1710 == null || type != t1710) && (t1122 == null || type != t1122)) return;

        event.addCapability(CAP_ID, new ICapabilityProvider() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> @NotNull LazyOptional<T> getCapability(@NotNull Capability<T> cap, @Nullable Direction side) {
                List<Rule<?>> list = allRules().get(cap);
                if (list == null || list.isEmpty()) return LazyOptional.empty();
                Object tile = Convert.tileOf(be).orElse(null);
                if (tile == null) return LazyOptional.empty();
                for (Rule<?> r : list) {
                    try {
                        if (!r.matches(tile)) continue;
                        T result = ((TileAdapter<T>) r.adapter).adapt(tile, side, be);
                        if (result != null) return LazyOptional.of(() -> result);
                    } catch (RuntimeException | LinkageError ignored) {
                        // a broken capability implementation on a legacy tile must not crash adjacent pipes/hoppers
                    }
                }
                return LazyOptional.empty();
            }
        });
    }
}
