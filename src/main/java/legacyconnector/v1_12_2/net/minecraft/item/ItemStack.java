package legacyconnector.v1_12_2.net.minecraft.item;

import legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagCompound;

/** 1.12.2 {@code ItemStack}: an item, a count, a damage/metadata value and a tag. Converted to the modern stack at the boundaries. */
@com.google.gson.annotations.JsonAdapter(dev.modding.legacyconnector.v1_12_2.bridge.LegacyGson1122.ItemStackAdapter.class)
public final class ItemStack implements legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.ICapabilityProvider {
    public static final ItemStack EMPTY = new ItemStack((Item) null);

    private Item item;
    private int stackSize;
    private int itemDamage;
    private NBTTagCompound stackTagCompound;
    /**
     * The modern stack this one is a live view of (a stack in a hand, an inventory slot, ...), or null. Count and damage changes are
     * written through at once, tag changes when the bridges flush the views after a legacy callback ({@link
     * dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122#flushViews}).
     * When the modern stack does not carry {@link CapabilityHolder} (unit tests without Mixin), a weak reference avoids pinning the
     * fallback WeakHashMap key.
     */
    private net.minecraft.world.item.ItemStack mcc$backing;
    private java.lang.ref.WeakReference<net.minecraft.world.item.ItemStack> mcc$backingWeak;
    /** Unused on 1.20.1 where all stack metadata lives in NBT directly. */
    public net.minecraft.nbt.CompoundTag mcc$modernExtra;
    /** The stack came from a mod ore's deepslate variant: legacy code sees the ore's own item, the conversion back keeps the variant. */
    public boolean mcc$deepslate;
    /** Legacy-visible book data captured with a modern-only component, for change detection. */
    public net.minecraft.nbt.CompoundTag mcc$bookBaseline;
    /** The custom data of {@link #mcc$backing} the tag was last read from. */
    private Object mcc$seenData;
    /** The capabilities the item attached to this stack ({@code Item.initCapabilities}), made on first use. */
    private legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.ICapabilityProvider mcc$capabilities;
    private boolean mcc$capabilitiesMade;
    /** Phantom: the item's registry delegate (1.12 kept it on the stack). */
    @Deprecated private legacyconnector.v1_12_2.net.minecraftforge.registries.IRegistryDelegate<Item> delegate;

    public static legacyconnector.v1_12_2.net.minecraftforge.registries.IRegistryDelegate<Item> mcc$get$delegate(ItemStack stack) {
        Item item = stack.getItem();
        return item == null ? null : item.delegate;
    }
    /** Forge's decimal format for attribute tooltips. */
    public static final java.text.DecimalFormat DECIMALFORMAT = new java.text.DecimalFormat("#.##");

    public ItemStack(Item item) {
        this(item, 1);
    }

    public ItemStack(Item item, int amount) {
        this(item, amount, 0);
    }

    public ItemStack(Item item, int amount, int meta) {
        this.item = item;
        this.stackSize = item == null ? 0 : amount;
        this.itemDamage = meta;
    }


    public ItemStack(legacyconnector.v1_12_2.net.minecraft.block.Block block) {
        this(block, 1);
    }

    public ItemStack(legacyconnector.v1_12_2.net.minecraft.block.Block block, int amount) {
        this(block, amount, 0);
    }

    public ItemStack(legacyconnector.v1_12_2.net.minecraft.block.Block block, int amount, int meta) {
        this(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.itemOf(block), amount, meta);
    }

    public ItemStack(NBTTagCompound tag) {
        this((Item) null);
        if (tag != null && tag.hasKey("id")) {
            Item found;
            if (tag.hasKey("id", 99)) {
                found = Item.getItemById(tag.getShort("id"));
            } else {
                String idStr = tag.getString("id");
                found = idStr.isEmpty() ? null : dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.ITEMS.getValue(
                        new legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation(idStr));
            }
            if (found != null) {
                this.item = found;
                this.stackSize = tag.getByte("Count");
                this.itemDamage = Math.max(0, tag.getShort("Damage"));
                if (tag.hasKey("tag", 10)) this.stackTagCompound = tag.getCompoundTag("tag");
                if (tag.hasKey("ForgeCaps", 10)) this.mcc$capNbt = tag.getCompoundTag("ForgeCaps");
                this.mcc$deepslate = tag.getBoolean("mcc$deepslate");
            }
        }
    }

    public boolean isEmpty() {
        var b = mcc$backing();
        if (b != null) stackSize = b.getCount();
        return this == EMPTY || item == null || item == legacyconnector.v1_12_2.net.minecraft.init.Items.AIR || stackSize <= 0;
    }

    /** Binds this stack as a live view of a modern stack (see {@link #mcc$backing}). */
    public void mcc$bind(net.minecraft.world.item.ItemStack backing) {
        if ((Object) backing instanceof CapabilityHolder) {
            this.mcc$backing = backing;
            this.mcc$backingWeak = null;
        } else {
            this.mcc$backing = null;
            this.mcc$backingWeak = backing == null ? null : new java.lang.ref.WeakReference<>(backing);
        }
        this.mcc$seenData = backing.getTag() == null ? null : backing.getTag().copy();
        this.mcc$seenStored = dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.snapshot(backing);
        this.mcc$seenTag = stackTagCompound == null ? null : stackTagCompound.mcc$modern().copy();
    }

    /** The tag as last read or written, so an unchanged tag is not written back. */
    private net.minecraft.nbt.CompoundTag mcc$seenTag;
    private java.util.Map<net.minecraft.world.item.enchantment.Enchantment, Integer> mcc$seenStored;
    private boolean mcc$storedPending;

    public net.minecraft.world.item.ItemStack mcc$backing() {
        if (mcc$backing != null) return mcc$backing;
        return mcc$backingWeak == null ? null : mcc$backingWeak.get();
    }

    public boolean mcc$bookFieldsChanged() {
        return !dev.modding.legacyconnector.v1_12_2.bridge.WrittenBooks1122.sameFields(mcc$seenTag,
                stackTagCompound == null ? null : stackTagCompound.mcc$modern());
    }

