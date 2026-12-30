package dev.modding.legacyconnector.v1_12_2.bridge;

import dev.modding.legacyconnector.core.data.CompatComponents;
import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122BlockItem;
import dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Item;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import legacyconnector.v1_12_2.net.minecraft.item.Item;
import legacyconnector.v1_12_2.net.minecraft.item.ItemStack;
import legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagCompound;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.server.ServerLifecycleHooks;

/**
 * Converts between 1.12.2 stacks (item, count, metadata, tag) and Minecraft 1.20.1 stacks
 * (flattened item, count, NBT tag).
 */
public final class Stacks1122 {
    private Stacks1122() {}

    public static net.minecraft.world.item.ItemStack toModern(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return net.minecraft.world.item.ItemStack.EMPTY;
        Item item = stack.getItem();
        net.minecraft.world.item.Item modern = ItemBridge1122.modern(item, stack.getMetadata());
        net.minecraft.world.item.Item later = LaterVanilla1122.ITEMS.modern(item);
        if (later != null) modern = later;
        if (modern == null && item instanceof legacyconnector.v1_12_2.net.minecraftforge.fluids.UniversalBucket) {
            return FluidBridge1122.modernUniversalBucket(stack);
        }
        if (modern == null) return net.minecraft.world.item.ItemStack.EMPTY;
        if (stack.mcc$deepslate) {
            var twin = TwinOres1122.deepslateForm(modern);
            if (twin != null) modern = twin;
        }
        var out = new net.minecraft.world.item.ItemStack(modern, stack.getCount());
        boolean subtypeItem = item.mcc$vanillaModern == null && item.getHasSubtypes() && ItemBridge1122.hasVariant(item, stack.getMetadata());
        if (modern == Items.FILLED_MAP) {
            out.getOrCreateTag().putInt("map", stack.getMetadata());
        }
        NBTTagCompound tag = stack.getTagCompound();
        if (tag != null) {
            CompoundTag data = tag.mcc$modern().copy();
            if (!data.isEmpty()) {
                if (out.hasTag()) {
                    CompoundTag existing = out.getTag();
                    for (String k : data.getAllKeys()) {
                        existing.put(k, data.get(k).copy());
                    }
                } else {
                    out.setTag(data);
                }
            }
            displayToModern(data, out);
            bookToModern(data, out);
        }
        // Damage lives outside the tag in 1.12. A copied modern tag can still carry the pre-repair value.
        if ((item.isDamageable() || item.mcc$vanillaModern != null && modern.canBeDepleted())
                && !(subtypeItem && !modern.canBeDepleted()) && out.getDamageValue() != stack.getMetadata()) {
            out.setDamageValue(stack.getMetadata());
        }
        if (item.mcc$vanillaModern == null && item.getHasSubtypes() && item.getMaxDamage() > 0 && stack.getMetadata() > 0
                && !ItemBridge1122.hasVariant(item, stack.getMetadata())) {
            out.getOrCreateTag().putInt(DAMAGE_VALUE, stack.getMetadata());
        }
        if (item.mcc$vanillaModern == null && stack.getMetadata() > 0 && stack.getMetadata() < Short.MAX_VALUE
                && !ItemBridge1122.hasVariant(item, stack.getMetadata())
                && item.getMaxDamage() <= 0 && !item.isDamageable() && !out.isDamageableItem()) {
            CompatComponents.setLegacyMeta(out, stack.getMetadata());
        }
        if (tag != null && out.is(Items.WRITTEN_BOOK)) {
            WrittenBooks1122.toModern(tag.mcc$modern(), out);
        }
        if (modern == Items.ENCHANTED_BOOK && tag != null) {
            StoredEnchantments1122.toModern(tag.mcc$modern(), out);
        } else if (tag != null && tag.mcc$modern().contains("ench", 9)) {
            StoredEnchantments1122.enchToModern(tag.mcc$modern(), out);
        }
        if (tag != null && out.getItem() instanceof SpawnEggItem) {
            out = spawnEggToModern(tag.mcc$modern(), out);
        }
        if (item.mcc$vanillaModern != null) {
            out = dev.modding.legacyconnector.core.crossversion.CrossVersion.withForeignDamage("1.12.2", out, stack.getMetadata());
        }
        for (Hook hook : HOOKS) out = hook.toModern(stack, out);
        return out;
    }

