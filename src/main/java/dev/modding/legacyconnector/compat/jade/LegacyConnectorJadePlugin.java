package dev.modding.legacyconnector.compat.jade;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.BlockHitResult;
import java.util.ArrayList;
import java.util.List;
import legacyconnector.v1_7_10.mcp.mobius.waila.api.IWailaDataAccessor;
import legacyconnector.v1_7_10.mcp.mobius.waila.api.IWailaDataProvider;
import legacyconnector.v1_7_10.mcp.mobius.waila.api.IWailaEntityAccessor;
import legacyconnector.v1_7_10.mcp.mobius.waila.api.IWailaEntityProvider;
import legacyconnector.v1_7_10.net.minecraft.block.Block;
import legacyconnector.v1_7_10.net.minecraft.entity.Entity;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound;
import legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntity;
import legacyconnector.v1_7_10.net.minecraft.world.World;
import legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import dev.modding.legacyconnector.compat.waila.WailaBridge;
import dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockEntity;
import dev.modding.legacyconnector.v1_7_10.bridge.BlockBridge;
import dev.modding.legacyconnector.v1_7_10.bridge.EntityBridge;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.EntityAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.IEntityComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;
import snownee.jade.api.config.IPluginConfig;

/**
 * Waila -> Jade bridge, Jade half: one block and one entity component that run the legacy Waila providers matching
 * the looked-at legacy block/tile entity/entity and add their lines to Jade's tooltip. Loaded only by Jade.
 */
@WailaPlugin
public final class LegacyConnectorJadePlugin implements IWailaPlugin {
    private static final ResourceLocation BLOCKS = new ResourceLocation("legacyconnector", "legacy_waila_blocks");
    private static final ResourceLocation ENTITIES = new ResourceLocation("legacyconnector", "legacy_waila_entities");

    @Override
    public void registerClient(IWailaClientRegistration registration) {
        registration.registerBlockComponent(new Blocks(), net.minecraft.world.level.block.Block.class);
        registration.registerEntityComponent(new Entities(), net.minecraft.world.entity.Entity.class);
        // Legacy 1.7.10 / 1.12.2 blocks often encode distinct machines or ores per metadata / TileEntity (e.g. IC2's ic2:te and
        // ic2:resource + their deepslate twins). Tell Jade to resolve their display name via getPickedResult() -> getCloneItemStack()
        // instead of falling back to the block's single base description id ("ic2.te", "Deepslate ic2.resource").
        for (var block : net.minecraft.core.registries.BuiltInRegistries.BLOCK) {
            if (block instanceof dev.modding.legacyconnector.v1_12_2.adapter.Legacy1122Block
                    || block instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter) {
                registration.usePickedResult(block);
            }
        }
        // an entity hosted by a shared fallback type: name the legacy mod of its class, not the layer that registers the shared type
        registration.addTooltipCollectedCallback((box, accessor) -> {
            if (!(accessor instanceof EntityAccessor entity)) return;
            String owner = dev.modding.legacyconnector.v1_7_10.entity.LegacyHosts.fallbackOwnerName(entity.getEntity());
            if (owner == null) return;
            box.remove(snownee.jade.api.Identifiers.CORE_MOD_NAME);
            String fmt = snownee.jade.api.config.IWailaConfig.get().getFormatting().getModName();
            String modText = fmt != null && fmt.contains("%s") ? String.format(fmt, owner) : owner;
            box.add(snownee.jade.api.ui.IElementHelper.get().text(Component.literal(modText))
                    .tag(snownee.jade.api.Identifiers.CORE_MOD_NAME));
        });
        // Waila of 1.7.10/1.12 named what the crosshair hit (objectMouseOver), and that skipped entities whose canBeCollidedWith is false:
        // arrows stuck in the ground, visual effects (iChunUtil's trails). Jade picks entities without asking isPickable, so a stuck arrow
        // in a plant was named "Arrow" in place of the plant. A legacy entity the crosshair can not pick is passed over: Jade shows the
        // block behind it, or nothing.
        registration.addRayTraceCallback((hit, accessor, original) -> {
            if (!(accessor instanceof EntityAccessor e) || !unpickableLegacy(e.getEntity())) return accessor;
            return blockBehind(registration);
        });
        // legacy fluid blocks have no fluid state and no outline, so Jade's ray went through them; with Jade's fluid display on they are
        // picked like modern fluids (the nearest one along the view before whatever Jade hit; "source only" keeps metadata 0)
        registration.addRayTraceCallback((hit, accessor, original) -> {
            BlockHitResult fluid = legacyFluidHit(accessor);
            if (fluid == null) return accessor;
            var mc = net.minecraft.client.Minecraft.getInstance();
            return registration.blockAccessor().level(mc.level).player(mc.player).hit(fluid).blockState(mc.level.getBlockState(fluid.getBlockPos()))
                    .serverConnected(registration.isServerConnected()).showDetails(registration.isShowDetailsPressed()).build();
        });
        LegacyJade1122.registerClient(registration);
        // a body part of a multi-part legacy mob is an entity of its own: point the tooltip at the mob it belongs to
        registration.addRayTraceCallback((hit, accessor, original) -> {
            if (!(accessor instanceof EntityAccessor ea) || ea.getEntity() == null) return accessor;
            var parent = dev.modding.legacyconnector.v1_7_10.entity.EntityParts1710.parentOf(ea.getEntity());
            if (parent == null) return accessor;
            return registration.entityAccessor().from(ea).entity(parent).hit(new net.minecraft.world.phys.EntityHitResult(parent, hit.getLocation())).build();
        });
    }