    /** Re-reads the tag when modern code changed the backing stack's data since the last read; marks the view for flushing. */
    private void mcc$refreshTag() { mcc$refreshTag(true); }

    private void mcc$refreshTag(boolean markTouched) {
        var b = mcc$backing();
        if (b == null) return;
        net.minecraft.nbt.CompoundTag data = b.getTag();
        boolean dataChanged = !java.util.Objects.equals(data, mcc$seenData);
        if (dataChanged) {
            mcc$seenData = data == null ? null : data.copy();
            stackTagCompound = data == null ? null : new NBTTagCompound(data.copy());
            mcc$seenTag = stackTagCompound == null ? null : stackTagCompound.mcc$modern().copy();
        }
        var stored = dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.snapshot(b);
        var current = stackTagCompound == null ? null : stackTagCompound.mcc$modern();
        if ((dataChanged || !java.util.Objects.equals(stored, mcc$seenStored)) && java.util.Objects.equals(current, mcc$seenTag)) {
            var merged = dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.mergeFromModern(b, current);
            stackTagCompound = merged == null || merged.isEmpty() ? null : new NBTTagCompound(merged);
            mcc$seenTag = merged == null || merged.isEmpty() ? null : merged.copy();
            mcc$seenStored = stored;
        }
    }


    /** Writes the tag of a view back into its modern stack. */
    public void mcc$commit() {
        var b = mcc$backing();
        if (b == null || b.isEmpty()) return;
        net.minecraft.nbt.CompoundTag now = stackTagCompound == null || stackTagCompound.isEmpty() ? null : stackTagCompound.mcc$modern();
        if (java.util.Objects.equals(now, mcc$seenTag == null || mcc$seenTag.isEmpty() ? null : mcc$seenTag)) {
            if (mcc$storedPending) {
                var pending = now == null ? new net.minecraft.nbt.CompoundTag() : now.copy();
                String key = dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.keyFor(b);
                if (!pending.contains(key, 9)) pending.put(key, new net.minecraft.nbt.ListTag());
                mcc$storedPending = !dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.anyToModern(pending, b);
                mcc$seenStored = dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.snapshot(b);
            }
            return;
        }
        var before = mcc$seenTag;
        var current = b.getTag();
        if (!java.util.Objects.equals(current, mcc$seenData)) {
            net.minecraft.nbt.CompoundTag merged = current == null ? new net.minecraft.nbt.CompoundTag() : current.copy();
            java.util.Set<String> keys = new java.util.HashSet<>();
            if (before != null) keys.addAll(before.getAllKeys());
            if (now != null) keys.addAll(now.getAllKeys());
            for (String k : keys) {
                net.minecraft.nbt.Tag mine = now == null ? null : now.get(k);
                if (java.util.Objects.equals(before == null ? null : before.get(k), mine)) continue;
                if (mine == null) merged.remove(k);
                else merged.put(k, mine.copy());
            }
            now = merged.isEmpty() ? null : merged;
            if (stackTagCompound == null) {
                if (now != null) stackTagCompound = new NBTTagCompound(now.copy());
            } else {
                net.minecraft.nbt.CompoundTag back = stackTagCompound.mcc$modern();
                for (String k : new java.util.ArrayList<>(back.getAllKeys())) if (!merged.contains(k)) back.remove(k);
                for (String k : merged.getAllKeys()) if (!java.util.Objects.equals(back.get(k), merged.get(k))) back.put(k, merged.get(k).copy());
            }
        }
        mcc$seenTag = now == null ? null : now.copy();
        if (stackTagCompound == null || stackTagCompound.isEmpty()) b.setTag(null);
        else b.setTag(stackTagCompound.mcc$modern().copy());
        if (now != null) {
            dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.displayToModern(now, b);
        }
        if (b.is(net.minecraft.world.item.Items.WRITTEN_BOOK) && now != null) {
            dev.modding.legacyconnector.v1_12_2.bridge.WrittenBooks1122.toModern(now, b);
        }
        String enchKey = dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.keyFor(b);
        if (!java.util.Objects.equals(before == null ? null : before.get(enchKey), now == null ? null : now.get(enchKey))) {
            if (now == null || !now.contains(enchKey, 9)) {
                now = now == null ? new net.minecraft.nbt.CompoundTag() : now.copy();
                now.put(enchKey, new net.minecraft.nbt.ListTag());
            }
            mcc$storedPending = !dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.anyToModern(now, b);

        }
        mcc$seenStored = dev.modding.legacyconnector.v1_12_2.bridge.StoredEnchantments1122.snapshot(b);
        mcc$seenData = b.getTag() == null ? null : b.getTag().copy();
    }


    private void mcc$writeCount() {
        var b = mcc$backing();
        if (b != null) b.setCount(Math.max(0, stackSize));
    }

    /** Minecraft 1.9 to 1.10: replaces the stack's item. */
    public void setItem(Item item) {
        this.item = item;
        var b = mcc$backing();
        if (b != null && item != null) dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.followItem(this, b);
        mcc$changed();
    }

    /** The item of the stack; an empty stack has the air item (mods read the registry name of any stack's item). */
    public Item getItem() {
        return item != null ? item : legacyconnector.v1_12_2.net.minecraft.init.Items.AIR;
    }

    public int getCount() {
        return isEmpty() ? 0 : stackSize;
    }

    public void setCount(int count) {
        this.stackSize = count;
        mcc$changed();
        mcc$writeCount();
    }

    public void grow(int count) {
        var b = mcc$backing();
        if (b != null) stackSize = b.getCount();
        this.stackSize += count;
        mcc$changed();
        mcc$writeCount();
    }

    public void shrink(int count) {
        var b = mcc$backing();
        if (b != null) stackSize = b.getCount();
        this.stackSize -= count;
        mcc$changed();
        mcc$writeCount();
    }

    /**
     * Where a stack read from a modern inventory goes back to when it changes (a player's held item, an inventory slot): the
     * legacy code holds the very stack the slot had in 1.12.2 and shrinks or damages it in place.
     */
    private transient java.util.function.Consumer<ItemStack> mcc$sink;

    public ItemStack mcc$bind(java.util.function.Consumer<ItemStack> sink) {
        if (this != EMPTY) this.mcc$sink = sink;
        return this;
    }