    /** On 1.20.1 all stack metadata lives in NBT directly; kept as a compatibility stub. */
    public static CompoundTag modernOnly(net.minecraft.world.item.ItemStack stack) {
        return null;
    }

    private static final String DAMAGE_VALUE = "mcc$damageValue";

    public interface Hook {
        net.minecraft.world.item.ItemStack toModern(ItemStack legacy, net.minecraft.world.item.ItemStack converted);
        void fromModern(net.minecraft.world.item.ItemStack modern, ItemStack legacy);
    }

    private static final List<Hook> HOOKS = new CopyOnWriteArrayList<>();

    public static void addHook(Hook hook) {
        HOOKS.add(hook);
    }

    /**
     * Converts 1.12 plain-string {@code display.Name} and {@code display.Lore} entries into 1.20.1 JSON text components
     * so tooltips and anvil names render properly.
     */
    public static void displayToModern(CompoundTag data, net.minecraft.world.item.ItemStack out) {
        if (!data.contains("display", 10)) return;
        CompoundTag display = data.getCompound("display");
        if (display.contains("Name", 8)) {
            String raw = display.getString("Name");
            if (!raw.startsWith("{") && !raw.startsWith("[") && !raw.startsWith("\"")) {
                out.setHoverName(legacyText(raw));
            }
        }
        if (display.contains("Lore", 9)) {
            ListTag list = display.getList("Lore", 8);
            ListTag jsonLore = new ListTag();
            boolean changed = false;
            for (int i = 0; i < list.size(); i++) {
                String line = list.getString(i);
                if (!line.startsWith("{") && !line.startsWith("[") && !line.startsWith("\"")) {
                    jsonLore.add(StringTag.valueOf(Component.Serializer.toJson(legacyText(line))));
                    changed = true;
                } else {
                    jsonLore.add(StringTag.valueOf(line));
                }
            }
            if (changed) {
                out.getOrCreateTagElement("display").put("Lore", jsonLore);
            }
        }
    }

    static net.minecraft.world.item.ItemStack spawnEggToModern(CompoundTag data, net.minecraft.world.item.ItemStack out) {
        if (!data.contains("EntityTag", 10)) return out;
        CompoundTag entityTag = data.getCompound("EntityTag").copy();
        String id = entityTag.getString("id");
        if (id.isEmpty()) return out;
        String modernId = Registries1122.modernEntityId(id);
        ResourceLocation key = ResourceLocation.tryParse(modernId);
        var type = key == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(key).orElse(null);
        if (type == null) return out;
        SpawnEggItem egg = SpawnEggItem.byId(type);
        if (egg != null && egg != out.getItem()) {
            net.minecraft.world.item.ItemStack next = new net.minecraft.world.item.ItemStack(egg, out.getCount());
            if (out.hasTag()) next.setTag(out.getTag().copy());
            out = next;
        }
        entityTag.putString("id", modernId);
        out.getOrCreateTag().put("EntityTag", entityTag);
        return out;
    }

    public static void bookToModern(CompoundTag data, net.minecraft.world.item.ItemStack out) {
        // On 1.20.1, writable books natively use the "pages" ListTag directly on stack NBT.
    }