    /** A legacy-hosted entity (any version) that the crosshair of its own game could not pick. */
    private static boolean unpickableLegacy(net.minecraft.world.entity.Entity entity) {
        boolean legacy = entity instanceof dev.modding.legacyconnector.v1_7_10.entity.LegacyEntityHost
                || entity instanceof dev.modding.legacyconnector.v1_12_2.entity.Host1122;
        return legacy && !entity.isPickable();
    }

    /** The block along the player's view within Jade's reach (what the crosshair shows past an entity it skips), or null. */
    private static snownee.jade.api.Accessor<?> blockBehind(IWailaClientRegistration registration) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return null;
        Vec3 eye = mc.player.getEyePosition(1.0F);
        double reach = mc.player.getBlockReach() + snownee.jade.api.config.IWailaConfig.get().getGeneral().getReachDistance();
        Vec3 end = eye.add(mc.player.getViewVector(1.0F).scale(reach));
        BlockHitResult block = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, end, net.minecraft.world.level.ClipContext.Block.OUTLINE,
                net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
        if (block == null || block.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) return null;
        BlockState state = mc.level.getBlockState(block.getBlockPos());
        if (state.isAir()) return null;
        return registration.blockAccessor().level(mc.level).player(mc.player).hit(block).blockState(state)
                .serverConnected(registration.isServerConnected()).showDetails(registration.isShowDetailsPressed()).build();
    }

    /** The nearest legacy fluid block along the player's view, if Jade shows fluids and it lies before Jade's own hit. */
    private static BlockHitResult legacyFluidHit(snownee.jade.api.Accessor<?> current) {
        var mode = snownee.jade.api.config.IWailaConfig.get().getGeneral().getDisplayFluids();
        if (mode == snownee.jade.api.config.IWailaConfig.FluidMode.NONE) return null;
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return null;
        Vec3 eye = mc.player.getEyePosition(1.0F);
        double reach = mc.player.getBlockReach() + snownee.jade.api.config.IWailaConfig.get().getGeneral().getReachDistance();
        double limit = reach * reach;
        if (current != null && current.getHitResult() != null) limit = Math.min(limit, current.getHitResult().getLocation().distanceToSqr(eye));
        Vec3 end = eye.add(mc.player.getViewVector(1.0F).scale(reach));
        boolean sourceOnly = mode == snownee.jade.api.config.IWailaConfig.FluidMode.SOURCE_ONLY;
        double max = limit;
        var level = mc.level;
        BlockHitResult found = net.minecraft.world.level.BlockGetter.traverseBlocks(eye, end, null, (ctx, pos) -> {
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter adapter)) return null;
            if (!(adapter.legacy() instanceof legacyconnector.v1_7_10.net.minecraft.block.Block legacy) || !legacy.getMaterial().isLiquid()) return null;
            if (sourceOnly && dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter.metaOf(state) != 0) return null;
            var box = new net.minecraft.world.phys.AABB(pos).clip(eye, end);
            Vec3 at = box.orElse(Vec3.atCenterOf(pos));
            if (at.distanceToSqr(eye) > max) return null;
            return new BlockHitResult(at, net.minecraft.core.Direction.getNearest(eye.x - at.x, eye.y - at.y, eye.z - at.z), pos, false);
        }, ctx -> null);
        return found;
    }

    @Override
    public void register(snownee.jade.api.IWailaCommonRegistration registration) {
        registration.registerBlockDataProvider(new BlockData(), net.minecraft.world.level.block.entity.BlockEntity.class);
    }

    private static final String DATA_KEY = "mcc_waila_1710";
    private static final ResourceLocation BLOCK_DATA = new ResourceLocation("legacyconnector", "legacy_waila_block_data");

    /** Waila's synced tile data: the legacy NBT providers (machine progress, owner, ...) run on the server. */
    private static final class BlockData implements snownee.jade.api.IServerDataProvider<BlockAccessor> {
        @Override
        public void appendServerData(net.minecraft.nbt.CompoundTag data, BlockAccessor accessor) {
            if (!(accessor.getBlockEntity() instanceof LegacyBlockEntity be)) return;
            TileEntity te = be.legacy();
            if (te == null) return;
            Block block = BlockBridge.legacyBlock(accessor.getBlockState());
            try {
                NBTTagCompound tag = new NBTTagCompound();
                te.writeToNBT(tag);
                World world = World.mcc$wrap(accessor.getLevel());
                legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerMP player =
                        EntityBridge.wrap(accessor.getPlayer()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerMP p ? p : null;
                var pos = accessor.getPosition();
                for (var r : WailaBridge.INSTANCE.nbt) {
                    if (!matches(r, block, te)) continue;
                    NBTTagCompound out = r.provider().getNBTData(player, te, tag, world, pos.getX(), pos.getY(), pos.getZ());
                    if (out != null) tag = out;
                }
                data.put(DATA_KEY, tag.mcc$modern());
            } catch (RuntimeException | LinkageError e) {
                // a broken legacy provider sends nothing
            }
        }

        public boolean shouldRequestData(BlockAccessor accessor) {
            if (WailaBridge.INSTANCE.nbt.isEmpty() || !(accessor.getBlockEntity() instanceof LegacyBlockEntity be)) return false;
            TileEntity te = be.legacy();
            Block block = BlockBridge.legacyBlock(accessor.getBlockState());
            for (var r : WailaBridge.INSTANCE.nbt) if (matches(r, block, te)) return true;
            return false;
        }

        @Override
        public ResourceLocation getUid() {
            return BLOCK_DATA;
        }
    }

    /**
     * A legacy machine's Waila lines often print its tanks ("Water: 2000/4000 mB"), and Jade shows the same tank itself from the fluid
     * capability the layer gives every legacy fluid tile (when its fluid display is on). A line is dropped only when it names a fluid
     * that is in one of the tile's tanks and holds that tank's amount: whatever else a line says stays.
     */
    static List<String> withoutShownTanks(List<String> lines, BlockAccessor accessor, IPluginConfig config) {
        try {
            if (lines.isEmpty() || !config.get(snownee.jade.api.Identifiers.UNIVERSAL_FLUID_STORAGE) || accessor.getLevel() == null) return lines;
            var be = accessor.getBlockEntity();
            var handler = be == null ? null : be.getCapability(net.minecraftforge.common.capabilities.ForgeCapabilities.FLUID_HANDLER, null).orElse(null);
            if (handler == null) return lines;
            List<String> names = new ArrayList<>();
            List<String> amounts = new ArrayList<>();
            for (int i = 0; i < handler.getTanks(); i++) {
                var fluid = handler.getFluidInTank(i);
                if (fluid.isEmpty()) continue;
                names.add(fluid.getDisplayName().getString().toLowerCase(java.util.Locale.ROOT));
                amounts.add(Integer.toString(fluid.getAmount()));
            }
            if (names.isEmpty()) return lines;
            List<String> kept = new ArrayList<>();
            for (String line : lines) {
                if (line != null && isShownTankLine(line, names, amounts)) continue;
                kept.add(line);
            }
            return kept;
        } catch (RuntimeException | LinkageError e) {
            return lines;
        }
    }

    private static boolean isShownTankLine(String line, List<String> names, List<String> amounts) {
        String plain = line.replaceAll("\u00a7.", "").replace(",", "").replace(".", "").toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < names.size(); i++) {
            if (!plain.contains(names.get(i).replace(".", ""))) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?<![0-9])" + amounts.get(i) + "(?![0-9])").matcher(plain);
            if (m.find()) return true;
        }
        return false;
    }

    /** Appends one line to Jade's tooltip. */
    static void addLine(ITooltip tooltip, String line) {
        // Waila layout markers (tabs, alignment, icons) have no Jade equivalent; drop them, keep the text.
        String text = line.replaceAll("¤¤[a-e]", " ").replaceAll("¤¥[a-c]", "").replaceAll("¤¤\\{[^}]*}", "");
        if (!text.isBlank()) tooltip.add(Component.literal(text));
    }

    private static void addLines(ITooltip tooltip, List<String> lines) {
        for (String line : lines) {
            if (line == null || line.isEmpty()) continue;
            addLine(tooltip, line);
        }
    }

    private static boolean matches(WailaBridge.Registration<?> r, Object block, Object te) {
        if (r.only() != null) return r.only() == block;
        return r.target() != null && (r.target().isInstance(block) || r.target().isInstance(te));
    }

    private static final class Blocks implements IBlockComponentProvider {
        @Override
        public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (WailaBridge.INSTANCE.isEmpty()) return;
            Block block = BlockBridge.legacyBlock(accessor.getBlockState());
            TileEntity te = accessor.getBlockEntity() instanceof LegacyBlockEntity be ? be.legacy() : null;
            if (block == null && te == null) return;
            Accessor legacy = new Accessor(accessor, block, te);
            ItemStack stack = legacy.getStack();
            var reg = WailaBridge.INSTANCE;
            List<String> lines = new ArrayList<>();
            try {
                for (var r : reg.stack) {
                    if (!matches(r, block, te)) continue;
                    ItemStack override = r.provider().getWailaStack(legacy, reg);
                    if (override != null) stack = override;
                }
                String name = stack == null ? "" : stack.getDisplayName();
                // Waila's head already holds the block's name; Jade shows its own, so an unchanged first line is dropped
                List<String> head = new legacyconnector.v1_7_10.mcp.mobius.waila.api.impl.TipList<>();
                head.add(name);
                for (var r : reg.head) if (matches(r, block, te)) head = nonNull(r.provider().getWailaHead(stack, head, legacy, reg));
                if (!head.isEmpty() && name.equals(head.get(0))) head = new ArrayList<>(head.subList(1, head.size()));
                List<String> body = new legacyconnector.v1_7_10.mcp.mobius.waila.api.impl.TipList<>();
                for (var r : reg.body) if (matches(r, block, te)) body = nonNull(call(r.provider(), stack, body, legacy));
                List<String> tail = new legacyconnector.v1_7_10.mcp.mobius.waila.api.impl.TipList<>();
                for (var r : reg.tail) if (matches(r, block, te)) tail = nonNull(r.provider().getWailaTail(stack, tail, legacy, reg));
                lines.addAll(head);
                lines.addAll(body);
                lines.addAll(tail);
            } catch (RuntimeException | LinkageError e) {
                return; // a broken legacy provider must not break Jade
            }
            addLines(tooltip, withoutShownTanks(lines, accessor, config));
        }

        private static List<String> call(IWailaDataProvider p, ItemStack stack, List<String> tip, Accessor a) {
            return p.getWailaBody(stack, tip, a, WailaBridge.INSTANCE);
        }

        @Override
        public ResourceLocation getUid() {
            return BLOCKS;
        }
    }

    private static final class Entities implements IEntityComponentProvider {
        @Override
        public void appendTooltip(ITooltip tooltip, EntityAccessor accessor, IPluginConfig config) {
            if (WailaBridge.INSTANCE.entityBody.isEmpty()) return;
            Entity entity = EntityBridge.wrap(accessor.getEntity());
            if (entity == null) return;
            IWailaEntityAccessor legacy = new EntityAccessorView(accessor, entity);
            List<String> lines = new ArrayList<>();
            try {
                for (var r : WailaBridge.INSTANCE.entityBody) {
                    if (r.target().isInstance(entity)) lines = nonNull(r.provider().getWailaBody(entity, lines, legacy, WailaBridge.INSTANCE));
                }
            } catch (RuntimeException | LinkageError e) {
                return;
            }
            addLines(tooltip, lines);
        }

        @Override
        public ResourceLocation getUid() {
            return ENTITIES;
        }
    }

    private static boolean matches(Class<?> target, Block block, TileEntity te) {
        return target != null && (target.isInstance(block) || target.isInstance(te));
    }

    private static List<String> nonNull(List<String> l) {
        return l == null ? new ArrayList<>() : l;
    }

    /** Legacy view of a Jade block accessor. */
    private record Accessor(BlockAccessor jade, Block block, TileEntity te) implements IWailaDataAccessor {
        @Override
        public World getWorld() {
            return World.mcc$wrap(jade.getLevel());
        }

        @Override
        public EntityPlayer getPlayer() {
            return EntityBridge.wrap(jade.getPlayer()) instanceof EntityPlayer p ? p : null;
        }

        @Override
        public Block getBlock() {
            return block;
        }

        @Override
        public int getBlockID() {
            return block == null ? 0 : Block.getIdFromBlock(block);
        }

        @Override
        public String getBlockQualifiedName() {
            return block == null ? "" : Block.blockRegistry.getNameForObject(block);
        }

        @Override
        public int getMetadata() {
            return BlockBridge.legacyMeta(jade.getBlockState());
        }

        @Override
        public TileEntity getTileEntity() {
            return te;
        }

        @Override
        public NBTTagCompound getNBTData() {
            var data = jade.getServerData();
            if (data != null && data.contains(DATA_KEY)) return new NBTTagCompound(data.getCompound(DATA_KEY));
            NBTTagCompound tag = new NBTTagCompound();
            if (te != null) te.writeToNBT(tag);
            return tag;
        }

        @Override
        public legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition getPosition() {
            var p = jade.getPosition();
            return new legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition(p.getX(), p.getY(), p.getZ(), jade.getSide().get3DDataValue(),
                    legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(jade.getHitResult().getLocation().x, jade.getHitResult().getLocation().y,
                            jade.getHitResult().getLocation().z));
        }

        @Override
        public int getNBTInteger(NBTTagCompound tag, String key) {
            return tag == null ? 0 : tag.getInteger(key);
        }

        @Override
        public double getPartialFrame() {
            return 0;
        }

        @Override
        public ForgeDirection getSide() {
            return ForgeDirection.getOrientation(jade.getSide().get3DDataValue());
        }

        @Override
        public ItemStack getStack() {
            return ItemStack.mcc$wrap(jade.getPickedResult());
        }
    }

    private record EntityAccessorView(EntityAccessor jade, Entity entity) implements IWailaEntityAccessor {
        @Override
        public World getWorld() {
            return World.mcc$wrap(jade.getLevel());
        }

        @Override
        public EntityPlayer getPlayer() {
            return EntityBridge.wrap(jade.getPlayer()) instanceof EntityPlayer p ? p : null;
        }

        @Override
        public Entity getEntity() {
            return entity;
        }

        @Override
        public NBTTagCompound getNBTData() {
            return new NBTTagCompound();
        }

        @Override
        public int getNBTInteger(NBTTagCompound tag, String key) {
            return tag == null ? 0 : tag.getInteger(key);
        }

        @Override
        public double getPartialFrame() {
            return 0;
        }
    }
}