    private void mcc$changed() {
        var sink = mcc$sink;
        if (sink != null) sink.accept(this);
    }

    public int getMetadata() {
        return mcc$rawDamage();
    }

    /** Forge: the item decides where a stack's damage lives ({@code Item.getDamage}). */
    public int getItemDamage() {
        return item == null ? mcc$rawDamage() : item.getDamage(this);
    }

    public void setItemDamage(int damage) {
        if (item == null) mcc$setRawDamage(damage);
        else item.setDamage(this, damage);
    }

    /** The stored damage/metadata value (read through to a view's modern stack for damageable items). */
    public int mcc$rawDamage() {
        if (item != null && item.mcc$stackView != null && getTagCompound() != null) {
            int shown = item.mcc$stackView.damage(stackTagCompound.mcc$modern());
            if (shown >= 0) return shown;
        }
        var b = mcc$backing();
        if (b != null && (mcc$worn(b) || mcc$stackDurability())) itemDamage = b.getDamageValue();
        return itemDamage;
    }

    private static boolean mcc$worn(net.minecraft.world.item.ItemStack b) {
        return b.isDamageableItem();
    }

    /** The item's durability depends on the stack: its damage lives in the modern stack's damage value although that item has no durability. */
    private boolean mcc$stackDurability() {
        return item != null && dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.stackDurability(item);
    }

    public void mcc$setRawDamage(int damage) {
        if (item != null && item.mcc$stackView != null && getTagCompound() != null
                && item.mcc$stackView.setDamage(stackTagCompound.mcc$modern(), Math.max(0, damage))) {
            mcc$changed();
            return;
        }
        this.itemDamage = damage;
        mcc$changed();
        var b = mcc$backing();
        if (b != null && (mcc$worn(b) || mcc$stackDurability())) b.setDamageValue(Math.max(0, damage));
        else if (b != null && !b.isEmpty() && item != null) dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.followSubtype(this, b, damage);
    }

    public int getMaxStackSize() {
        return item == null ? 64 : item.getItemStackLimit(this);
    }

    public int getMaxDamage() {
        return item == null ? 0 : item.getMaxDamage(this);
    }

    public boolean isItemStackDamageable() {
        if (item == null || item.getMaxDamage(this) <= 0) return false;
        NBTTagCompound tag = getTagCompound();
        return tag == null || !tag.getBoolean("Unbreakable");
    }

    public boolean isStackable() {
        return getMaxStackSize() > 1 && (!isItemStackDamageable() || !isItemDamaged());
    }

    public boolean isItemDamaged() {
        return isItemStackDamageable() && item.isDamaged(this); // Forge asks the item (default: its damage is above 0)
    }

    public boolean hasTagCompound() {
        mcc$refreshTag();
        return stackTagCompound != null;
    }

    public NBTTagCompound getTagCompound() {
        mcc$refreshTag();
        return stackTagCompound;
    }

    public void setTagCompound(NBTTagCompound tag) {
        this.stackTagCompound = tag;
        mcc$changed();
        if (mcc$backing() != null) mcc$commit();
    }

    public void setTagInfo(String key, legacyconnector.v1_12_2.net.minecraft.nbt.NBTBase value) {
        mcc$refreshTag();
        if (stackTagCompound == null) stackTagCompound = new NBTTagCompound();
        stackTagCompound.setTag(key, value);
        mcc$changed();
        if (mcc$backing() != null) mcc$commit();
    }

    public NBTTagCompound getSubCompound(String key) {
        mcc$refreshTag();
        return stackTagCompound != null && stackTagCompound.hasKey(key, 10) ? stackTagCompound.getCompoundTag(key) : null;
    }

    public void removeSubCompound(String key) {
        mcc$refreshTag();
        if (stackTagCompound != null && stackTagCompound.hasKey(key, 10)) stackTagCompound.removeTag(key);
        if (mcc$backing() != null) mcc$commit();
    }

    public boolean hasDisplayName() {
        NBTTagCompound display = getSubCompound("display");
        return display != null && display.hasKey("Name", 8);
    }

    public ItemStack setStackDisplayName(String name) {
        getOrCreateSubCompound("display").setString("Name", name);
        if (mcc$backing() != null) mcc$commit();
        return this;
    }

    public void clearCustomName() {
        NBTTagCompound display = getSubCompound("display");
        if (display != null) {
            display.removeTag("Name");
            if (display.isEmpty()) removeSubCompound("display");
        }
        if (mcc$backing() != null) mcc$commit();
    }

    public int getRepairCost() {
        NBTTagCompound tag = getTagCompound();
        return tag != null && tag.hasKey("RepairCost", 3) ? tag.getInteger("RepairCost") : 0;
    }

    public void setRepairCost(int cost) {
        mcc$refreshTag();
        if (stackTagCompound == null) stackTagCompound = new NBTTagCompound();
        stackTagCompound.setInteger("RepairCost", cost);
        if (mcc$backing() != null) mcc$commit();
    }

    public EnumRarity getRarity() {
        return getItem().getRarity(this);
    }

    public boolean hasEffect() {
        return getItem().hasEffect(this);
    }

    public boolean isItemEnchantable() {
        return getItem().isEnchantable(this) && !isItemEnchanted();
    }

    public int getMaxItemUseDuration() {
        return getItem().getMaxItemUseDuration(this);
    }

    public EnumAction getItemUseAction() {
        return getItem().getItemUseAction(this);
    }

    public float getDestroySpeed(legacyconnector.v1_12_2.net.minecraft.block.state.IBlockState state) {
        return getItem().getDestroySpeed(this, state);
    }

    public boolean canHarvestBlock(legacyconnector.v1_12_2.net.minecraft.block.state.IBlockState state) {
        return getItem().canHarvestBlock(state, this);
    }

    public legacyconnector.v1_12_2.net.minecraft.util.EnumActionResult onItemUse(legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player,
            legacyconnector.v1_12_2.net.minecraft.world.World world, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos,
            legacyconnector.v1_12_2.net.minecraft.util.EnumHand hand, legacyconnector.v1_12_2.net.minecraft.util.EnumFacing side, float hitX, float hitY,
            float hitZ) {
        return getItem().onItemUse(player, world, pos, hand, side, hitX, hitY, hitZ);
    }