    /** A string with section-sign formatting codes as a styled component. */
    public static Component legacyText(String text) {
        if (dev.modding.legacyconnector.core.PrivateUseColors.has(text)) return dev.modding.legacyconnector.core.PrivateUseColors.decode(text);
        if (text.indexOf('§') < 0) return Component.literal(text);
        var root = Component.empty();
        Style style = Style.EMPTY;
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) {
                ChatFormatting f = ChatFormatting.getByCode(Character.toLowerCase(text.charAt(++i)));
                if (f == null) continue;
                if (run.length() > 0) {
                    root.append(Component.literal(run.toString()).withStyle(style));
                    run.setLength(0);
                }
                style = f == ChatFormatting.RESET ? Style.EMPTY
                        : f.isColor() ? Style.EMPTY.applyFormat(f) : style.applyFormat(f);
            } else {
                run.append(c);
            }
        }
        if (run.length() > 0) root.append(Component.literal(run.toString()).withStyle(style));
        return root;
    }

    /** Fallback table only for unit tests where {@link ItemStack.CapabilityHolder} Mixin is not applied; values never hold strong key refs there. */
    private static final Map<net.minecraft.world.item.ItemStack, ItemStack> FALLBACK_VIEWS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<net.minecraft.world.item.ItemStack, WeakReference<ItemStack>> FALLBACK_WEAK_VIEWS =
            dev.modding.legacyconnector.core.LegacyConfig.perfWeakStackViews1122()
                    ? Collections.synchronizedMap(new WeakHashMap<>()) : null;
    private static final boolean WEAK_VIEWS_ENABLED = dev.modding.legacyconnector.core.LegacyConfig.perfWeakStackViews1122();
    private static final Set<ItemStack> TOUCHED = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    /** Keeps non-Mixin backing stacks alive while a dirty view still awaits {@link #flushViews()}. */
    private static final Map<ItemStack, net.minecraft.world.item.ItemStack> TOUCHED_BACKING = Collections.synchronizedMap(new IdentityHashMap<>());

    @SuppressWarnings("unchecked")
    public static ItemStack view(net.minecraft.world.item.ItemStack stack) {
        if (stack == null || stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack.CapabilityHolder holder = (Object) stack instanceof ItemStack.CapabilityHolder h ? h : null;
        ItemStack view = null;
        if (holder != null) {
            Object stored = holder.legacyconnector$getView1122();
            if (stored instanceof ItemStack direct) view = direct;
            else if (stored instanceof WeakReference<?> ref) view = (ItemStack) ref.get();
        } else {
            view = FALLBACK_VIEWS.get(stack);
            if (view == null && FALLBACK_WEAK_VIEWS != null) {
                var ref = FALLBACK_WEAK_VIEWS.get(stack);
                view = ref == null ? null : ref.get();
            }
        }
        if (view != null && view.getItem() == legacyOf(stack.getItem())) {
            if (view.mcc$backing() != stack) view.mcc$rebind(stack); // it followed another stack (its capabilities)
            return view;
        }
        view = fromModern(stack);
        if (view.isEmpty()) return view;
        view.mcc$bind(stack);
        if (holder != null) {
            holder.legacyconnector$setView1122(WEAK_VIEWS_ENABLED ? new WeakReference<>(view) : view);
        } else if (FALLBACK_WEAK_VIEWS != null) {
            FALLBACK_VIEWS.remove(stack);
            FALLBACK_WEAK_VIEWS.put(stack, new WeakReference<>(view));
        } else {
            FALLBACK_VIEWS.put(stack, view);
        }
        return view;
    }

    public static void mcc$pin(ItemStack view) {
        if (!WEAK_VIEWS_ENABLED) return;
        var backing = view.mcc$backing();
        if (backing == null || backing.isEmpty()) return;
        if ((Object) backing instanceof ItemStack.CapabilityHolder holder) {
            Object stored = holder.legacyconnector$getView1122();
            if (stored instanceof WeakReference<?> ref && ref.get() == view) holder.legacyconnector$setView1122(view);
            return;
        }
        if (FALLBACK_WEAK_VIEWS != null) {
            var ref = FALLBACK_WEAK_VIEWS.get(backing);
            if (ref != null && ref.get() == view) FALLBACK_VIEWS.put(backing, view);
        }
    }

    private static Item legacyOf(net.minecraft.world.item.Item item) {
        Item later = LaterVanilla1122.ITEMS.legacy(item);
        if (later != null) return later;
        if (item instanceof Legacy1122Item i) return i.legacy();
        if (item instanceof Legacy1122BlockItem b) return b.legacy();
        Object[] variant = Vanilla1122.legacyVariant(item);
        return variant != null ? (Item) variant[0] : Vanilla1122.legacyOf(item);
    }

    public static net.minecraft.world.item.ItemStack toModernLive(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return net.minecraft.world.item.ItemStack.EMPTY;
        var backing = stack.mcc$backing();
        if (backing != null && !backing.isEmpty()) {
            stack.mcc$commit();
            return backing;
        }
        return toModern(stack);
    }

    public static void followSubtype(ItemStack view, net.minecraft.world.item.ItemStack backing, int meta) {
        Item item = view.getItem();
        if (item == null || item.mcc$vanillaModern != null || item.isDamageable() || item.getMaxDamage() > 0) return;
        if (!ItemBridge1122.hasVariant(item, meta)) {
            if (meta > 0 && meta < Short.MAX_VALUE) CompatComponents.setLegacyMeta(backing, meta);
            else CompatComponents.removeLegacyMeta(backing);
            return;
        }
        CompatComponents.removeLegacyMeta(backing);
        net.minecraft.world.item.Item variant = ItemBridge1122.modern(item, meta);
        if (variant == null || variant == backing.getItem()) return;
        CompatComponents.switchVariant(backing, variant);
    }

    /**
     * A mod of 1.8 to 1.11.2 gave the stack a slot holds another item ({@code stack.setItem}): the modern stack becomes that item in place and keeps its
     * tag and other components, also while the mod has its count at 0 (used up, turned into the other item, count raised again).
     */
    public static void followItem(ItemStack view, net.minecraft.world.item.ItemStack backing) {
        if (backing == net.minecraft.world.item.ItemStack.EMPTY) return;
        int count = backing.getCount();
        if (count <= 0) backing.setCount(1); // a stack of 0 hides its item and components
        try {
            if (backing.isEmpty()) return;
            net.minecraft.world.item.ItemStack now = toModern(new ItemStack(view.getItem(), 1, view.mcc$rawDamage()));
            if (now.isEmpty() || now.getItem() == backing.getItem()) return;
            CompatComponents.switchVariant(backing, now.getItem());
            Integer meta = CompatComponents.getLegacyMeta(now);
            if (meta == null) CompatComponents.removeLegacyMeta(backing);
            else CompatComponents.setLegacyMeta(backing, meta);
        } finally {
            if (count <= 0) backing.setCount(count);
        }
    }

    public static void touched(ItemStack view) {
        TOUCHED.add(view);
        var b = view.mcc$backing();
        if (b != null && !((Object) b instanceof ItemStack.CapabilityHolder)) TOUCHED_BACKING.put(view, b);
    }

    public static void flushViews() {
        if (TOUCHED.isEmpty()) return;
        ItemStack[] views;
        synchronized (TOUCHED) {
            views = TOUCHED.toArray(new ItemStack[0]);
            TOUCHED.clear();
        }
        for (ItemStack v : views) {
            try {
                v.mcc$commit();
            } catch (RuntimeException e) {
                // ignore malformed tag commits
            } finally {
                TOUCHED_BACKING.remove(v);
            }
        }
    }

    public static ItemStack fromModern(net.minecraft.world.item.ItemStack stack) {
        if (stack == null || stack.isEmpty()) return ItemStack.EMPTY;
        Item legacy;
        int meta;
        boolean standIn = false;
        var stoneOre = dev.modding.legacyconnector.core.flatten.VanillaFlattening.stoneOreItem(stack.getItem());
        Item oreView = stoneOre == null ? null : Vanilla1122.legacyOf(stoneOre);
        if (oreView != null) {
            legacy = oreView;
            meta = 0;
        } else if (stack.getItem() instanceof Legacy1122Item i) {
            legacy = i.legacy();
            meta = i.meta();
        } else if (stack.getItem() instanceof Legacy1122BlockItem b) {
            legacy = b.legacy();
            meta = b.meta();
        } else if (LaterVanilla1122.ITEMS.legacy(stack.getItem()) != null) {
            legacy = LaterVanilla1122.ITEMS.legacy(stack.getItem());
            meta = 0;
        } else {
            Object[] variant = Vanilla1122.legacyVariant(stack.getItem());
            legacy = variant != null ? (Item) variant[0] : Vanilla1122.legacyOf(stack.getItem());
            if (legacy == null) {
                ItemStack bucket = FluidBridge1122.legacyBucketStack(stack);
                if (bucket != null) return bucket;
                standIn = true;
                legacy = Vanilla1122.standIn(dev.modding.legacyconnector.core.crossversion.CrossVersion.foreignBase("1.12.2", stack.getItem()));
            }
            meta = variant != null ? (Integer) variant[1] : 0;
        }
        if (!standIn && legacy.getHasSubtypes() && stack.getMaxDamage() <= 0 && variantMeta(stack.getItem()) >= 0) {
            // keeps the variant's subtype
        } else if (legacy.isDamageable() || stack.isDamageableItem()) {
            meta = stack.getDamageValue();
        }
        if (standIn) {
            int foreign = dev.modding.legacyconnector.core.crossversion.CrossVersion.foreignDamage("1.12.2", stack);
            if (foreign >= 0) meta = foreign;
        }
        CompoundTag rawTag = stack.getTag();
        if (stack.is(Items.FILLED_MAP) && rawTag != null && rawTag.contains("map", 99)) {
            meta = rawTag.getInt("map");
        }
        if (!standIn) {
            int legacyMeta = CompatComponents.getLegacyMetaOrDefault(stack, 0);
            if (legacyMeta > 0) meta = legacyMeta;
        }
        CompoundTag dataTag = rawTag == null ? null : rawTag.copy();
        if (dataTag != null && !standIn && dataTag.contains(DAMAGE_VALUE, 3)) {
            meta = dataTag.getInt(DAMAGE_VALUE);
            dataTag.remove(DAMAGE_VALUE);
            if (dataTag.isEmpty()) dataTag = null;
        }
        ItemStack out = new ItemStack(legacy, stack.getCount(), meta);
        if (dataTag != null && !dataTag.isEmpty()) out.setTagCompound(new NBTTagCompound(dataTag));
        if (stack.getItem() == Items.WRITTEN_BOOK && dataTag != null) {
            out.mcc$bookBaseline = dataTag.copy();
        }
        if (stack.getItem() == Items.ENCHANTED_BOOK) {
            StoredEnchantments1122.fromModern(stack, out);
        } else if (stack.isEnchanted() || !EnchantmentHelper.getEnchantments(stack).isEmpty()) {
            StoredEnchantments1122.enchFromModern(stack, out);
        }
        out.mcc$capKey(stack);
        out.mcc$deepslate = oreView != null || stack.getItem() instanceof dev.modding.legacyconnector.v1_12_2.adapter.TwinOreItem1122;
        for (Hook hook : HOOKS) hook.fromModern(stack, out);
        return out;
    }

    private static int variantMeta(net.minecraft.world.item.Item item) {
        if (item instanceof Legacy1122Item i) return i.meta();
        if (item instanceof Legacy1122BlockItem b) return b.meta();
        return -1;
    }

    public static HolderLookup.Provider registries() {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) return server.registryAccess();
        if (FMLEnvironment.dist != null && FMLEnvironment.dist.isClient()) {
            var client = StacksClient1122.registries();
            if (client != null) return client;
        }
        return RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }
}