    public legacyconnector.v1_12_2.net.minecraft.util.ActionResult<ItemStack> useItemRightClick(legacyconnector.v1_12_2.net.minecraft.world.World world,
            legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player, legacyconnector.v1_12_2.net.minecraft.util.EnumHand hand) {
        return getItem().onItemRightClick(world, player, hand);
    }

    /** The player let go of the use key (bow release): the item's own handler runs. */
    public void onPlayerStoppedUsing(legacyconnector.v1_12_2.net.minecraft.world.World world, legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase entity,
            int timeLeft) {
        getItem().onPlayerStoppedUsing(this, world, entity, timeLeft);
    }

    public ItemStack onItemUseFinish(legacyconnector.v1_12_2.net.minecraft.world.World world, legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase entity) {
        return getItem().onItemUseFinish(this, world, entity);
    }

    public void onBlockDestroyed(legacyconnector.v1_12_2.net.minecraft.world.World world, legacyconnector.v1_12_2.net.minecraft.block.state.IBlockState state,
            legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos, legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player) {
        getItem().onBlockDestroyed(this, world, state, pos, player);
    }

    public void hitEntity(legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase target, legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player) {
        getItem().hitEntity(this, target, player);
    }

    public boolean interactWithEntity(legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player,
            legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase target, legacyconnector.v1_12_2.net.minecraft.util.EnumHand hand) {
        return getItem().itemInteractionForEntity(this, player, target, hand);
    }

    public void onCrafting(legacyconnector.v1_12_2.net.minecraft.world.World world, legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player, int amount) {
        getItem().onCreated(this, world, player);
    }

    public void updateAnimation(legacyconnector.v1_12_2.net.minecraft.world.World world, legacyconnector.v1_12_2.net.minecraft.entity.Entity entity, int slot,
            boolean selected) {
        getItem().onUpdate(this, world, entity, slot, selected);
    }

    public com.google.common.collect.Multimap<String, legacyconnector.v1_12_2.net.minecraft.entity.ai.attributes.AttributeModifier> getAttributeModifiers(
            legacyconnector.v1_12_2.net.minecraft.inventory.EntityEquipmentSlot slot) {
        mcc$refreshTag();
        com.google.common.collect.Multimap<String, legacyconnector.v1_12_2.net.minecraft.entity.ai.attributes.AttributeModifier> map;
        if (stackTagCompound != null && stackTagCompound.hasKey("AttributeModifiers", 9)) {
            // modifiers written to the stack replace the item's own (1.12)
            map = com.google.common.collect.HashMultimap.create();
            var list = stackTagCompound.getTagList("AttributeModifiers", 10);
            for (int i = 0; i < list.tagCount(); i++) {
                NBTTagCompound e = list.getCompoundTagAt(i);
                if (e.hasKey("Slot", 8) && !e.getString("Slot").equals(slot.getName())) continue;
                java.util.UUID id = e.getUniqueId("UUID");
                if (id == null || id.getLeastSignificantBits() == 0L || id.getMostSignificantBits() == 0L) continue;
                map.put(e.getString("AttributeName"), new legacyconnector.v1_12_2.net.minecraft.entity.ai.attributes.AttributeModifier(id,
                        e.getString("Name"), e.getDouble("Amount"), e.getInteger("Operation")));
            }
        } else {
            map = getItem().getAttributeModifiers(slot, this);
        }
        // Legacy return injectors capture this result local on both paths.
        return map;
    }

    /** Writes an attribute modifier on the stack (its {@code AttributeModifiers} list), for one equipment slot or any when null. */
    public void addAttributeModifier(String attributeName, legacyconnector.v1_12_2.net.minecraft.entity.ai.attributes.AttributeModifier modifier,
            legacyconnector.v1_12_2.net.minecraft.inventory.EntityEquipmentSlot equipmentSlot) {
        mcc$refreshTag();
        if (stackTagCompound == null) stackTagCompound = new NBTTagCompound();
        if (!stackTagCompound.hasKey("AttributeModifiers", 9)) stackTagCompound.setTag("AttributeModifiers", new legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagList());
        legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagList list = stackTagCompound.getTagList("AttributeModifiers", 10);
        NBTTagCompound e = new NBTTagCompound();
        e.setString("Name", modifier.getName());
        e.setDouble("Amount", modifier.getAmount());
        e.setInteger("Operation", modifier.getOperation());
        e.setUniqueId("UUID", modifier.getID());
        e.setString("AttributeName", attributeName);
        if (equipmentSlot != null) e.setString("Slot", equipmentSlot.getName());
        list.appendTag(e);
    }

    public boolean isItemEqualIgnoreDurability(ItemStack other) {
        return !isItemStackDamageable() ? isItemEqual(other) : !other.isEmpty() && item == other.item;
    }

    public static boolean areItemsEqualIgnoreDurability(ItemStack a, ItemStack b) {
        if (a == b) return true;
        return !a.isEmpty() && !b.isEmpty() && a.isItemEqualIgnoreDurability(b);
    }

    public static boolean areItemStackShareTagsEqual(ItemStack a, ItemStack b) {
        return areItemStackTagsEqual(a, b);
    }

    /** Forge: equal as the client sees them (the share tag instead of the full tag). */
    public static boolean areItemStacksEqualUsingNBTShareTag(ItemStack a, ItemStack b) {
        if (a.isEmpty() && b.isEmpty()) return true;
        return !a.isEmpty() && !b.isEmpty() && a.getCount() == b.getCount() && a.getItem() == b.getItem() && a.getItemDamage() == b.getItemDamage()
                && areItemStackShareTagsEqual(a, b);
    }

    /**
     * Whether the capability data of two stacks match (Forge): equal when both stacks' serializable capabilities save the same data, or
     * neither has any.
     */
    public boolean areCapsCompatible(ItemStack other) {
        var mine = mcc$capabilities() instanceof legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.CapabilityDispatcher d ? d : null;
        var theirs = other != null && other.mcc$capabilities() instanceof legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.CapabilityDispatcher d
                ? d : null;
        if (mine == null) return theirs == null || theirs.areCompatible(null);
        return mine.areCompatible(theirs);
    }

    /** The modern player behind a legacy entity, when it is one in creative mode. */
    private static boolean mcc$creative(legacyconnector.v1_12_2.net.minecraft.entity.Entity entity) {
        return entity != null && entity.mcc$entity instanceof net.minecraft.world.entity.player.Player p && p.getAbilities().instabuild;
    }

    /**
     * Damages the stack as 1.12 did: unbreaking may save the damage and a stack that breaks shrinks by one. A held view is damaged
     * through the modern stack (break animation, stats); creative players' stacks are not damaged.
     */
    public void damageItem(int amount, legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase entity) {
        if (mcc$creative(entity) || !isItemStackDamageable()) return;
        var b = mcc$backing();
        if (b != null && entity != null && entity.mcc$entity instanceof net.minecraft.world.entity.LivingEntity l
                && l.level() instanceof net.minecraft.server.level.ServerLevel) {
            net.minecraft.world.entity.EquipmentSlot slot = l.getMainHandItem() == b ? net.minecraft.world.entity.EquipmentSlot.MAINHAND
                    : l.getOffhandItem() == b ? net.minecraft.world.entity.EquipmentSlot.OFFHAND : null;
            if (slot != null) {
                b.hurtAndBreak(mcc$cappedDamage(amount), l, e -> {});
                return;
            }
        }
        if (attemptDamageItem(amount, new java.util.Random(), null)) {
            shrink(1);
            setItemDamage(0);
        }
    }

    /** Adds damage after unbreaking's chance to save each point; true when the stack broke. */
    public boolean attemptDamageItem(int amount, java.util.Random random, legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayerMP player) {
        if (!isItemStackDamageable()) return false;
        if (amount > 0) {
            int unbreaking = legacyconnector.v1_12_2.net.minecraft.enchantment.EnchantmentHelper.getEnchantmentLevel(
                    legacyconnector.v1_12_2.net.minecraft.enchantment.Enchantment.getEnchantmentByLocation("unbreaking"), this);
            // never more points than can still matter: a huge hit (an instant-kill source through ISpecialArmor) looped billions of times
            amount = (int) Math.min(amount, ((long) getMaxDamage() - getItemDamage() + 1) * (unbreaking + 1));
            int saved = 0;
            for (int i = 0; unbreaking > 0 && i < amount; i++) {
                if (random.nextInt(unbreaking + 1) > 0) saved++;
            }
            amount -= saved;
            if (amount <= 0) return false;
        }
        setItemDamage((int) Math.min((long) getItemDamage() + amount, (long) getMaxDamage() + 1));
        return getItemDamage() > getMaxDamage();
    }

    /** A damage amount cut to what can still matter for this stack (modern per-point loops stay short). */
    private int mcc$cappedDamage(int amount) {
        return (int) Math.max(0, Math.min(amount, ((long) getMaxDamage() - getItemDamage() + 1) * 4));
    }

    public boolean hasCapability(legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.Capability<?> capability,
            legacyconnector.v1_12_2.net.minecraft.util.EnumFacing facing) {
        var caps = mcc$capabilities();
        return caps != null && caps.hasCapability(capability, facing);
    }

    public <T> T getCapability(legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.Capability<T> capability,
            legacyconnector.v1_12_2.net.minecraft.util.EnumFacing facing) {
        var caps = mcc$capabilities();
        return caps == null ? null : caps.getCapability(capability, facing);
    }

    /** A modern stack's capability providers and cached 1.12.2 live view, stored directly on the modern stack so no static map leaks it. */
    public interface CapabilityHolder {
        CapabilityState legacyconnector$getCaps1122();
        void legacyconnector$setCaps1122(CapabilityState state);
        default Object legacyconnector$getView1122() { return null; }
        default void legacyconnector$setView1122(Object view) {}
    }

    public record CapabilityState(Item item, legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.ICapabilityProvider provider,
                                  NBTTagCompound saved) {
        public CapabilityState snapshot() {
            if (saved != null) return this; // immutable until a provider reads its own copy
            var tag = mcc$serializeCaps(provider);
            return tag == null ? null : new CapabilityState(item, null, tag);
        }
    }

    /** The modern stack this legacy one stands for (weak: a throw-away legacy stack must not keep it alive); capabilities are keyed on it. */
    private java.lang.ref.WeakReference<net.minecraft.world.item.ItemStack> mcc$capKey;
    /** Capability data handed over by {@link #copy()} (Forge: copy = serialise + deserialise the capabilities). */
    private NBTTagCompound mcc$capNbt;

    public void mcc$capKey(net.minecraft.world.item.ItemStack modern) {
        this.mcc$capKey = modern == null || modern.isEmpty() ? null : new java.lang.ref.WeakReference<>(modern);
    }

    /** The legacy stack {@link #mcc$capabilities} was made for, when that is another one. */
    private java.lang.ref.WeakReference<ItemStack> mcc$capMaker;

    /**
     * Many providers keep their state (energy, a tank) in the tag of the stack they were made for. That stack may have been a throw-away copy, or the view of a modern
     * stack that was replaced since: it stands for {@code key} from now on, so what the provider reads and writes is the stack in the game. Two copies stay copies.
     */
    private void mcc$follow(net.minecraft.world.item.ItemStack key) {
        ItemStack maker = mcc$capMaker == null ? null : mcc$capMaker.get();
        if (maker == null || maker == this || key == null || key.isEmpty() || maker.item != item) return;
        var myBacking = mcc$backing();
        var makerBacking = maker.mcc$backing();
        if (myBacking == key) mcc$commit(); // what this view changed is what the provider reads
        if (makerBacking == key) return;
        if (makerBacking != null || myBacking != null) maker.mcc$rebind(key);
    }

    /** Makes this stack, whatever it says, the live view of a modern stack. What it still had to write goes to the stack it was the view of. */
    public void mcc$rebind(net.minecraft.world.item.ItemStack modern) {
        if (mcc$backing() != modern) mcc$commit();
        mcc$bind(modern);
        mcc$seenData = this; // nothing the stack holds: it is read again before the next use

    }

    /** The provider {@code Item.initCapabilities} and {@code AttachCapabilitiesEvent<ItemStack>} attach to the stack, made once per stack as Forge did. */
    @SuppressWarnings("unchecked")
    private legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.ICapabilityProvider mcc$capabilities() {
        var currentBacking = mcc$backing();
        if (mcc$capabilitiesMade && mcc$capabilities != null && currentBacking != null) mcc$follow(currentBacking);
        if (!mcc$capabilitiesMade && !isEmpty()) {
            mcc$capabilitiesMade = true;
            net.minecraft.world.item.ItemStack key = currentBacking != null && !currentBacking.isEmpty() ? currentBacking : mcc$capKey == null ? null : mcc$capKey.get();
            var holder = (CapabilityHolder) (Object) key;
            if (holder != null) {
                var known = holder.legacyconnector$getCaps1122();
                if (known != null && known.item() == item) {
                    if (known.provider() != null) return mcc$capabilities = known.provider();
                    mcc$capNbt = (NBTTagCompound) known.saved().copy();
                }
            }
            try {
                NBTTagCompound tag = getTagCompound();
                NBTTagCompound capNbt = mcc$capNbt != null ? mcc$capNbt : tag != null && tag.hasKey("ForgeCaps", 10) ? tag.getCompoundTag("ForgeCaps") : null;
                var provider = item.initCapabilities(this, capNbt);
                // vanilla's buckets and the generated buckets had Forge's FluidBucketWrapper
                if (provider == null) provider = legacyconnector.v1_12_2.net.minecraftforge.fluids.FluidUtil.bucketCapabilities(this);
                var bus = legacyconnector.v1_12_2.net.minecraftforge.common.MinecraftForge.EVENT_BUS;
                java.util.Map<legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation, legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.ICapabilityProvider> attached = java.util.Map.of();
                if (bus.mcc$hasListeners(legacyconnector.v1_12_2.net.minecraftforge.event.AttachCapabilitiesEvent.Item.class)) {
                    var event = new legacyconnector.v1_12_2.net.minecraftforge.event.AttachCapabilitiesEvent.Item(getItem(), this);
                    bus.post(event);
                    attached = event.getCapabilities();
                }
                if (!attached.isEmpty() || provider instanceof legacyconnector.v1_12_2.net.minecraftforge.common.util.INBTSerializable<?>) {
                    var d = new legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.CapabilityDispatcher(attached, provider);
                    if (capNbt != null) {
                        try {
                            d.deserializeNBT(capNbt);
                        } catch (RuntimeException | LinkageError e) {
                            // the capabilities keep their defaults
                        }
                    }
                    provider = d;
                }
                mcc$capabilities = provider;
                if (provider != null) {
                    dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.mcc$pin(this);
                    if (holder != null) holder.legacyconnector$setCaps1122(new CapabilityState(item, provider, null));
                }
            } catch (RuntimeException | LinkageError e) {
                mcc$capabilities = null;
            }
        }
        return mcc$capabilities;
    }

    /** The capability data of this stack as Forge saved it ({@code ForgeCaps}), null when none is serializable. */
    private NBTTagCompound mcc$capsToNbt() {
        return mcc$serializeCaps(mcc$capabilities);
    }

    private static NBTTagCompound mcc$serializeCaps(legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.ICapabilityProvider p) {
        if (!(p instanceof legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.CapabilityDispatcher d)) return null;
        try {
            NBTTagCompound c = d.serializeNBT();
            return c != null && !c.getKeySet().isEmpty() ? c : null;
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** The display name as a translation key (display.LocName), translated where it is shown. */
    public ItemStack setTranslatableName(String key) {
        getOrCreateSubCompound("display").setString("LocName", key);
        return this;
    }

    /** The {@code ench} list: compounds of a numeric enchantment id and a level. */
    public legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagList getEnchantmentTagList() {
        mcc$refreshTag();
        return stackTagCompound != null ? stackTagCompound.getTagList("ench", 10) : new legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagList();
    }

    public void addEnchantment(legacyconnector.v1_12_2.net.minecraft.enchantment.Enchantment enchantment, int level) {
        if (stackTagCompound == null) stackTagCompound = new NBTTagCompound();
        if (!stackTagCompound.hasKey("ench", 9)) stackTagCompound.setTag("ench", new legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagList());
        legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagList list = stackTagCompound.getTagList("ench", 10);
        NBTTagCompound e = new NBTTagCompound();
        e.setShort("id", (short) legacyconnector.v1_12_2.net.minecraft.enchantment.Enchantment.getEnchantmentID(enchantment));
        e.setShort("lvl", (short) (byte) level);
        list.appendTag(e);
    }

    public NBTTagCompound getOrCreateSubCompound(String key) {
        mcc$refreshTag();
        if (stackTagCompound == null) stackTagCompound = new NBTTagCompound();
        if (!stackTagCompound.hasKey(key, 10)) stackTagCompound.setTag(key, new NBTTagCompound());
        return stackTagCompound.getCompoundTag(key);
    }

    /** Bounded snapshot for read-only diagnostics. Returns null when an exact lightweight copy cannot be made. */
    public ItemStack mcc$diagnosticCopy(int maxTagBytes) {
        if (isEmpty() || mcc$backing() != null || mcc$modernExtra != null || mcc$capNbt != null || mcc$capKey != null || mcc$capabilitiesMade) return null;
        NBTTagCompound tag = getTagCompound();
        if (tag != null && tag.mcc$modern().sizeInBytes() > maxTagBytes) return null;
        ItemStack snapshot = new ItemStack(item, stackSize, mcc$rawDamage());
        if (tag != null) snapshot.setTagCompound(tag.copy());
        return snapshot;
    }

    public ItemStack copy() {
        if (isEmpty()) return EMPTY;
        mcc$refreshTag();
        // Copy the stored metadata, not the item's potentially computed damage. Item.getDamage
        // may itself copy the stack (for example to inspect a fluid capability).
        ItemStack copy = new ItemStack(item, stackSize, mcc$rawDamage());
        if (stackTagCompound != null) copy.stackTagCompound = (NBTTagCompound) stackTagCompound.copy();
        NBTTagCompound caps = mcc$capsToNbt();
        if (caps != null) copy.mcc$capNbt = (NBTTagCompound) caps.copy();
        copy.mcc$deepslate = mcc$deepslate;
        var b = mcc$backing();
        copy.mcc$modernExtra = b != null && !b.isEmpty()
                ? dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.modernOnly(b) : mcc$modernExtra;
        copy.mcc$bookBaseline = b != null && !b.isEmpty()
                && b.hasTag() && b.getTag().contains("pages")
                ? (mcc$seenTag == null ? new net.minecraft.nbt.CompoundTag() : mcc$seenTag.copy())
                : mcc$bookBaseline == null ? null : mcc$bookBaseline.copy();
        return copy;
    }

    public ItemStack splitStack(int amount) {
        int n = Math.min(amount, stackSize);
        ItemStack out = copy();
        out.setCount(n);
        shrink(n);
        return out;
    }

    public boolean isItemEqual(ItemStack other) {
        return !other.isEmpty() && item == other.item && itemDamage == other.itemDamage;
    }

    public static boolean areItemsEqual(ItemStack a, ItemStack b) {
        return a.isEmpty() ? b.isEmpty() : !b.isEmpty() && a.isItemEqual(b);
    }

    public static boolean areItemStackTagsEqual(ItemStack a, ItemStack b) {
        if (a.isEmpty() && b.isEmpty()) return true;
        if (a.isEmpty() || b.isEmpty()) return false;
        if (!mcc$sameVariant(a, b)) return false;
        return a.stackTagCompound == null ? b.stackTagCompound == null : a.stackTagCompound.equals(b.stackTagCompound);
    }

    /**
     * Whether two stacks of the same item and metadata are one modern item: a deepslate ore reads as the ore's own item to legacy code
     * (recipes accept it), but it must not stack onto the stone one. Asked wherever stacks are compared for merging, with the tags.
     */
    public static boolean mcc$sameVariant(ItemStack a, ItemStack b) {
        return a.mcc$deepslate == b.mcc$deepslate || a.item != b.item || a.itemDamage != b.itemDamage
                || dev.modding.legacyconnector.core.flatten.RecipeCallers.matching();
    }

    public static boolean areItemStacksEqual(ItemStack a, ItemStack b) {
        if (a.isEmpty() && b.isEmpty()) return true;
        return !a.isEmpty() && !b.isEmpty() && a.stackSize == b.stackSize && a.item == b.item && a.itemDamage == b.itemDamage && areItemStackTagsEqual(a, b);
    }

    public String getUnlocalizedName() {
        return item == null ? "" : item.getUnlocalizedName(this);
    }

    public String getTranslationKey() {
        return item == null ? "" : item.getTranslationKey(this);
    }

    public boolean getHasSubtypes() {
        return getItem().getHasSubtypes();
    }

    /** Whether the stack carries a non-empty {@code ench} list. */
    public boolean isItemEnchanted() {
        return stackTagCompound != null && stackTagCompound.hasKey("ench", 9) && stackTagCompound.getTagList("ench", 10).tagCount() > 0;
    }

    public String getDisplayName() {
        NBTTagCompound display = getSubCompound("display");
        if (display != null && display.hasKey("Name", 8)) return display.getString("Name");
        if (item == null) return "";
        String n = item.getItemStackDisplayName(this);
        return n != null ? n : getUnlocalizedName();
    }

    public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        var b = mcc$backing();
        if (b != null) {
            stackSize = b.getCount();
            if (b.isDamageableItem()) itemDamage = b.getDamageValue();
            mcc$refreshTag(false);
        }
        var name = item == null ? null : item.getRegistryName();
        String idStr;
        if (name != null) {
            idStr = name.toString();
        } else if (item != null && item.mcc$vanillaModern != null) {
            var modernKey = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.mcc$vanillaModern);
            idStr = modernKey == null ? "minecraft:air" : modernKey.toString();
        } else {
            idStr = "minecraft:air";
        }
        tag.setString("id", idStr);
        tag.setByte("Count", (byte) stackSize);
        tag.setShort("Damage", (short) itemDamage);
        if (stackTagCompound != null) tag.setTag("tag", stackTagCompound);
        NBTTagCompound caps = mcc$capsToNbt();
        if (caps != null) tag.setTag("ForgeCaps", caps);
        if (mcc$deepslate) tag.setBoolean("mcc$deepslate", true);
        return tag;
    }

    @Override
    public String toString() {
        return stackSize + "x" + (item == null ? "air" : item.getUnlocalizedName()) + "@" + itemDamage;
    }

    public NBTTagCompound serializeNBT() {
        return writeToNBT(new NBTTagCompound());
    }

    public void deserializeNBT(NBTTagCompound tag) {
        ItemStack parsed = new ItemStack(tag);
        this.item = parsed.item;
        this.stackSize = parsed.stackSize;
        this.itemDamage = parsed.itemDamage;
        this.stackTagCompound = parsed.stackTagCompound;
        this.mcc$deepslate = parsed.mcc$deepslate;
    }

    // ------------------------------------------------------------------ more 1.12.2 / Forge stack API

    /** Forge: a stack with capability data (item capabilities keep their data in the stack tag, so the data is not needed). */
    public ItemStack(Item item, int amount, int meta, NBTTagCompound capNBT) {
        this(item, amount, meta);
    }

    private int mcc$animationsToGo;

    public int getAnimationsToGo() {
        return mcc$animationsToGo;
    }

    public void setAnimationsToGo(int animations) {
        this.mcc$animationsToGo = animations;
    }

    /** The name as a chat component: "[name]", italic when renamed. */
    public legacyconnector.v1_12_2.net.minecraft.util.text.ITextComponent getTextComponent() {
        var name = new legacyconnector.v1_12_2.net.minecraft.util.text.TextComponentString(getDisplayName());
        if (hasDisplayName()) name.getStyle().setItalic(true);
        return new legacyconnector.v1_12_2.net.minecraft.util.text.TextComponentString("[").appendSibling(name).appendText("]");
    }

    /** The item frame showing this stack (set by legacy frames; a view of a modern stack asks its modern frame). */
    private legacyconnector.v1_12_2.net.minecraft.entity.item.EntityItemFrame mcc$itemFrame;

    public boolean isOnItemFrame() {
        return getItemFrame() != null;
    }

    public legacyconnector.v1_12_2.net.minecraft.entity.item.EntityItemFrame getItemFrame() {
        if (mcc$itemFrame != null) return mcc$itemFrame;
        var b = mcc$backing();
        if (b != null && b.getFrame() != null
                && dev.modding.legacyconnector.v1_12_2.bridge.EntityBridge1122.wrap(b.getFrame()) instanceof legacyconnector.v1_12_2.net.minecraft.entity.item.EntityItemFrame f) {
            return f;
        }
        return null;
    }

    public void setItemFrame(legacyconnector.v1_12_2.net.minecraft.entity.item.EntityItemFrame frame) {
        this.mcc$itemFrame = frame;
        var b = mcc$backing();
        if (b != null && (frame == null || frame.mcc$entity instanceof net.minecraft.world.entity.decoration.ItemFrame)) b.setEntityRepresentation(frame == null ? null : frame.mcc$entity);
    }

    /** Adventure mode: whether the stack's {@code CanDestroy} list names the block. */
    public boolean canDestroy(legacyconnector.v1_12_2.net.minecraft.block.Block blockIn) {
        NBTTagCompound tag = getTagCompound();
        if (blockIn == null || tag == null || !tag.hasKey("CanDestroy", 9)) return false;
        var list = tag.getTagList("CanDestroy", 8);
        for (int i = 0; i < list.tagCount(); ++i) {
            if (legacyconnector.v1_12_2.net.minecraft.block.Block.getBlockFromName(list.getStringTagAt(i)) == blockIn) return true;
        }
        return false;
    }

    /** Adventure mode: whether the stack's {@code CanPlaceOn} list names the block. */
    public boolean canPlaceOn(legacyconnector.v1_12_2.net.minecraft.block.Block blockIn) {
        NBTTagCompound tag = getTagCompound();
        if (blockIn == null || tag == null || !tag.hasKey("CanPlaceOn", 9)) return false;
        var list = tag.getTagList("CanPlaceOn", 8);
        for (int i = 0; i < list.tagCount(); ++i) {
            if (legacyconnector.v1_12_2.net.minecraft.block.Block.getBlockFromName(list.getStringTagAt(i)) == blockIn) return true;
        }
        return false;
    }

    /** Forge: whether a sneaking player still activates the clicked block with this stack. */
    public boolean doesSneakBypassUse(legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess world, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos,
            legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player) {
        return isEmpty() || getItem().doesSneakBypassUse(this, world, pos, player);
    }

    public legacyconnector.v1_12_2.net.minecraft.util.EnumActionResult onItemUseFirst(legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer playerIn,
            legacyconnector.v1_12_2.net.minecraft.world.World worldIn, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos,
            legacyconnector.v1_12_2.net.minecraft.util.EnumHand hand, legacyconnector.v1_12_2.net.minecraft.util.EnumFacing side, float hitX, float hitY, float hitZ) {
        return getItem().onItemUseFirst(playerIn, worldIn, pos, side, hitX, hitY, hitZ, hand);
    }

    /**
     * The tooltip as 1.12.2 built it: the name (italic when renamed), the item's own lines, the enchantments, and with advanced
     * tooltips the durability and registry name. Server-safe (translations through the shim's I18n).
     */
    public java.util.List<String> getTooltip(legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer playerIn,
            legacyconnector.v1_12_2.net.minecraft.client.util.ITooltipFlag advanced) {
        java.util.List<String> list = new java.util.ArrayList<>();
        String s = getDisplayName();
        if (hasDisplayName()) s = "\u00a7o" + s;
        list.add(s + "\u00a7r");
        if (item != null) {
            try {
                item.addInformation(this, playerIn == null ? null : playerIn.getEntityWorld(), list, advanced);
            } catch (RuntimeException | LinkageError e) {
                // a tooltip that needs the client shows without the item's lines
            }
        }
        for (var e : legacyconnector.v1_12_2.net.minecraft.enchantment.EnchantmentHelper.getEnchantments(this).entrySet()) {
            if (e.getKey() != null) list.add(e.getKey().getTranslatedName(e.getValue()));
        }
        if (advanced != null && advanced.isAdvanced()) {
            if (isItemDamaged()) list.add("Durability: " + (getMaxDamage() - getItemDamage()) + " / " + getMaxDamage());
            var name = getItem().getRegistryName();
            if (name != null) list.add("\u00a78" + name);
        }
        return list;
    }

    /**
     * 1.8: uses the stack on a block. 1.12 items read the stack from the player's hand, so it is put there for the call when it is another one (mods use
     * stacks of their own through a fake player); what the hand holds after the call is what is left of it.
     */
    public boolean onItemUse(legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player, legacyconnector.v1_12_2.net.minecraft.world.World world, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos, legacyconnector.v1_12_2.net.minecraft.util.EnumFacing side, float hitX, float hitY, float hitZ) {
        if (isEmpty() || player == null) return false;
        var hand = legacyconnector.v1_12_2.net.minecraft.util.EnumHand.MAIN_HAND;
        ItemStack held = player.getHeldItem(hand);
        boolean swap = held != this;
        if (swap) player.setHeldItem(hand, this);
        try {
            return onItemUse(player, world, pos, hand, side, hitX, hitY, hitZ) == legacyconnector.v1_12_2.net.minecraft.util.EnumActionResult.SUCCESS;
        } finally {
            if (swap) {
                ItemStack left = player.getHeldItem(hand);
                if (left != this) setCount(left.isEmpty() ? 0 : left.getItem() == getItem() ? left.getCount() : getCount());
                player.setHeldItem(hand, held);
            }
        }
    }

    /** 1.8 had one list for every slot: here the one of the slot the item is made for. */
    public com.google.common.collect.Multimap<String, legacyconnector.v1_12_2.net.minecraft.entity.ai.attributes.AttributeModifier> getAttributeModifiers() {
        return getAttributeModifiers(legacyconnector.v1_12_2.net.minecraft.entity.EntityLiving.getSlotForItemStack(this));
    }
}
