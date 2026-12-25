package dev.modding.legacyconnector.v1_7_10.bridge;

import java.util.ArrayList;
import java.util.List;
import legacyconnector.v1_7_10.cpw.mods.fml.common.FMLCommonHandler;
import legacyconnector.v1_7_10.cpw.mods.fml.common.eventhandler.Event;
import legacyconnector.v1_7_10.cpw.mods.fml.common.eventhandler.EventBus;
import legacyconnector.v1_7_10.cpw.mods.fml.common.gameevent.PlayerEvent;
import legacyconnector.v1_7_10.cpw.mods.fml.common.gameevent.TickEvent;
import legacyconnector.v1_7_10.cpw.mods.fml.common.event.FMLServerAboutToStartEvent;
import legacyconnector.v1_7_10.cpw.mods.fml.common.event.FMLServerStartedEvent;
import legacyconnector.v1_7_10.cpw.mods.fml.common.event.FMLServerStartingEvent;
import legacyconnector.v1_7_10.cpw.mods.fml.common.event.FMLServerStoppedEvent;
import legacyconnector.v1_7_10.cpw.mods.fml.common.event.FMLServerStoppingEvent;
import legacyconnector.v1_7_10.cpw.mods.fml.relauncher.Side;
import legacyconnector.v1_7_10.net.minecraft.entity.EntityLivingBase;
import legacyconnector.v1_7_10.net.minecraft.entity.item.EntityItem;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import legacyconnector.v1_7_10.net.minecraft.server.MinecraftServer;
import legacyconnector.v1_7_10.net.minecraft.util.DamageSource;
import legacyconnector.v1_7_10.net.minecraft.util.EntityDamageSource;
import legacyconnector.v1_7_10.net.minecraft.util.EntityDamageSourceIndirect;
import legacyconnector.v1_7_10.net.minecraft.world.World;
import legacyconnector.v1_7_10.net.minecraft.world.WorldProvider;
import legacyconnector.v1_7_10.net.minecraftforge.common.MinecraftForge;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.EntityJoinWorldEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingAttackEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingDeathEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingDropsEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.EntityInteractEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingFallEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingHurtEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.ItemTooltipEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerInteractEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.world.BlockEvent;
import legacyconnector.v1_7_10.net.minecraftforge.event.world.WorldEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.LevelAccessor;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import dev.modding.legacyconnector.v1_7_10.Platform1710;

/**
 * Feeds NeoForge game events into the 1.7.10 event buses ({@code MinecraftForge.EVENT_BUS} for gameplay,
 * {@code FMLCommonHandler.instance().bus()} for ticks and player connection events), and writes legacy results
 * (cancellation, modified damage, allow/deny decisions) back into the modern event.
 *
 * <p>Legacy event objects are only built if a legacy listener exists for that event type.</p>
 */
public final class EventBridge1710 {
    /** Victims whose legacy LivingHurtEvent is being handled right now (value: the damage that is being posted), see the incoming-damage listener. */
    private static final ThreadLocal<java.util.IdentityHashMap<net.minecraft.world.entity.LivingEntity, Float>> HURT_ACTIVE = ThreadLocal.withInitial(java.util.IdentityHashMap::new);

    private EventBridge1710() {}

    /** Players whose data file NeoForge reported loading since they last logged in. */
    private static final java.util.Set<String> LOADED_FROM_FILE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Vanilla shears, or a legacy item that is (extends) the shim's ItemShears or declares the "shears" tool class. */
    private static boolean isShears(net.minecraft.world.item.ItemStack stack) {
        var item = stack.getItem();
        if (item instanceof net.minecraft.world.item.ShearsItem) return true;
        if (!(item instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyItemHolder h)
                || !(h.legacyItem() instanceof legacyconnector.v1_7_10.net.minecraft.item.Item legacy)) return false;
        if (legacy instanceof legacyconnector.v1_7_10.net.minecraft.item.ItemShears) return true;
        try {
            var classes = legacy.getToolClasses(ItemStack.mcc$wrap(stack));
            return classes != null && classes.contains("shears");
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /**
     * 1.7.10's ItemBow.onPlayerStoppedUsing posted ArrowLooseEvent before it looked for arrows, so handlers fire with mod ammo only
     * (Thaumcraft's elemental arrows); the modern ArrowLooseEvent fires only when the bow has vanilla ammo. Called from
     * {@code BowItemLegacyLooseMixin} at the start of the vanilla release: true when a legacy handler cancelled it. The (possibly
     * changed) charge is handed to the modern ArrowLooseEvent that follows when there is vanilla ammo.
     */
    public static boolean mcc$arrowLoose(net.minecraft.world.item.ItemStack bow, net.minecraft.world.entity.player.Player p, int charge) {
        LOOSE_CHARGE.remove();
        if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.ArrowLooseEvent.class)) return false;
        var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.ArrowLooseEvent(player(p), ItemStack.mcc$wrap(bow), charge);
        if (forge().post(legacy)) return true;
        if (legacy.charge != charge) LOOSE_CHARGE.set(legacy.charge);
        return false;
    }

    private static final ThreadLocal<Integer> LOOSE_CHARGE = new ThreadLocal<>();

    private static EventBus forge() {
        return MinecraftForge.EVENT_BUS;
    }

    private static EventBus fml() {
        return FMLCommonHandler.instance().bus();
    }

    private static boolean wants(EventBus bus, Class<? extends Event> type) {
        return bus.mcc$hasListeners(type);
    }

    private static final java.util.Map<net.minecraft.world.level.Level, java.util.Set<Long>> EARLY = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static boolean consumeEarly(net.minecraft.world.level.Level level, long pos) {
        java.util.Set<Long> set = EARLY.get(level);
        return set != null && set.remove(pos);
    }

    /**
     * 1.7.10 populated a chunk after it was loaded: ChunkEvent.Load (a mod registers the chunk in its own storage there) preceded the
     * decoration of the chunk and its neighbours. The modern game posts it only when the chunk is promoted to a full chunk, after its
     * features; so before a chunk of a generation region is decorated the legacy Load goes out for it and the region's neighbours that are
     * still being generated, and the modern event of those chunks is not forwarded a second time.
     */
    public static void earlyLoad(net.minecraft.world.level.WorldGenLevel region, int cx, int cz) {
        if ("false".equals(dev.modding.legacyconnector.core.flags.Flags.EARLY_CHUNK_LOAD.get()) || !wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkEvent.Load.class)) return;
        var level = region.getLevel();
        java.util.Set<Long> set = EARLY.computeIfAbsent(level, k -> java.util.concurrent.ConcurrentHashMap.newKeySet());
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int x = cx + dx, z = cz + dz;
                net.minecraft.world.level.chunk.ChunkAccess access;
                try {
                    if (!dev.modding.legacyconnector.core.worldgen.RegionChunks.readable(region, x, z)) continue;
                    access = region.getChunk(x, z, net.minecraft.world.level.chunk.ChunkStatus.EMPTY, false);
                } catch (RuntimeException ex) {
                    continue;
                }
                if (access == null || access instanceof net.minecraft.world.level.chunk.LevelChunk) continue;
                if (!set.add(net.minecraft.world.level.ChunkPos.asLong(x, z))) continue;
                postChunkLoad(level, access);
            }
        }
    }

    private static void postChunkLoad(net.minecraft.world.level.Level level, net.minecraft.world.level.chunk.ChunkAccess chunk) {
        var event = new legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkEvent.Load(new legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk(World.mcc$wrap(level), chunk));
        legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntityChest.MCC_CHUNK_LOADING.set(Boolean.TRUE);
        try {
            TerrainEvents1710.exclusive(() -> forge().post(event));
        } finally {
            legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntityChest.MCC_CHUNK_LOADING.set(Boolean.FALSE);
        }
    }

    public static void register(IEventBus gameBus) {
        CustomItemEntities1710.register(gameBus);
        DeferredGenWrites.install();
        // the legacy ore names learn the modern ore blocks once the tags are there
        gameBus.addListener(net.minecraftforge.eventbus.api.EventPriority.LOW,
                (net.minecraftforge.event.TagsUpdatedEvent e) -> OreDictBridge.publishModernOres());
        // registry ids remapped (a client joining a server, or back to the frozen ids): modern-only legacy ids are derived again
        gameBus.addListener((net.minecraftforge.registries.IdMappingEvent e) -> IdCache.invalidate());
        // before anything else reads the ore dictionary with the new tags
        gameBus.addListener(net.minecraftforge.eventbus.api.EventPriority.HIGHEST,
                (net.minecraftforge.event.TagsUpdatedEvent e) -> OreDictBridge.tagsChanged());
        DimensionHooks1710.register(gameBus);
        // ---- FML bus: ticks
        gameBus.addListener((net.minecraftforge.event.TickEvent.ServerTickEvent e) -> {
            // run-time biome writes (1.7.10 Chunk.setBiomeArray / isModified) flush once per tick, not once per column
            if (e.phase == net.minecraftforge.event.TickEvent.Phase.END) {
                try { legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk.mcc$endTickFlushBiomes(); } catch (RuntimeException | LinkageError t) { /* keep ticking */ }
            }
            if (wants(fml(), TickEvent.ServerTickEvent.class)) {
                fml().post(new TickEvent.ServerTickEvent(e.phase == net.minecraftforge.event.TickEvent.Phase.START ? TickEvent.Phase.START : TickEvent.Phase.END));
            }
        });
        gameBus.addListener((net.minecraftforge.event.TickEvent.LevelTickEvent e) ->
                worldTick(e.level, e.phase == net.minecraftforge.event.TickEvent.Phase.START ? TickEvent.Phase.START : TickEvent.Phase.END));
        gameBus.addListener((net.minecraftforge.event.TickEvent.PlayerTickEvent e) -> {
            if (e.phase == net.minecraftforge.event.TickEvent.Phase.START) {
                if (wants(fml(), TickEvent.PlayerTickEvent.class)) fml().post(new TickEvent.PlayerTickEvent(TickEvent.Phase.START, player(e.player)));
            } else {
                armorTick(e.player);
                if (wants(fml(), TickEvent.PlayerTickEvent.class)) fml().post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, player(e.player)));
            }
        });

        // ---- Forge bus: player data files (Thaumcraft keeps research in <uuid>.thaum next to the player's .dat)
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.LoadFromFile e) -> {
            LOADED_FROM_FILE.add(e.getPlayerUUID());
            if (wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.LoadFromFile.class)) {
                forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.LoadFromFile(player(e.getEntity()),
                        e.getPlayerDirectory(), e.getPlayerUUID()));
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.SaveToFile e) -> {
            if (wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.SaveToFile.class)) {
                forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.SaveToFile(player(e.getEntity()),
                        e.getPlayerDirectory(), e.getPlayerUUID()));
            }
        });

        // ---- FML bus: players
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent e) -> {
            // The single-player host's data comes from level.dat, which fires no LoadFromFile; Forge 1.7.10 fired it for the host
            // too, and mods load their own player files there (Thaumcraft's research and starting entries).
            if (!LOADED_FROM_FILE.remove(e.getEntity().getStringUUID()) && e.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp
                    && wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.LoadFromFile.class)) {
                java.io.File dir = sp.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR).toFile();
                forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.LoadFromFile(player(sp), dir, sp.getStringUUID()));
            }
            // FML 1.7.10 completed the connection's handshake (channel pipelines told) and fired the connection event just
            // before the login event
            if (e.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp && sp.connection != null) {
                var manager = legacyconnector.v1_7_10.net.minecraft.network.NetworkManager.mcc$of(sp.connection.connection);
                var handler = new legacyconnector.v1_7_10.net.minecraft.network.NetHandlerPlayServer(
                        (legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerMP) player(sp));
                FmlChannelBridge.fireHandshake(legacyconnector.v1_7_10.cpw.mods.fml.relauncher.Side.SERVER,
                        legacyconnector.v1_7_10.cpw.mods.fml.common.network.handshake.NetworkDispatcher.get(manager), handler);
                if (wants(fml(), legacyconnector.v1_7_10.cpw.mods.fml.common.network.FMLNetworkEvent.ServerConnectionFromClientEvent.class)) {
                    fml().post(new legacyconnector.v1_7_10.cpw.mods.fml.common.network.FMLNetworkEvent.ServerConnectionFromClientEvent(handler, manager));
                }
            }
            legacyconnector.v1_7_10.net.minecraftforge.common.UsernameCache.setUsername(e.getEntity().getUUID(), e.getEntity().getGameProfile().getName());
            if (wants(fml(), PlayerEvent.PlayerLoggedInEvent.class)) fml().post(new PlayerEvent.PlayerLoggedInEvent(player(e.getEntity())));
            notifyFailures(e.getEntity());
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (wants(fml(), PlayerEvent.PlayerLoggedOutEvent.class)) fml().post(new PlayerEvent.PlayerLoggedOutEvent(player(e.getEntity())));
            if (e.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp && sp.connection != null
                    && wants(fml(), legacyconnector.v1_7_10.cpw.mods.fml.common.network.FMLNetworkEvent.ServerDisconnectionFromClientEvent.class)) {
                fml().post(new legacyconnector.v1_7_10.cpw.mods.fml.common.network.FMLNetworkEvent.ServerDisconnectionFromClientEvent(
                        new legacyconnector.v1_7_10.net.minecraft.network.NetHandlerPlayServer((legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerMP) player(sp)),
                        legacyconnector.v1_7_10.net.minecraft.network.NetworkManager.mcc$of(sp.connection.connection)));
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.PlayerRespawnEvent e) -> {
            if (wants(fml(), PlayerEvent.PlayerRespawnEvent.class)) fml().post(new PlayerEvent.PlayerRespawnEvent(player(e.getEntity())));
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent e) -> {
            if (wants(fml(), PlayerEvent.PlayerChangedDimensionEvent.class)) {
                var event = new PlayerEvent.PlayerChangedDimensionEvent(player(e.getEntity()), WorldProvider.dimensionId(e.getFrom()), WorldProvider.dimensionId(e.getTo()));
                // a legacy transfer posts it once its teleporter placed the player, as FML did
                var held = legacyconnector.v1_7_10.net.minecraft.server.management.ServerConfigurationManager.MCC_HELD_EVENTS.get();
                if (held != null) held.add(() -> fml().post(event));
                else fml().post(event);
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.ItemCraftedEvent e) -> {
            if (wants(fml(), PlayerEvent.ItemCraftedEvent.class)) {
                // Legacy handlers (Grimoire of Gaia's ICraftingHandler) read the grid: hand them the real crafting container.
                legacyconnector.v1_7_10.net.minecraft.inventory.IInventory matrix = e.getInventory() instanceof net.minecraft.world.inventory.CraftingContainer cc
                        ? new legacyconnector.v1_7_10.net.minecraft.inventory.InventoryCrafting(cc) : null;
                fml().post(new PlayerEvent.ItemCraftedEvent(player(e.getEntity()), ItemStack.mcc$wrap(e.getCrafting()), matrix));
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.ItemSmeltedEvent e) -> {
            if (wants(fml(), PlayerEvent.ItemSmeltedEvent.class)) {
                fml().post(new PlayerEvent.ItemSmeltedEvent(player(e.getEntity()), ItemStack.mcc$wrap(e.getSmelting())));
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.ItemPickupEvent e) -> {
            if (wants(fml(), PlayerEvent.ItemPickupEvent.class)) {
                fml().post(new PlayerEvent.ItemPickupEvent(player(e.getEntity()), (EntityItem) EntityBridge.wrap(e.getOriginalEntity())));
            }
        });

        // ---- Forge bus: interaction
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickBlock e) -> {
            if (!wants(forge(), PlayerInteractEvent.class)) return;
            var p = e.getPos();
            PlayerInteractEvent legacy = new PlayerInteractEvent(player(e.getEntity()), PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK,
                    p.getX(), p.getY(), p.getZ(), e.getFace() == null ? -1 : e.getFace().get3DDataValue(), World.mcc$wrap(e.getLevel()));
            // handlers that trace the player's look on the server see the click's aim, as onBlockActivated does (ClickAim)
            AutoCloseable aim = dev.modding.legacyconnector.core.ClickAim.begin(e.getEntity(), e.getHitVec() == null ? null : e.getHitVec().getLocation());
            try {
                forge().post(legacy);
            } finally {
                dev.modding.legacyconnector.core.ClickAim.end(aim);
            }
            if (legacy.isCanceled()) e.setCanceled(true);
            e.setUseBlock(tri(legacy.useBlock));
            e.setUseItem(tri(legacy.useItem));
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickItem e) -> {
            if (!wants(forge(), PlayerInteractEvent.class)) return;
            var p = e.getEntity().blockPosition();
            PlayerInteractEvent legacy = new PlayerInteractEvent(player(e.getEntity()), PlayerInteractEvent.Action.RIGHT_CLICK_AIR,
                    p.getX(), p.getY(), p.getZ(), -1, World.mcc$wrap(e.getLevel()));
            forge().post(legacy);
            if (legacy.isCanceled() || legacy.useItem == Event.Result.DENY) e.setCanceled(true);
        });
        // 1.7.10 fired RIGHT_CLICK_AIR on the client for an empty hand too (Fisk's Heroes shoots Spider-Man's web lines on it)
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickEmpty e) -> {
            if (e.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND || !wants(forge(), PlayerInteractEvent.class)) return;
            var p = e.getEntity().blockPosition();
            forge().post(new PlayerInteractEvent(player(e.getEntity()), PlayerInteractEvent.Action.RIGHT_CLICK_AIR,
                    p.getX(), p.getY(), p.getZ(), -1, World.mcc$wrap(e.getLevel())));
        });
        // 1.7.10's ItemBucket posted FillBucketEvent for every bucket use (Aether II lights its portal with a water bucket on glowstone);
        // 1.21.1 has no such event, so a vanilla bucket's right click asks the legacy handlers with the block the bucket would hit
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickItem e) -> {
            if (!(e.getItemStack().getItem() instanceof net.minecraft.world.item.BucketItem bucket)) return;
            var player = e.getEntity();
            var level = e.getLevel();
            boolean empty = bucket == net.minecraft.world.item.Items.BUCKET;
            boolean handlers = wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.FillBucketEvent.class);
            if (!handlers && !empty) return;
            var from = player.getEyePosition();
            var to = from.add(player.getViewVector(1.0F).scale(player.getBlockReach()));
            // 1.7.10's trace (World.rayTraceBlocks with stopOnLiquid for an empty bucket): mod fluid blocks have no modern fluid state, so the
            // modern fluid clip went through them and the handlers were asked about the block below the oil or fuel
            World world = World.mcc$wrap(level);
            var mop = world.rayTraceBlocks(legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(from.x, from.y, from.z),
                    legacyconnector.v1_7_10.net.minecraft.util.Vec3.createVectorHelper(to.x, to.y, to.z), empty, !empty, false);
            if (mop == null) return;
            if (!handlers) {
                mcc$fillFromLegacyFluid(e, world, mop);
                return;
            }
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.FillBucketEvent(player(player),
                    legacyconnector.v1_7_10.net.minecraft.item.ItemStack.mcc$wrap(e.getItemStack()), World.mcc$wrap(level), mop);
            forge().post(legacy);
            if (legacy.isCanceled()) {
                e.setCanceled(true);
            } else if (legacy.getResult() == Event.Result.ALLOW && legacy.result != null) {
                e.setCanceled(true);
                if (!player.getAbilities().instabuild) {
                    var inHand = e.getItemStack();
                    var filled = legacy.result.mcc$modern();
                    inHand.shrink(1);
                    if (inHand.isEmpty()) player.setItemInHand(e.getHand(), filled);
                    else if (!player.getInventory().add(filled)) player.drop(filled, false);
                }
            } else if (empty) {
                mcc$fillFromLegacyFluid(e, world, mop);
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerInteractEvent.LeftClickBlock e) -> {
            if (!wants(forge(), PlayerInteractEvent.class)) return;
            var p = e.getPos();
            PlayerInteractEvent legacy = new PlayerInteractEvent(player(e.getEntity()), PlayerInteractEvent.Action.LEFT_CLICK_BLOCK,
                    p.getX(), p.getY(), p.getZ(), e.getFace() == null ? -1 : e.getFace().get3DDataValue(), World.mcc$wrap(e.getLevel()));
            forge().post(legacy);
            if (legacy.isCanceled()) e.setCanceled(true);
        });

        // ---- Forge bus: blocks and worlds
        gameBus.addListener((net.minecraftforge.event.level.BlockEvent.BreakEvent e) -> {
            BlockEvent.BreakEvent pending = legacyconnector.v1_7_10.net.minecraftforge.common.ForgeHooks.mcc$takePendingBreak();
            if (!wants(forge(), BlockEvent.BreakEvent.class)) return;
            var p = e.getPos();
            if (pending != null) {
                if (e.isCanceled()) pending.setCanceled(true);
                if (forge().post(pending)) e.setCanceled(true);
                else if (e.isCanceled()) pending.setCanceled(true);
                return;
            }
            BlockEvent.BreakEvent legacy = new BlockEvent.BreakEvent(p.getX(), p.getY(), p.getZ(), World.mcc$wrap(e.getLevel()),
                    BlockBridge.legacyBlock(e.getState()), BlockBridge.legacyMeta(e.getState()), player(e.getPlayer()));
            if (forge().post(legacy)) e.setCanceled(true);
        });
        // Forge's Item.onBlockStartBreak (NeoForge dropped the hook): after the break event, true cancels the break. Thaumcraft's elemental
        // axe fells the tree, the shovel and the crusher dig areas, Tinkers' hammers... Blocks legacy code breaks itself are no new start.
        gameBus.addListener(net.minecraftforge.eventbus.api.EventPriority.LOWEST, (net.minecraftforge.event.level.BlockEvent.BreakEvent e) -> {
            if (e.isCanceled() || START_BREAK.get() || legacyconnector.v1_7_10.net.minecraftforge.common.ForgeHooks.mcc$inLegacyBreak()
                    || !(e.getPlayer() instanceof net.minecraft.server.level.ServerPlayer sp)) return;
            var stack = sp.getMainHandItem();
            if (stack.isEmpty() || !(stack.getItem() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyItemHolder holder)
                    || !(holder.legacyItem() instanceof legacyconnector.v1_7_10.net.minecraft.item.Item item)) return;
            START_BREAK.set(true);
            try {
                if (dev.modding.legacyconnector.v1_7_10.adapter.ItemCallbacks.blockStartBreak(item, stack, e.getPos(), sp)) e.setCanceled(true);
            } finally {
                START_BREAK.set(false);
            }
        });
        gameBus.addListener((net.minecraftforge.event.level.BlockEvent.EntityPlaceEvent e) -> {
            if (!wants(forge(), BlockEvent.PlaceEvent.class) || !(e.getEntity() instanceof net.minecraft.world.entity.player.Player pl)) return;
            var p = e.getPos();
            BlockEvent.PlaceEvent legacy = new BlockEvent.PlaceEvent(p.getX(), p.getY(), p.getZ(), World.mcc$wrap(e.getLevel()),
                    BlockBridge.legacyBlock(e.getPlacedBlock()), BlockBridge.legacyMeta(e.getPlacedBlock()), BlockBridge.legacyBlock(e.getPlacedAgainst()),
                    player(pl), ItemStack.mcc$wrap(pl.getMainHandItem()));
            if (forge().post(legacy)) e.setCanceled(true);
        });
        // BlockDropsEvent does not exist on Forge 1.20.1; bonemeal handled below.
        // Bone meal, as 1.7.10's ItemDye.applyBonemeal: the legacy BonemealEvent first (handlers grow the block and answer ALLOW),
        // then a legacy IGrowable block (Thaumcraft's greatwood/silverwood saplings) is fertilized directly.
        gameBus.addListener((net.minecraftforge.event.entity.player.BonemealEvent e) -> {
            var block = BlockBridge.legacyBlock(e.getBlock());
            var p = e.getPos();
            World world = World.mcc$wrap(e.getLevel());
            if (wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.BonemealEvent.class)) {
                var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.BonemealEvent(player(e.getEntity()), world,
                        block, p.getX(), p.getY(), p.getZ());
                if (forge().post(legacy)) {
                    e.setCanceled(true);
                    return;
                }
                if (legacy.getResult() == Event.Result.ALLOW) {
                    e.setResult(net.minecraftforge.eventbus.api.Event.Result.ALLOW);
                    return;
                }
            }
            if (block instanceof legacyconnector.v1_7_10.net.minecraft.block.IGrowable growable && !(e.getBlock().getBlock() instanceof net.minecraft.world.level.block.BonemealableBlock)) {
                boolean remote = e.getLevel().isClientSide;
                if (growable.canFertilize(world, p.getX(), p.getY(), p.getZ(), remote)) {
                    if (!remote && growable.shouldFertilize(world, world.rand, p.getX(), p.getY(), p.getZ())) {
                        growable.fertilize(world, world.rand, p.getX(), p.getY(), p.getZ());
                    }
                    e.setResult(net.minecraftforge.eventbus.api.Event.Result.ALLOW);
                } else {
                    e.setCanceled(true);
                }
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.BreakSpeed e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.BreakSpeed.class)) return;
            var pos = e.getPosition().orElse(net.minecraft.core.BlockPos.ZERO);
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.BreakSpeed(player(e.getEntity()),
                    BlockBridge.legacyBlock(e.getState()), BlockBridge.legacyMeta(e.getState()), e.getOriginalSpeed(), pos.getX(), pos.getY(), pos.getZ());
            legacy.newSpeed = e.getNewSpeed();
            if (forge().post(legacy)) e.setCanceled(true);
            else e.setNewSpeed(legacy.newSpeed);
        });
        // 1.7.10's ItemBow.onItemRightClick posted ArrowNockEvent before it looked for arrows; the modern counterpart is NeoForge's
        // ArrowNockEvent from BowItem.use (also before the ammo check). Not the item-use Start event: a handler that draws the bow itself
        // calls setItemInUse, which starts the use again and would re-post the legacy event forever (#225).
        gameBus.addListener((net.minecraftforge.event.entity.player.ArrowNockEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.ArrowNockEvent.class)) return;
            var p = e.getEntity();
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.ArrowNockEvent(player(p), ItemStack.mcc$wrap(e.getBow()));
            if (!forge().post(legacy)) return;
            var out = legacy.result == null ? net.minecraft.world.item.ItemStack.EMPTY : legacy.result.mcc$modern();
            if (out == null) out = net.minecraft.world.item.ItemStack.EMPTY;
            e.setAction(p.isUsingItem() ? net.minecraft.world.InteractionResultHolder.consume(out) : net.minecraft.world.InteractionResultHolder.fail(out));
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.ArrowLooseEvent e) -> {
            Integer charge = LOOSE_CHARGE.get();
            if (charge == null) return;
            LOOSE_CHARGE.remove();
            e.setCharge(charge);
        });
        gameBus.addListener((net.minecraftforge.event.level.BlockEvent.BlockToolModificationEvent e) -> {
            if (e.getToolAction() != net.minecraftforge.common.ToolActions.HOE_TILL || e.isSimulated() || e.getPlayer() == null
                    || !(e.getLevel() instanceof net.minecraft.world.level.Level level)
                    || !wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.UseHoeEvent.class)) return;
            var p = e.getPos();
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.UseHoeEvent(player(e.getPlayer()),
                    ItemStack.mcc$wrap(e.getHeldItemStack()), World.mcc$wrap(level), p.getX(), p.getY(), p.getZ());
            if (forge().post(legacy)) e.setCanceled(true);
        });
        gameBus.addListener((net.minecraftforge.event.entity.EntityTeleportEvent.EnderEntity e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.EnderTeleportEvent.class)) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.EnderTeleportEvent((EntityLivingBase) EntityBridge.wrap(e.getEntityLiving()),
                    e.getTargetX(), e.getTargetY(), e.getTargetZ(), 0.0F);
            if (forge().post(legacy)) {
                e.setCanceled(true);
            } else {
                e.setTargetX(legacy.targetX);
                e.setTargetY(legacy.targetY);
                e.setTargetZ(legacy.targetZ);
            }
        });
        gameBus.addListener((net.minecraftforge.event.ServerChatEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.ServerChatEvent.class)) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.ServerChatEvent(
                    (legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerMP) EntityBridge.wrap(e.getPlayer()), e.getRawText(), null);
            if (forge().post(legacy)) e.setCanceled(true);
        });
        gameBus.addListener((net.minecraftforge.event.entity.item.ItemTossEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.item.ItemTossEvent.class)) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.item.ItemTossEvent((EntityItem) EntityBridge.wrap(e.getEntity()), player(e.getPlayer()));
            if (forge().post(legacy)) e.setCanceled(true);
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.EntityItemPickupEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.EntityItemPickupEvent.class)) return;
            if (e.getItem().getItem().isEmpty()) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.EntityItemPickupEvent(player(e.getEntity()), (EntityItem) EntityBridge.wrap(e.getItem()));
            if (forge().post(legacy) || legacy.getResult() == Event.Result.DENY) e.setCanceled(true);
            else if (legacy.getResult() == Event.Result.ALLOW) e.setResult(net.minecraftforge.eventbus.api.Event.Result.ALLOW);
        });
        gameBus.addListener((net.minecraftforge.event.AnvilUpdateEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.AnvilUpdateEvent.class)) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.AnvilUpdateEvent(ItemStack.mcc$wrap(e.getLeft()), ItemStack.mcc$wrap(e.getRight()),
                    e.getName(), e.getCost());
            if (forge().post(legacy)) {
                e.setCanceled(true);
            } else if (legacy.output != null) {
                e.setOutput(legacy.output.mcc$modern());
                e.setCost(legacy.cost);
                e.setMaterialCost(legacy.materialCost);
            }
        });
        gameBus.addListener((net.minecraftforge.event.level.ChunkEvent.Load e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkEvent.Load.class) || !(e.getLevel() instanceof net.minecraft.world.level.Level level)) return;
            if (consumeEarly(level, e.getChunk().getPos().toLong())) return; // posted before this chunk's decoration (earlyLoad)
            var chunk = e.getChunk();
            if (level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                // Forge fires inside chunk promotion. A legacy listener walking tile entities (Extra Utilities)
                // can ask the level for this same chunk and wait forever for its own callback to finish.
                var server = serverLevel.getServer();
                server.tell(new net.minecraft.server.TickTask(server.getTickCount(), () -> {
                    var pos = chunk.getPos();
                    if (serverLevel.getChunkSource().getChunkNow(pos.x, pos.z) == chunk) postChunkLoad(level, chunk);
                }));
            } else {
                postChunkLoad(level, chunk);
            }
        });
        gameBus.addListener((net.minecraftforge.event.level.ChunkEvent.Unload e) -> {
            if (e.getLevel() instanceof net.minecraft.world.level.Level ul) consumeEarly(ul, e.getChunk().getPos().toLong());
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkEvent.Unload.class) || !(e.getLevel() instanceof net.minecraft.world.level.Level level)) return;
            var event = new legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkEvent.Unload(new legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk(World.mcc$wrap(level), e.getChunk()));
            TerrainEvents1710.exclusive(() -> forge().post(event));
        });
        // a sapling of the modern game grows a tree: the legacy terrain bus may veto it (Forge's SaplingGrowTreeEvent, which also gated the vanilla saplings)
        gameBus.addListener((net.minecraftforge.event.level.SaplingGrowTreeEvent e) -> {
            var bus = legacyconnector.v1_7_10.net.minecraftforge.common.MinecraftForge.TERRAIN_GEN_BUS;
            if (!wants(bus, legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.SaplingGrowTreeEvent.class)
                    || !(e.getLevel() instanceof net.minecraft.world.level.Level level)) return;
            var at = e.getPos();
            var event = new legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.SaplingGrowTreeEvent(World.mcc$wrap(level),
                    new java.util.Random(e.getRandomSource().nextLong()), at.getX(), at.getY(), at.getZ());
            bus.post(event);
            if (event.getResult() == Event.Result.DENY) e.setResult(net.minecraftforge.eventbus.api.Event.Result.DENY);
        });
        // the colours of biomes: a lookup asks the legacy mods only once one of them listens
        forge().mcc$whenListened(legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.BiomeEvent.GetGrassColor.class,
                () -> dev.modding.legacyconnector.core.worldgen.LegacyBiomeColors.add(dev.modding.legacyconnector.core.worldgen.LegacyBiomeColors.Kind.GRASS, BiomeColors1710.LANE));
        forge().mcc$whenListened(legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.BiomeEvent.GetFoliageColor.class,
                () -> dev.modding.legacyconnector.core.worldgen.LegacyBiomeColors.add(dev.modding.legacyconnector.core.worldgen.LegacyBiomeColors.Kind.FOLIAGE, BiomeColors1710.LANE));
        forge().mcc$whenListened(legacyconnector.v1_7_10.net.minecraftforge.event.terraingen.BiomeEvent.GetWaterColor.class,
                () -> dev.modding.legacyconnector.core.worldgen.LegacyBiomeColors.add(dev.modding.legacyconnector.core.worldgen.LegacyBiomeColors.Kind.WATER, BiomeColors1710.LANE));
        // like Save: hook the modern event only once a 1.7.10 mod listens (other mods, ByePregen and C2ME among them, look for ChunkDataEvent listeners)
        forge().mcc$whenListened(legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkDataEvent.Load.class, () -> gameBus.addListener((net.minecraftforge.event.level.ChunkDataEvent.Load e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkDataEvent.Load.class) || !(e.getLevel() instanceof net.minecraft.world.level.Level level)) return;
            forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkDataEvent.Load(
                    new legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk(World.mcc$wrap(level), e.getChunk()),
                    new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound(e.getData())));
        }));
        // a modern ChunkDataEvent.Save listener makes C2ME turn off optimizations: only hook it once a 1.7.10 mod listens
        forge().mcc$whenListened(legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkDataEvent.Save.class, () -> gameBus.addListener((net.minecraftforge.event.level.ChunkDataEvent.Save e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkDataEvent.Save.class) || !(e.getLevel() instanceof net.minecraft.world.level.Level level)
                    // a chunk still generating never got its load event, but one a legacy provider made is a whole chunk to its mod
                    || !(e.getChunk() instanceof net.minecraft.world.level.chunk.LevelChunk) && !legacyTerrain(level, e.getChunk())) return;
            forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkDataEvent.Save(
                    new legacyconnector.v1_7_10.net.minecraft.world.chunk.Chunk(World.mcc$wrap(level), e.getChunk()),
                    new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound(e.getData())));
        }));
        gameBus.addListener((net.minecraftforge.event.level.ExplosionEvent.Start e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ExplosionEvent.Start.class)) return;
            World world = World.mcc$wrap(e.getLevel());
            if (forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.world.ExplosionEvent.Start(world, legacyExplosion(world, e.getExplosion())))) {
                e.setCanceled(true);
            }
        });
        gameBus.addListener((net.minecraftforge.event.level.ExplosionEvent.Detonate e) -> explosionDetonate(e));
        gameBus.addListener((net.minecraftforge.event.entity.living.MobSpawnEvent.PositionCheck e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingSpawnEvent.CheckSpawn.class)) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingSpawnEvent.CheckSpawn(
                    (EntityLivingBase) EntityBridge.wrap(e.getEntity()), World.mcc$wrap(e.getLevel()), (float) e.getX(), (float) e.getY(), (float) e.getZ());
            forge().post(legacy);
            if (legacy.getResult() == Event.Result.ALLOW) e.setResult(net.minecraftforge.eventbus.api.Event.Result.ALLOW);
            else if (legacy.getResult() == Event.Result.DENY) e.setResult(net.minecraftforge.eventbus.api.Event.Result.DENY);
        });
        // 1.21's bow zoom (vanilla gives it to its own bow only): a legacy bow narrows the view while drawn, by vanilla's formula
        gameBus.addListener(net.minecraftforge.eventbus.api.EventPriority.HIGH, (net.minecraftforge.client.event.ComputeFovModifierEvent e) -> {
            var p = e.getPlayer();
            if (!p.isUsingItem() || !(p.getUseItem().getItem() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyItemAdapter adapter)
                    || !(adapter.legacyItem() instanceof legacyconnector.v1_7_10.net.minecraft.item.ItemBow)) return;
            float drawn = p.getTicksUsingItem() / 20.0F;
            drawn = drawn > 1.0F ? 1.0F : drawn * drawn;
            e.setNewFovModifier(e.getNewFovModifier() * (1.0F - drawn * 0.15F));
        });
        gameBus.addListener((net.minecraftforge.client.event.ComputeFovModifierEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.FOVUpdateEvent.class)) return;
            if (!(player(e.getPlayer()) instanceof legacyconnector.v1_7_10.net.minecraft.client.entity.EntityPlayerSP)) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.client.event.FOVUpdateEvent(player(e.getPlayer()) instanceof legacyconnector.v1_7_10.net.minecraft.client.entity.EntityPlayerSP sp ? sp : null, e.getFovModifier());
            forge().post(legacy);
            e.setNewFovModifier(legacy.newfov);
        });
        gameBus.addListener((LevelEvent.Load e) -> worldEvent(e.getLevel(), WorldEvent.Load::new));
        gameBus.addListener((LevelEvent.Unload e) -> worldEvent(e.getLevel(), WorldEvent.Unload::new));
        gameBus.addListener((LevelEvent.Save e) -> worldEvent(e.getLevel(), WorldEvent.Save::new));
        gameBus.addListener((LevelEvent.CreateSpawnPosition e) -> {
            if (wants(forge(), WorldEvent.CreateSpawnPosition.class)) {
                World world = World.mcc$wrap(e.getLevel());
                legacyconnector.v1_7_10.net.minecraft.world.WorldSettings settings;
                try {
                    settings = new legacyconnector.v1_7_10.net.minecraft.world.WorldSettings(world.getWorldInfo());
                } catch (RuntimeException ex) {
                    settings = new legacyconnector.v1_7_10.net.minecraft.world.WorldSettings();
                }
                if (forge().post(new WorldEvent.CreateSpawnPosition(world, settings))) {
                    e.setCanceled(true);
                    return;
                }
            }
            // then, as WorldServer.createSpawnPosition went on: a legacy world type's own biome provider picks the spawn
            if (!e.isCanceled() && e.getLevel() instanceof net.minecraft.server.level.ServerLevel level
                    && LegacySpawn1710.create(level, e.getSettings())) e.setCanceled(true);
        });

        // ---- Forge bus: entities
        gameBus.addListener((EntityJoinLevelEvent e) -> {
            if (!wants(forge(), EntityJoinWorldEvent.class)) return;
            var joining = legacyconnector.v1_7_10.net.minecraft.server.management.ServerConfigurationManager.MCC_JOINING;
            var outer = joining.get();
            if (e.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) joining.set(sp);
            try {
                if (forge().post(new EntityJoinWorldEvent(EntityBridge.wrap(e.getEntity()), World.mcc$wrap(e.getLevel())))) e.setCanceled(true);
            } finally {
                joining.set(outer);
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingEvent.LivingTickEvent e) -> {
            LivingEntity l = e.getEntity();
            if (!wants(forge(), LivingEvent.LivingUpdateEvent.class)) return;
            if (l instanceof net.minecraft.world.entity.decoration.ArmorStand) return;
            EntityLivingBase view = (EntityLivingBase) EntityBridge.wrap(l);
            if (forge().post(new LivingEvent.LivingUpdateEvent(view))) e.setCanceled(true);
            view.mcc$syncPreviousEquipment();
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingAttackEvent e) -> {
            if (!wants(forge(), LivingAttackEvent.class)) return;
            EntityLivingBase victim = (EntityLivingBase) EntityBridge.wrap(e.getEntity());
            DamageSource source = legacySource(e.getSource());
            if (forge().post(new LivingAttackEvent(victim, source, e.getAmount()))) {
                e.setCanceled(true);
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingHurtEvent e) -> {
            if (!wants(forge(), LivingHurtEvent.class)) return;
            EntityLivingBase victim = (EntityLivingBase) EntityBridge.wrap(e.getEntity());
            DamageSource source = legacySource(e.getSource());
            var active = HURT_ACTIVE.get();
            Float outer = active.get(e.getEntity());
            if (outer != null && e.getAmount() <= outer) {
                e.setCanceled(true);
                return;
            }
            active.put(e.getEntity(), e.getAmount());
            try {
                LivingHurtEvent legacy = new LivingHurtEvent(victim, source, e.getAmount());
                if (forge().post(legacy)) e.setAmount(0.0F);
                else e.setAmount(legacy.ammount);
            } finally {
                if (outer == null) active.remove(e.getEntity());
                else active.put(e.getEntity(), outer);
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingHurtEvent e) -> legacyBlock(e));
        gameBus.addListener((net.minecraftforge.event.entity.living.ShieldBlockEvent e) -> {
            if (legacyBlocking(e.getEntity())) e.setCanceled(true);
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingHurtEvent e) -> specialArmor(e));
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingDamageEvent e) -> wearLegacyArmor(e));
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingDeathEvent e) -> {
            if (!wants(forge(), LivingDeathEvent.class)) return;
            if (forge().post(new LivingDeathEvent((EntityLivingBase) EntityBridge.wrap(e.getEntity()), legacySource(e.getSource())))) e.setCanceled(true);
        });
        // a mob a mod moved into a proxy world (worldObj = its own WorldServer subclass, MineFactory's grinder) drops its loot and experience
        // there: the proxy's spawnEntityInWorld receives them, as the 1.7.10 death code spawned them through the entity's worldObj
        gameBus.addListener(net.minecraftforge.eventbus.api.EventPriority.HIGHEST, (net.minecraftforge.event.entity.living.LivingDropsEvent e) -> {
            var view = EntityBridge.knownView(e.getEntity());
            if (view == null || view.mcc$worldProxy == null) return;
            var proxy = view.mcc$worldProxy;
            for (var item : new ArrayList<>(e.getDrops())) {
                if (EntityBridge.wrap(item) instanceof EntityItem legacyItem) proxy.spawnEntityInWorld(legacyItem);
            }
            e.setCanceled(true);
        });
        gameBus.addListener(net.minecraftforge.eventbus.api.EventPriority.HIGHEST, (net.minecraftforge.event.entity.living.LivingExperienceDropEvent e) -> {
            var view = EntityBridge.knownView(e.getEntity());
            if (view == null || view.mcc$worldProxy == null || e.getDroppedExperience() <= 0) return;
            var m = e.getEntity();
            view.mcc$worldProxy.spawnEntityInWorld(new legacyconnector.v1_7_10.net.minecraft.entity.item.EntityXPOrb(view.mcc$worldProxy, m.getX(), m.getY(), m.getZ(), e.getDroppedExperience()));
            e.setDroppedExperience(0);
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingDropsEvent e) -> {
            if (!wants(forge(), LivingDropsEvent.class)) return;
            ArrayList<EntityItem> drops = new ArrayList<>();
            for (var item : e.getDrops()) if (EntityBridge.wrap(item) instanceof EntityItem legacyItem) drops.add(legacyItem);
            LivingDropsEvent legacy = new LivingDropsEvent((EntityLivingBase) EntityBridge.wrap(e.getEntity()), legacySource(e.getSource()), drops,
                    0, e.isRecentlyHit(), 0);
            if (forge().post(legacy)) {
                e.setCanceled(true);
                return;
            }
            // listeners may have removed drops or added their own: the modern list becomes what the legacy list holds
            e.getDrops().clear();
            for (EntityItem item : legacy.drops) {
                if (item != null && item.mcc$entity() instanceof net.minecraft.world.entity.item.ItemEntity modern) e.getDrops().add(modern);
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingEntityUseItemEvent.Start e) -> {
            var legacy = playerUse(e, 0);
            if (legacy == null) return;
            if (forge().post(legacy)) e.setCanceled(true);
            else e.setDuration(legacy.duration);
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingEntityUseItemEvent.Tick e) -> {
            var legacy = playerUse(e, 1);
            if (legacy == null) return;
            if (forge().post(legacy)) e.setCanceled(true);
            else e.setDuration(legacy.duration);
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingEntityUseItemEvent.Stop e) -> {
            var legacy = playerUse(e, 2);
            if (legacy != null && forge().post(legacy)) e.setCanceled(true);
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingEntityUseItemEvent.Finish e) -> {
            var legacy = playerUse(e, 3);
            if (legacy != null) forge().post(legacy);
        });
        // 1.7.10 posted Watch after the chunk packet was sent and mods send their tile entities' data from it (IC2's initial data):
        // NeoForge's Watch fires while the chunk is only queued (the client does not know it yet), its Sent fires right after the packet.
        gameBus.addListener((net.minecraftforge.event.level.ChunkWatchEvent.Watch e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkWatchEvent.Watch.class)) return;
            if (!(EntityBridge.wrap(e.getPlayer()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerMP player)) return;
            forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkWatchEvent.Watch(
                    new legacyconnector.v1_7_10.net.minecraft.world.ChunkCoordIntPair(e.getPos().x, e.getPos().z), player));
        });
        gameBus.addListener((net.minecraftforge.event.level.ChunkWatchEvent.UnWatch e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkWatchEvent.UnWatch.class)) return;
            if (!(EntityBridge.wrap(e.getPlayer()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerMP player)) return;
            forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.world.ChunkWatchEvent.UnWatch(
                    new legacyconnector.v1_7_10.net.minecraft.world.ChunkCoordIntPair(e.getPos().x, e.getPos().z), player));
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.Clone e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.Clone.class)) return;
            if (!(EntityBridge.wrap(e.getEntity()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer now)) return;
            if (!(EntityBridge.wrap(e.getOriginal()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer before)) return;
            forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerEvent.Clone(now, before, e.isWasDeath()));
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingDropsEvent e) -> {
            if (!(e.getEntity() instanceof net.minecraft.world.entity.player.Player)) return;
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerDropsEvent.class)) return;
            if (!(EntityBridge.wrap(e.getEntity()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player)) return;
            ArrayList<EntityItem> drops = new ArrayList<>();
            for (var item : e.getDrops()) if (EntityBridge.wrap(item) instanceof EntityItem legacyItem) drops.add(legacyItem);
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerDropsEvent(player, legacySource(e.getSource()), drops, e.isRecentlyHit());
            if (forge().post(legacy)) {
                e.setCanceled(true);
                return;
            }
            e.getDrops().clear();
            for (EntityItem item : legacy.drops) {
                if (item != null && item.mcc$entity() instanceof net.minecraft.world.entity.item.ItemEntity modern) e.getDrops().add(modern);
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerDestroyItemEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerDestroyItemEvent.class)) return;
            if (!(EntityBridge.wrap(e.getEntity()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player)) return;
            forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerDestroyItemEvent(player, ItemStack.mcc$wrap(e.getOriginal())));
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerInteractEvent.EntityInteract e) -> {
            var held = e.getItemStack();
            // Legacy shears shear entities through their own itemInteractionForEntity; this is for the vanilla shears.
            if (!(held.getItem() instanceof net.minecraft.world.item.ShearsItem) || e.getLevel().isClientSide()) return;
            if (e.getTarget() instanceof net.minecraft.world.entity.Shearable) return; // the modern entities shear themselves
            if (!(EntityBridge.wrap(e.getTarget()) instanceof legacyconnector.v1_7_10.net.minecraftforge.common.IShearable shearable)) return;
            try {
                var target = e.getTarget();
                var view = World.mcc$wrap(e.getLevel());
                ItemStack tool = ItemStack.mcc$wrap(held);
                int x = target.getBlockX();
                int y = target.getBlockY();
                int z = target.getBlockZ();
                if (!shearable.isShearable(tool, view, x, y, z)) return;
                var sheared = shearable.onSheared(tool, view, x, y, z, 0);
                if (sheared != null) {
                    for (ItemStack s : sheared) {
                        var modern = s == null ? net.minecraft.world.item.ItemStack.EMPTY : s.mcc$modern();
                        if (modern.isEmpty()) continue;
                        var drop = new net.minecraft.world.entity.item.ItemEntity(e.getLevel(), target.getX(), target.getY() + 1.0D, target.getZ(), modern);
                        drop.setDeltaMovement((e.getLevel().random.nextFloat() - e.getLevel().random.nextFloat()) * 0.1F, e.getLevel().random.nextFloat() * 0.05F,
                                (e.getLevel().random.nextFloat() - e.getLevel().random.nextFloat()) * 0.1F);
                        e.getLevel().addFreshEntity(drop);
                    }
                }
                held.hurtAndBreak(1, e.getEntity(), p -> p.broadcastBreakEvent(net.minecraft.world.InteractionHand.MAIN_HAND));
                e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
                e.setCanceled(true);
            } catch (RuntimeException | LinkageError ex) {
                org.slf4j.LoggerFactory.getLogger("LegacyConnector/Shears").warn("Shearing {} failed: {}", e.getTarget(), ex.toString());
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.PlayerInteractEvent.EntityInteract e) -> {
            if (!wants(forge(), EntityInteractEvent.class)) return;
            if (dev.modding.legacyconnector.core.EntityClickOnce.canceled(e.getEntity(), e.getTarget(), e.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND,
                    () -> forge().post(new EntityInteractEvent(player(e.getEntity()), EntityBridge.wrap(e.getTarget()))))) e.setCanceled(true);
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingFallEvent e) -> {
            if (!wants(forge(), LivingFallEvent.class)) return;
            LivingFallEvent legacy = new LivingFallEvent((EntityLivingBase) EntityBridge.wrap(e.getEntity()), e.getDistance());
            if (forge().post(legacy)) e.setCanceled(true);
            else e.setDistance(legacy.distance);
        });
        gameBus.addListener((net.minecraftforge.event.entity.living.LivingEvent.LivingJumpEvent e) -> {
            if (!wants(forge(), LivingEvent.LivingJumpEvent.class)) return;
            if (EntityBridge.wrap(e.getEntity()) instanceof EntityLivingBase living) {
                forge().post(new LivingEvent.LivingJumpEvent(living));
            }
        });

        gameBus.addListener((net.minecraftforge.event.entity.living.LivingHealEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingHealEvent.class)) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.event.entity.living.LivingHealEvent((EntityLivingBase) EntityBridge.wrap(e.getEntity()), e.getAmount());
            if (forge().post(legacy)) e.setCanceled(true);
            else e.setAmount(legacy.amount);
        });


        // ---- server lifecycle -> @Mod.EventHandler methods
        gameBus.addListener((ServerAboutToStartEvent e) -> Platform1710.dispatchAll(() -> new FMLServerAboutToStartEvent(MinecraftServer.mcc$wrap(e.getServer()))));
        gameBus.addListener((ServerStartingEvent e) -> Platform1710.dispatchAll(() -> new FMLServerStartingEvent(MinecraftServer.mcc$wrap(e.getServer()))));
        gameBus.addListener((ServerStartedEvent e) -> Platform1710.dispatchAll(FMLServerStartedEvent::new));
        gameBus.addListener((ServerStoppingEvent e) -> Platform1710.dispatchAll(FMLServerStoppingEvent::new));
        gameBus.addListener((ServerStoppedEvent e) -> Platform1710.dispatchAll(FMLServerStoppedEvent::new));
        // DragonAPI's own events, which its coremod posted from patched vanilla code (mod-specific, removable)
        dev.modding.legacyconnector.v1_7_10.compat.dragonapi.DragonApiEvents.register(gameBus);
        PlayerSwaps1710.register(gameBus); // a coremod's subclass of the player class: its overrides are forwarded from the modern player
        CoremodSites.register(gameBus); // hooks of legacy coremods in Minecraft's own classes, replayed generically
        dev.modding.legacyconnector.v1_7_10.compat.fiskheroes.FiskHeroesHooks.register(gameBus);
    }

    /**
     * FML's RenderTickEvent.Phase.START: posted at {@code RenderFrameEvent.Pre}, before world &amp; camera rendering, so
     * mods that steer entities or update camera/render-view state here take effect in the same frame.
     */
    public static void renderTickStart(float partial) {
        frameShiftY = 0;
        if (!wants(fml(), TickEvent.RenderTickEvent.class) || dev.modding.legacyconnector.core.client.LegacyRenderTicks.transitionFrame()) return; // not in a world change's frames (LegacyRenderTicks)
        try {
            fml().post(new TickEvent.RenderTickEvent(TickEvent.Phase.START, partial));
        } catch (RuntimeException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/Hud").warn("A render tick handler failed: {}", e.toString());
        }
    }

    /**
     * Fallback for FML's RenderTickEvent.Phase.END when no HUD pass ran (e.g., while a screen is open).
     */
    public static void renderTickEndNoGui(float partial) {
        if (!wants(fml(), TickEvent.RenderTickEvent.class) || dev.modding.legacyconnector.core.client.LegacyRenderTicks.transitionFrame()) return; // not in a world change's frames (LegacyRenderTicks)
        try {
            fml().post(new TickEvent.RenderTickEvent(TickEvent.Phase.END, partial));
        } catch (RuntimeException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/Hud").warn("A render tick handler failed: {}", e.toString());
        }
    }

    /**
     * FML's RenderTickEvent: posted once per frame at the start and the end of the HUD pass, inside a GUI render frame so the
     * legacy drawing that mods do from it (oxygen and radiation meters, custom HUDs) has somewhere to draw.
     */
    public static void renderTick(TickEvent.Phase phase, float partial, net.minecraft.client.gui.GuiGraphics graphics) {
        if (!wants(fml(), TickEvent.RenderTickEvent.class) || dev.modding.legacyconnector.core.client.LegacyRenderTicks.transitionFrame()) return; // not in a world change's frames (LegacyRenderTicks)
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.beginGui(graphics);
        net.minecraft.world.entity.Entity local = dev.modding.legacyconnector.v1_7_10.client.RenderContext.localPlayer(); // via a client class: the verifier would load LocalPlayer on a server
        double before = 0;
        legacyconnector.v1_7_10.net.minecraft.entity.Entity legacyLocal = null;
        if (phase == TickEvent.Phase.START && local != null) {
            var le = EntityBridge.wrap(local);
            if (le != null) {
                legacyLocal = le;
                before = le.mcc$y();
            }
        }
        try {
            fml().post(new TickEvent.RenderTickEvent(phase, partial));
            if (legacyLocal != null) frameShiftY = legacyLocal.mcc$y() - before;
        } catch (RuntimeException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/Hud").warn("A render tick handler failed: {}", e.toString());
        } finally {
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.end();
        }
    }

    /**
     * How far RenderTickEvent START handlers moved the local player's legacy posY (they undo it at END). 1.7.10 posted START before the
     * world was drawn, so the shift held while the player was drawn: the camera, the player and RenderManager.renderPosY all moved with
     * it (Morph lowers the eye to the mob's eye height this way, and draws the morph at ySize above posY - renderPosY). Here START comes
     * at the HUD, where moving the real entity would be seen by nothing; the shift is kept and applied to renderPosY while the local
     * player's render events are posted, so those handlers get the same difference between posY and renderPosY as they had.
     */
    private static double frameShiftY;
    private static double viewerShiftY;

    private static legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer legacyRenderPlayer;

    /** The one legacy player renderer handed to RenderPlayerEvent handlers. */
    private static synchronized legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer legacyRenderPlayer() {
        if (legacyRenderPlayer == null) legacyRenderPlayer = legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.instance.mcc$playerRenderer();
        return legacyRenderPlayer;
    }

    /** The legacy PlayerUseItemEvent (kind 0 start, 1 tick, 2 stop, 3 finish) for a player using an item, or null when nothing listens. */
    private static legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent playerUse(
            net.minecraftforge.event.entity.living.LivingEntityUseItemEvent e, int kind) {
        if (!(e.getEntity() instanceof net.minecraft.world.entity.player.Player)) return null;
        Class<? extends legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent> type = switch (kind) {
            case 0 -> legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent.Start.class;
            case 1 -> legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent.Tick.class;
            case 2 -> legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent.Stop.class;
            default -> legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent.Finish.class;
        };
        if (!wants(forge(), type)) return null;
        if (!(EntityBridge.wrap(e.getEntity()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player)) return null;
        ItemStack stack = ItemStack.mcc$wrap(e.getItem());
        int duration = e.getDuration();
        return switch (kind) {
            case 0 -> new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent.Start(player, stack, duration);
            case 1 -> new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent.Tick(player, stack, duration);
            case 2 -> new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent.Stop(player, stack, duration);
            default -> new legacyconnector.v1_7_10.net.minecraftforge.event.entity.player.PlayerUseItemEvent.Finish(player, stack, duration,
                    ItemStack.mcc$wrap(((net.minecraftforge.event.entity.living.LivingEntityUseItemEvent.Finish) e).getResultStack()));
        };
    }

    /** The legacy RenderLivingEvent for an entity about to be drawn, or null when nothing listens or the entity has no legacy view. */
    private static legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent livingRenderEvent(net.minecraft.world.entity.LivingEntity entity, boolean pre,
            double[] at) {
        boolean wanted = wants(forge(), pre ? legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Pre.class
                : legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Post.class);
        if (!wanted) return null;
        if (!(EntityBridge.wrap(entity) instanceof EntityLivingBase living)) return null;
        double x = at[0], y = at[1], z = at[2];
        var renderer = livingRenderer(living);
        return pre ? new legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Pre(living, renderer, x, y, z)
                : new legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Post(living, renderer, x, y, z);
    }

    private static final java.util.Map<Class<?>, legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RendererLivingEntity> LIVING_RENDERERS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The renderer a 1.7.10 RenderLivingEvent carries: the legacy one registered for the entity, else one stand-in per entity class (a
     * modern entity draws with its modern renderer, but 1.7.10 events always carried one: ChromatiCraft swaps the slime renderer's model
     * and threw on null for every slime drawn).
     */
    private static legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RendererLivingEntity livingRenderer(EntityLivingBase living) {
        try {
            if (legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.instance.getEntityRenderObject(living)
                    instanceof legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RendererLivingEntity r) return r;
        } catch (RuntimeException | LinkageError e) {
            // a stand-in
        }
        return LIVING_RENDERERS.computeIfAbsent(living.getClass(),
                c -> new legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RendererLivingEntity(null, 0.5F) {
                    @Override
                    protected legacyconnector.v1_7_10.net.minecraft.util.ResourceLocation getEntityTexture(legacyconnector.v1_7_10.net.minecraft.entity.Entity entity) {
                        return null;
                    }
                });
    }

    /**
     * The 1.7.10 render position (relative to the camera) of an entity whose modern render event carries this pose: in the world the
     * pose is the camera-relative translation alone (the view rotation is elsewhere); in a GUI (the inventory's player) it is scaled,
     * and 1.7.10 drew such entities at 0, 0, 0.
     */
    /**
     * Where a level render puts the entity: its offset from the camera and a flag (index 3) set when the pose is the entity's world pose,
     * or {0, 0, 0, 0} for any other render (the inventory's player, a model preview). The pose may carry a scale (other mods scale the
     * entity before the event) so the diagonal is no test; the translation either is the entity's offset from the camera or it is not.
     */
    private static double[] legacyRenderPos(com.mojang.blaze3d.vertex.PoseStack pose, net.minecraft.world.entity.Entity entity, float partial) {
        var m = pose.last().pose();
        var cam = net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double x = net.minecraft.util.Mth.lerp(partial, entity.xOld, entity.getX()) - cam.x;
        double y = net.minecraft.util.Mth.lerp(partial, entity.yOld, entity.getY()) - cam.y;
        double z = net.minecraft.util.Mth.lerp(partial, entity.zOld, entity.getZ()) - cam.z;
        boolean world = Math.abs(m.m30() - x) < 0.05 && Math.abs(m.m31() - y) < 0.05 && Math.abs(m.m32() - z) < 0.05;
        return world ? new double[] {m.m30(), m.m31(), m.m32(), 1} : new double[] {0, 0, 0, 0};
    }

    /**
     * How far 1.7.10's drawing origin is from the camera for a world render ({@code at[3]} set): zero in first person; in third person the
     * origin stays at the viewing player (see {@link dev.modding.legacyconnector.v1_7_10.client.RenderEvents1710#legacyOrigin}), so a
     * handler that offsets by the player's position drew behind the camera. The events' x, y, z are relative to that origin.
     */
    private static double[] originShift(double[] at, float partial) {
        if (at.length <= 3 || at[3] == 0) return new double[3];
        var camera = net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera();
        var shift = dev.modding.legacyconnector.v1_7_10.client.RenderEvents1710.legacyOrigin(camera, partial).subtract(camera.getPosition());
        return new double[] {shift.x, shift.y, shift.z};
    }

    /**
     * Posts a legacy render event with the drawing context its listeners expect: 1.7.10 fired these inside the entity renderer, with
     * the GL matrix at the camera and the entity at x, y, z, and listeners draw there (Witchery cancels the player's render and
     * draws its werewolf, wolf or bat form instead, which drew nothing without a context). The modern pose is at the entity, so it
     * is moved back to the camera first.
     */
    private static boolean postInWorld(legacyconnector.v1_7_10.cpw.mods.fml.common.eventhandler.Event event, com.mojang.blaze3d.vertex.PoseStack pose,
            net.minecraft.client.renderer.MultiBufferSource buffers, int light, double[] at, double[] shift) {
        pose.pushPose();
        if (at.length > 3 && at[3] != 0) {
            // back to the camera, unscaled and unrotated: 1.7.10 events were posted with the GL matrix at the camera
            pose.last().pose().identity();
            pose.last().normal().identity();
            pose.translate(shift[0], shift[1], shift[2]);
        } else {
            pose.translate(-at[0], -at[1], -at[2]);
        }
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.beginWorld(pose, buffers, light, net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
        double renderPosX = legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosX;
        double renderPosY = legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosY;
        double renderPosZ = legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosZ;
        legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosX = renderPosX + shift[0];
        legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosZ = renderPosZ + shift[2];
        legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosY = renderPosY + shift[1] - viewerShiftY;
        try {
            return forge().post(event);
        } finally {
            legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosX = renderPosX;
            legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosY = renderPosY;
            legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosZ = renderPosZ;
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.end();
            pose.popPose();
        }
    }

    /**
     * What a RenderPlayerEvent.Pre handler did to the legacy player model's parts ({@code showModel = false}: Legends' Kiryu hides the whole biped
     * and draws its own mech) carries over to the modern model the game draws; the game sets every part visible again at the start of each render.
     */
    private static void syncHiddenParts(net.minecraft.client.model.PlayerModel<?> model,
            legacyconnector.v1_7_10.net.minecraft.client.model.ModelBiped legacy) {
        if (legacy == null) return;
        if (!legacy.bipedHead.showModel) model.head.visible = false;
        if (!legacy.bipedHeadwear.showModel) model.hat.visible = false;
        if (!legacy.bipedBody.showModel) {
            model.body.visible = false;
            model.jacket.visible = false;
        }
        if (!legacy.bipedRightArm.showModel) {
            model.rightArm.visible = false;
            model.rightSleeve.visible = false;
        }
        if (!legacy.bipedLeftArm.showModel) {
            model.leftArm.visible = false;
            model.leftSleeve.visible = false;
        }
        if (!legacy.bipedRightLeg.showModel) {
            model.rightLeg.visible = false;
            model.rightPants.visible = false;
        }
        if (!legacy.bipedLeftLeg.showModel) {
            model.leftLeg.visible = false;
            model.leftPants.visible = false;
        }
    }

    /** The player whose RenderPlayerEvent.Pre left a mod's own hat part in the legacy model (render thread only; cleared by the Post event). */
    private static net.minecraft.world.entity.player.Player replacedHatPlayer;

    /**
     * A {@code RenderPlayerEvent.Pre} handler that put its own part in {@code bipedHeadwear} (a suit's smaller hat that stays inside the helmet,
     * #151) had 1.7.10 draw that part in the hat's place with the skin bound. The modern hat is hidden for that player (see the Pre listener) and the
     * part is drawn here, in the model's space, posed as the modern head.
     */
    public static void drawReplacedHat(net.minecraft.world.entity.player.Player player, net.minecraft.client.model.PlayerModel<?> model,
            com.mojang.blaze3d.vertex.PoseStack pose, net.minecraft.client.renderer.MultiBufferSource buffers, int light) {
        if (replacedHatPlayer != player || !(player instanceof net.minecraft.client.player.AbstractClientPlayer skinned)) return;
        var renderer = legacyRenderPlayer();
        if (!legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer.mcc$hatReplaced(renderer.modelBipedMain)) return;
        var part = renderer.modelBipedMain.bipedHeadwear;
        // the skin's hat layer switched off in the skin options stays off
        if (part.isHidden || !part.showModel || player.isInvisible() || !skinned.isModelPartShown(net.minecraft.world.entity.player.PlayerModelPart.HAT)) return;
        var head = model.head;
        part.rotateAngleX = head.xRot;
        part.rotateAngleY = head.yRot;
        part.rotateAngleZ = head.zRot;
        part.rotationPointX = head.x;
        part.rotationPointY = head.y;
        part.rotationPointZ = head.z;
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.beginWorld(pose, buffers, light,
                net.minecraft.client.renderer.entity.LivingEntityRenderer.getOverlayCoords(player, 0.0F));
        try {
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.bindModernSkin(skinned.getSkinTextureLocation()); // 64x64, the part's boxes are 64x32
            part.render(0.0625F);
        } catch (RuntimeException | LinkageError ex) {
            if (hatFailures++ < 3) org.slf4j.LoggerFactory.getLogger("LegacyConnector/Render").warn("A mod's own hat part failed to draw", ex);
        } finally {
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.endModernSkin();
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.end();
        }
    }

    private static int hatFailures;

    /** The entity whose RenderLivingEvent.Specials.Pre was posted and not cancelled, until its Post (render thread only). */
    private static net.minecraft.world.entity.LivingEntity specialsOpen;

    /**
     * RenderLivingEvent.Specials.Pre around the name tag: 1.7.10 posted it after the model for every living entity, whether or not it had a tag to show,
     * and drew no tag when a handler cancelled it. Post follows in {@link #endSpecials}. An entity its own legacy renderer drew has had both events there.
     */
    private static void nameTag(net.minecraftforge.client.event.RenderNameTagEvent e) {
        specialsOpen = null;
        if (!(e.getEntity() instanceof net.minecraft.world.entity.LivingEntity entity)) return;
        if (e.getEntityRenderer() instanceof dev.modding.legacyconnector.v1_7_10.client.LegacyEntityRenderer) {
            if (legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RendererLivingEntity.mcc$takeTagHidden(entity)) e.setCanceled(true);
            return;
        }
        if (!(e.getEntityRenderer() instanceof net.minecraft.client.renderer.entity.LivingEntityRenderer<?, ?>)) return; // no Post would follow
        boolean pre = wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Specials.Pre.class);
        if (!pre && !wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Specials.Post.class)) return;
        if (pre && postSpecials(entity, true, e.getPartialTick(), e.getPoseStack(), e.getMultiBufferSource(), e.getPackedLight())) {
            e.setCanceled(true);
        } else {
            specialsOpen = entity;
        }
    }

    private static void endSpecials(net.minecraftforge.client.event.RenderLivingEvent.Post<?, ?> e) {
        boolean open = specialsOpen == e.getEntity();
        specialsOpen = null;
        if (open && wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Specials.Post.class)) {
            postSpecials(e.getEntity(), false, e.getPartialTick(), e.getPoseStack(), e.getMultiBufferSource(), e.getPackedLight());
        }
    }

    private static boolean postSpecials(net.minecraft.world.entity.LivingEntity entity, boolean pre, float partial, com.mojang.blaze3d.vertex.PoseStack pose,
            net.minecraft.client.renderer.MultiBufferSource buffers, int light) {
        if (!(EntityBridge.wrap(entity) instanceof EntityLivingBase living)) return false;
        double[] at = legacyRenderPos(pose, entity, partial);
        double[] shift = originShift(at, partial);
        double x = at[0] - shift[0], y = at[1] - shift[1], z = at[2] - shift[2];
        var renderer = livingRenderer(living);
        return postInWorld(pre ? new legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Specials.Pre(living, renderer, x, y, z)
                : new legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Specials.Post(living, renderer, x, y, z), pose, buffers, light, at, shift);
    }

    /** Whether a legacy handler wants RenderPlayerEvent.Specials (so the specials layer does any work). */
    public static boolean wantsPlayerSpecials() {
        return wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderPlayerEvent.Specials.Pre.class)
                || wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderPlayerEvent.Specials.Post.class);
    }

    /** The legacy player renderer the handlers get. */
    public static legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer playerRenderer() {
        return legacyRenderPlayer();
    }

    /**
     * RenderPlayerEvent.Specials.Pre and Post for a player's model, posted with the pose the specials layer draws in: 1.7.10 fired them from
     * {@code renderSpecials}, inside the model's matrix (translated to the player, turned to its body, flipped and lifted by 24/16), where the handlers
     * draw (Legends' Kiryu rotates 180 degrees about X and draws its mech model at 0, -1.625, 0).
     */
    public static void postPlayerSpecials(net.minecraft.world.entity.player.Player player, float partial, com.mojang.blaze3d.vertex.PoseStack pose,
            net.minecraft.client.renderer.MultiBufferSource buffers, int light) {
        if (!wantsPlayerSpecials()) return;
        if (!(EntityBridge.wrap(player) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer legacy)) return;
        double[] at = legacyRenderPos(pose, player, partial);
        double x = at[0], y = at[1], z = at[2];
        viewerShiftY = player == net.minecraft.client.Minecraft.getInstance().player ? frameShiftY : 0;
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.beginWorld(pose, buffers, light, net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
        double renderPosY = legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosY;
        legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosY = renderPosY - viewerShiftY;
        try {
            var renderer = legacyRenderPlayer();
            if (player instanceof net.minecraft.client.player.AbstractClientPlayer skinned) {
                dev.modding.legacyconnector.v1_7_10.client.RenderContext.bindTexture(skinned.getSkinTextureLocation()); // renderSpecials ran with the skin bound
            }
            forge().post(new legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderPlayerEvent.Specials.Pre(legacy, renderer, partial, x, y, z));
            forge().post(new legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderPlayerEvent.Specials.Post(legacy, renderer, partial, x, y, z));
        } finally {
            viewerShiftY = 0;
            legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderManager.renderPosY = renderPosY;
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.endModernSkin();
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.end();
        }
    }

    /** Client-only events. Registered from the client entrypoint so servers never load client classes. */
    /** The connection ClientConnectedToServerEvent was last posted for (once per connection, before its first world or login, whichever comes first). */
    private static volatile Object connectedPostedFor;

    private static volatile java.lang.reflect.Field pendingConnectionField;

    private static net.minecraft.network.Connection pendingConnection() {
        try {
            java.lang.reflect.Field f = pendingConnectionField;
            if (f == null) pendingConnectionField = f = net.minecraftforge.fml.util.ObfuscationReflectionHelper.findField(net.minecraft.client.Minecraft.class, "pendingConnection");
            return (net.minecraft.network.Connection) f.get(net.minecraft.client.Minecraft.getInstance());
        } catch (RuntimeException | ReflectiveOperationException e) {
            return null;
        }
    }

    private static void postClientConnected(net.minecraft.network.Connection connection) {
        if (connection == null || connectedPostedFor == connection) return;
        connectedPostedFor = connection;
        if (wants(fml(), legacyconnector.v1_7_10.cpw.mods.fml.common.network.FMLNetworkEvent.ClientConnectedToServerEvent.class)) {
            fml().post(new legacyconnector.v1_7_10.cpw.mods.fml.common.network.FMLNetworkEvent.ClientConnectedToServerEvent(
                    legacyconnector.v1_7_10.net.minecraft.network.NetworkManager.mcc$of(connection), "MODDED"));
        }
    }

    public static void registerClient(IEventBus gameBus) {
        // 1.7.10 posted ClientConnectedToServerEvent when the connection opened, before the first world: a client level that loads
        // first (joining a world inside a Mystcraft age) must see it too (Mystcraft creates its client-side storage there).
        gameBus.addListener(net.minecraftforge.eventbus.api.EventPriority.HIGHEST, (LevelEvent.Load e) -> {
            if (!e.getLevel().isClientSide()) return;
            var listener = net.minecraft.client.Minecraft.getInstance().getConnection();
            // Joining directly into a world: the client level is built while handling the login packet, before the player (and so
            // getConnection()) exists; the connection being set up is Minecraft's pending one.
            postClientConnected(listener != null ? listener.getConnection() : pendingConnection());
        });
        gameBus.addListener((net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingIn e) -> {
            var manager = legacyconnector.v1_7_10.net.minecraft.network.NetworkManager.mcc$of(e.getConnection());
            postClientConnected(e.getConnection());
            FmlChannelBridge.fireHandshake(legacyconnector.v1_7_10.cpw.mods.fml.relauncher.Side.CLIENT,
                    legacyconnector.v1_7_10.cpw.mods.fml.common.network.handshake.NetworkDispatcher.get(manager),
                    legacyconnector.v1_7_10.net.minecraft.client.network.NetHandlerPlayClient.INSTANCE);
        });
        gameBus.addListener((net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> {
            connectedPostedFor = null;
            legacyconnector.v1_7_10.net.minecraft.client.network.NetHandlerPlayClient.mcc$connectionClosed();
            if (!wants(fml(), legacyconnector.v1_7_10.cpw.mods.fml.common.network.FMLNetworkEvent.ClientDisconnectionFromServerEvent.class)) return;
            fml().post(new legacyconnector.v1_7_10.cpw.mods.fml.common.network.FMLNetworkEvent.ClientDisconnectionFromServerEvent(
                    legacyconnector.v1_7_10.net.minecraft.network.NetworkManager.mcc$of(e.getConnection())));
        });
        dev.modding.legacyconnector.v1_7_10.client.DimensionSounds1710.register(gameBus);
        dev.modding.legacyconnector.v1_7_10.client.CoremodClientSites.register(gameBus); // client places of legacy coremod hooks
        // after the dimension scaling, which only scales sounds that do not tick
        dev.modding.legacyconnector.v1_7_10.client.LegacyAttenuation.register(gameBus);
        dev.modding.legacyconnector.v1_7_10.client.LegacyHorizon.register(gameBus);
        dev.modding.legacyconnector.v1_7_10.client.ClientEvents1710.register(gameBus);
        dev.modding.legacyconnector.v1_7_10.client.LegacyVillagerHat.register(gameBus);
        gameBus.addListener((net.minecraftforge.client.event.ViewportEvent.ComputeFogColor e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.EntityViewRenderEvent.FogColors.class)) return;
            if (!(EntityBridge.wrap(e.getCamera().getEntity()) instanceof EntityLivingBase living)) return;
            var legacy = new legacyconnector.v1_7_10.net.minecraftforge.client.event.EntityViewRenderEvent.FogColors(living, e.getPartialTick(),
                    e.getRed(), e.getGreen(), e.getBlue());
            forge().post(legacy);
            e.setRed(legacy.red);
            e.setGreen(legacy.green);
            e.setBlue(legacy.blue);
        });
        // 1.7.10 fired these from its input loop while no screen was open, after updating the key bindings (as InputEvent.Key
        // and MouseButton.Post fire here): mods handle their key bindings in them (Fisk's Heroes' suit abilities)
        gameBus.addListener((net.minecraftforge.client.event.InputEvent.Key e) -> {
            if (e.getAction() == org.lwjgl.glfw.GLFW.GLFW_REPEAT || net.minecraft.client.Minecraft.getInstance().screen != null) return;
            legacyconnector.v1_7_10.org.lwjgl.input.Keyboard.mcc$setEvent(dev.modding.legacyconnector.v1_7_10.client.KeyCodes.fromGlfw(e.getKey()),
                    e.getAction() == org.lwjgl.glfw.GLFW.GLFW_PRESS, '\0');
            // LWJGL 2 kept the last event it had read until the next one: mods poll Keyboard.getEventKey()/getEventKeyState() from tick handlers
            // (Legends' ability keys, together with KeyBinding.isPressed), so the event is NOT cleared after the KeyInputEvent
            if (wants(fml(), legacyconnector.v1_7_10.cpw.mods.fml.common.gameevent.InputEvent.KeyInputEvent.class)) {
                fml().post(new legacyconnector.v1_7_10.cpw.mods.fml.common.gameevent.InputEvent.KeyInputEvent());
            }
        });
        gameBus.addListener((net.minecraftforge.client.event.InputEvent.MouseButton.Post e) -> {
            if (net.minecraft.client.Minecraft.getInstance().screen != null) return;
            legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEvent(e.getButton(), e.getAction() != 0);
            legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEventWheel(0, true);
            try {
                if (wants(fml(), legacyconnector.v1_7_10.cpw.mods.fml.common.gameevent.InputEvent.MouseInputEvent.class)) {
                    fml().post(new legacyconnector.v1_7_10.cpw.mods.fml.common.gameevent.InputEvent.MouseInputEvent());
                }
            } finally {
                legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEventWheel(0, false);
                legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEvent(-1, false);
            }
        });
        gameBus.addListener((net.minecraftforge.client.event.InputEvent.MouseScrollingEvent e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.MouseEvent.class)) return;
            if (!mouseEventsInGame()) return;
            // LWJGL 2 coordinates (origin bottom left), as Mouse.getX/getY: mods compare them with displayHeight - y (DragonAPI's popup button)
            int wheel = (int) Math.signum(e.getScrollDelta()) * 120;
            var event = new legacyconnector.v1_7_10.net.minecraftforge.client.event.MouseEvent(legacyconnector.v1_7_10.org.lwjgl.input.Mouse.getX(),
                    legacyconnector.v1_7_10.org.lwjgl.input.Mouse.getY(), 0, 0,
                    wheel, -1, false);
            // handlers read the wheel through LWJGL (Mouse.getEventDWheel()), as vanilla did, not from the event: without the event's own wheel it
            // answered the last SCREEN scroll, always the same direction (Fisk's speedsters could lower their speed setting but never raise it)
            legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEventWheel(wheel, true);
            try {
                if (forge().post(event)) e.setCanceled(true);
            } finally {
                legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEventWheel(0, false);
            }
        });
        // Forge 1.7.10 posted MouseEvent for plain mouse movement too (button -1, dx/dy = movement, positive y up)
        double[] lastPos = {Double.NaN, Double.NaN};
        gameBus.addListener((net.minecraftforge.event.TickEvent.RenderTickEvent e) -> {
            if (e.phase != net.minecraftforge.event.TickEvent.Phase.START) return;
            var mc = net.minecraft.client.Minecraft.getInstance();
            var mh = mc.mouseHandler;
            double x = mh.xpos(), y = mh.ypos(), px = lastPos[0], py = lastPos[1];
            lastPos[0] = x;
            lastPos[1] = y;
            if (mc.screen != null || mc.player == null || Double.isNaN(px) || !mh.isMouseGrabbed()) return;
            int dx = (int) Math.round(x - px), dy = (int) Math.round(py - y);
            if ((dx == 0 && dy == 0) || !wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.MouseEvent.class)) return;
            if (!mouseEventsInGame()) return;
            // a movement has no wheel: without its own 0, Mouse.getEventDWheel() answered the total of earlier SCREEN scrolling and a handler that reads
            // it there (a distance or speed set with the wheel) took another scroll step with every turn of the view
            legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEventWheel(0, true);
            try {
                forge().post(new legacyconnector.v1_7_10.net.minecraftforge.client.event.MouseEvent((int) x, (int) y, dx, dy, 0, -1, false));
            } finally {
                legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEventWheel(0, false);
            }
        });
        gameBus.addListener((net.minecraftforge.client.event.InputEvent.MouseButton.Pre e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.MouseEvent.class)) return;
            if (!mouseEventsInGame()) return;
            // LWJGL 2 coordinates (origin bottom left), as Mouse.getX/getY
            var event = new legacyconnector.v1_7_10.net.minecraftforge.client.event.MouseEvent(legacyconnector.v1_7_10.org.lwjgl.input.Mouse.getX(),
                    legacyconnector.v1_7_10.org.lwjgl.input.Mouse.getY(), 0, 0, 0,
                    e.getButton(), e.getAction() != 0);
            legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEvent(e.getButton(), e.getAction() != 0);
            legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEventWheel(0, true); // a click has no wheel movement either
            try {
                if (forge().post(event)) e.setCanceled(true);
            } finally {
                legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEventWheel(0, false);
                legacyconnector.v1_7_10.org.lwjgl.input.Mouse.mcc$setEvent(-1, false);
            }
        });
        gameBus.addListener((net.minecraftforge.client.event.RenderPlayerEvent.Pre e) -> {
            if (dev.modding.legacyconnector.v1_7_10.client.LegacyPlayerRendererOverride.registered(e.getEntity()) != null && !e.isCanceled()) {
                // a mod replaced the player renderer: it draws every player (JBRA), the modern draw is skipped when it did
                double[] mine = legacyRenderPos(e.getPoseStack(), e.getEntity(), e.getPartialTick());
                viewerShiftY = e.getEntity() == net.minecraft.client.Minecraft.getInstance().player ? frameShiftY : 0;
                try {
                    if (dev.modding.legacyconnector.v1_7_10.client.LegacyPlayerRendererOverride.draw(e.getEntity(), e.getPartialTick(), e.getPoseStack(),
                            e.getMultiBufferSource(), e.getPackedLight(), mine)) {
                        e.setCanceled(true);
                        return;
                    }
                } finally {
                    viewerShiftY = 0;
                }
            }
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderPlayerEvent.Pre.class)) return;
            if (!(EntityBridge.wrap(e.getEntity()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player)) return;
            float partial = e.getPartialTick();
            double[] at = legacyRenderPos(e.getPoseStack(), e.getEntity(), partial);
            double[] shift = originShift(at, partial);
            double x = at[0] - shift[0], y = at[1] - shift[1], z = at[2] - shift[2];
            viewerShiftY = e.getEntity() == net.minecraft.client.Minecraft.getInstance().player ? frameShiftY : 0;
            boolean prevInRenderPlayer = legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer.mcc$inRenderPlayerEvent;
            legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer.mcc$inRenderPlayerEvent = true;
            try {
                var shown = legacyRenderPlayer();
                dev.modding.legacyconnector.core.client.LegacyShadows.remember(shown, shown.mcc$shadowSize());
                var pre = new legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderPlayerEvent.Pre(player, shown, partial, x, y, z);
                boolean canceled = postInWorld(pre, e.getPoseStack(), e.getMultiBufferSource(), e.getPackedLight(), at, shift);
                dev.modding.legacyconnector.core.client.LegacyShadows.forward(e.getRenderer(), shown, shown.mcc$shadowSize());
                if (canceled) {
                    e.setCanceled(true);
                    return;
                }
                // Specials.Pre/Post are posted from the specials layer (inside the model's matrix, as 1.7.10's renderSpecials did), see postPlayerSpecials
                syncHiddenParts(e.getRenderer().getModel(), legacyRenderPlayer().modelBipedMain);
                if (legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer.mcc$hatReplaced(legacyRenderPlayer().modelBipedMain)) {
                    // the handler's own hat part is drawn in the modern hat's place by the specials layer (drawReplacedHat), until its Post event resets it
                    e.getRenderer().getModel().hat.visible = false;
                    replacedHatPlayer = e.getEntity();
                }
            } finally {
                legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer.mcc$inRenderPlayerEvent = prevInRenderPlayer;
                viewerShiftY = 0;
            }
        });
        gameBus.addListener((net.minecraftforge.client.event.RenderPlayerEvent.Post e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderPlayerEvent.Post.class)) return;
            if (!(EntityBridge.wrap(e.getEntity()) instanceof legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player)) return;
            float partial = e.getPartialTick();
            double[] at = legacyRenderPos(e.getPoseStack(), e.getEntity(), partial);
            double[] shift = originShift(at, partial);
            double x = at[0] - shift[0], y = at[1] - shift[1], z = at[2] - shift[2];
            viewerShiftY = e.getEntity() == net.minecraft.client.Minecraft.getInstance().player ? frameShiftY : 0;
            boolean prevInRenderPlayer = legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer.mcc$inRenderPlayerEvent;
            legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer.mcc$inRenderPlayerEvent = true;
            try {
                postInWorld(new legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderPlayerEvent.Post(player, legacyRenderPlayer(), partial, x, y, z),
                        e.getPoseStack(), e.getMultiBufferSource(), e.getPackedLight(), at, shift);
            } finally {
                legacyconnector.v1_7_10.net.minecraft.client.renderer.entity.RenderPlayer.mcc$inRenderPlayerEvent = prevInRenderPlayer;
                viewerShiftY = 0;
            }
        });
        // (every living entity drawn, every frame: nothing is computed or wrapped unless a legacy listener wants the event)
        gameBus.addListener((net.minecraftforge.client.event.RenderLivingEvent.Pre<?, ?> e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Pre.class)) return;
            double[] at = legacyRenderPos(e.getPoseStack(), e.getEntity(), e.getPartialTick());
            double[] shift = originShift(at, e.getPartialTick());
            var legacy = livingRenderEvent(e.getEntity(), true, at);
            if (legacy != null && postInWorld(legacy, e.getPoseStack(), e.getMultiBufferSource(), e.getPackedLight(), at, shift)) e.setCanceled(true);
        });
        gameBus.addListener((net.minecraftforge.client.event.RenderLivingEvent.Post<?, ?> e) -> {
            if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.client.event.RenderLivingEvent.Post.class)) return;
            double[] at = legacyRenderPos(e.getPoseStack(), e.getEntity(), e.getPartialTick());
            double[] shift = originShift(at, e.getPartialTick());
            var legacy = livingRenderEvent(e.getEntity(), false, new double[] {at[0] - shift[0], at[1] - shift[1], at[2] - shift[2]});
            if (legacy != null) postInWorld(legacy, e.getPoseStack(), e.getMultiBufferSource(), e.getPackedLight(), at, shift);
        });
        gameBus.addListener((net.minecraftforge.event.TickEvent.ClientTickEvent e) -> {
            if (wants(fml(), TickEvent.ClientTickEvent.class)) {
                fml().post(new TickEvent.ClientTickEvent(e.phase == net.minecraftforge.event.TickEvent.Phase.START ? TickEvent.Phase.START : TickEvent.Phase.END));
            }
        });
        gameBus.addListener((net.minecraftforge.event.entity.player.ItemTooltipEvent e) -> {
            if (!wants(forge(), ItemTooltipEvent.class) || e.getItemStack().isEmpty()) return;
            // the creative search index builds tooltips with no player; 1.7.10 handlers read event.entityPlayer.worldObj unguarded
            net.minecraft.world.entity.player.Player tipPlayer = e.getEntity() != null ? e.getEntity() : dev.modding.legacyconnector.v1_7_10.client.ClientGui.localPlayer();
            if (tipPlayer == null) return;
            List<String> lines = new ArrayList<>();
            for (Component c : e.getToolTip()) lines.add(c.getString());
            int before = lines.size();
            List<String> original = List.copyOf(lines);
            forge().post(new ItemTooltipEvent(ItemStack.mcc$wrap(e.getItemStack()), player(tipPlayer), lines,
                    e.getFlags().isAdvanced()));
            if (lines.size() >= before && lines.subList(0, before).equals(original)) {
                for (String s : lines.subList(before, lines.size())) e.getToolTip().add(Component.literal(s));
            } else {
                e.getToolTip().clear();
                for (String s : lines) e.getToolTip().add(Component.literal(s));
            }
        });
    }

    private static legacyconnector.v1_7_10.net.minecraft.world.Explosion legacyExplosion(World world, net.minecraft.world.level.Explosion modern) {
        var source = modern.getDirectSourceEntity();
        var center = modern.getPosition();
        return new legacyconnector.v1_7_10.net.minecraft.world.Explosion(world, source == null ? null : EntityBridge.wrap(source),
                center.x, center.y, center.z, 4.0F);
    }

    /** Legacy listeners see the blocks and entities the explosion hits; what they remove is spared. */
    private static boolean legacyTerrain(net.minecraft.world.level.Level level, net.minecraft.world.level.chunk.ChunkAccess chunk) {
        return level instanceof net.minecraft.server.level.ServerLevel server
                && dev.modding.legacyconnector.v1_7_10.dimension.LegacyChunkGenerator.isLegacy(server)
                && chunk.getStatus().isOrAfter(net.minecraft.world.level.chunk.ChunkStatus.NOISE);
    }

    private static void explosionDetonate(net.minecraftforge.event.level.ExplosionEvent.Detonate e) {
        if (!wants(forge(), legacyconnector.v1_7_10.net.minecraftforge.event.world.ExplosionEvent.Detonate.class)) return;
        World world = World.mcc$wrap(e.getLevel());
        var explosion = legacyExplosion(world, e.getExplosion());
        for (net.minecraft.core.BlockPos p : e.getAffectedBlocks()) {
            explosion.affectedBlockPositions.add(new legacyconnector.v1_7_10.net.minecraft.world.ChunkPosition(p.getX(), p.getY(), p.getZ()));
        }
        List<legacyconnector.v1_7_10.net.minecraft.entity.Entity> entities = new ArrayList<>();
        for (net.minecraft.world.entity.Entity entity : e.getAffectedEntities()) entities.add(EntityBridge.wrap(entity));
        forge().post(new legacyconnector.v1_7_10.net.minecraftforge.event.world.ExplosionEvent.Detonate(world, explosion, entities));
        java.util.Set<Object> keptBlocks = new java.util.HashSet<>(explosion.affectedBlockPositions);
        e.getAffectedBlocks().removeIf(p -> !keptBlocks.contains(new legacyconnector.v1_7_10.net.minecraft.world.ChunkPosition(p.getX(), p.getY(), p.getZ())));
        java.util.Set<net.minecraft.world.entity.Entity> keptEntities = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (var entity : entities) if (entity != null) keptEntities.add(entity.mcc$entity());
        e.getAffectedEntities().removeIf(entity -> !keptEntities.contains(entity));
    }

    /** Provider classes that declare their own {@code updateWeather} (a mod's dimension), by class. */
    private static final ClassValue<Boolean> OWN_WEATHER = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Class<?> c = type; c != null && !c.getName().startsWith("legacyconnector."); c = c.getSuperclass()) {
                try {
                    c.getDeclaredMethod("updateWeather");
                    return true;
                } catch (NoSuchMethodException | LinkageError ignored) {
                }
            }
            return false;
        }
    };
    private static final java.util.Set<Class<?>> WEATHER_FAILURES = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 1.7.10's World.tick called {@code provider.updateWeather()} every tick on both sides, and mods' dimensions keep their state
     * there: Witchery's dream world finds out there whether a sleeper has a nightmare (dark sky, disturbed cotton drops instead of
     * wispy cotton). The modern level runs the weather itself, so only providers that declare their own are called.
     */
    private static void providerWeather(net.minecraft.world.level.Level level) {
        if (level instanceof net.minecraft.server.level.ServerLevel sl && isTemplateDimension(sl)) return;
        World world = World.mcc$wrap(level);
        var provider = world == null ? null : World.mcc$get$provider(world);
        if (provider == null || !OWN_WEATHER.get(provider.getClass())) return;
        try {
            provider.updateWeather();
        } catch (RuntimeException | LinkageError e) {
            if (WEATHER_FAILURES.add(provider.getClass())) org.slf4j.LoggerFactory.getLogger("LegacyConnector/Events").warn("updateWeather of {} failed (logged once)", provider.getClass().getName(), e);
        }
    }

    private static void worldTick(net.minecraft.world.level.Level level, TickEvent.Phase phase) {
        if (phase == TickEvent.Phase.START) providerWeather(level);
        // 1.7.10 posted WorldTickEvent for server worlds only (the client had ClientTickEvent); handlers cast event.world to
        // WorldServer without checking the side (Galacticraft's TickHandlerServer).
        if (level.isClientSide) return;
        if (wants(fml(), TickEvent.WorldTickEvent.class)) {
            fml().post(new TickEvent.WorldTickEvent(Side.SERVER, phase, World.mcc$wrap(level)));
        }
    }

    /** Load, Unload and Save: the interest check must use the concrete event class (listeners subscribe to {@code WorldEvent.Load}, not to the base class). */
    private static void worldEvent(LevelAccessor level, java.util.function.Function<World, WorldEvent> factory) {
        if (level instanceof net.minecraft.server.level.ServerLevel sl && isTemplateDimension(sl)) return;
        WorldEvent event = factory.apply(World.mcc$wrap(level));
        if (!wants(forge(), event.getClass())) return;
        forge().post(event);
    }

    /**
     * The level this layer makes for a provider type nobody registered a dimension for (Mystcraft registers its provider type and
     * creates the dimensions of its ages later): 1.7.10 had no such world, and a provider that needs its dimension's data cannot be
     * built there. Mods must not see load/unload/save events of it (Mystcraft's handler dereferenced the missing age data).
     */
    private static boolean isTemplateDimension(net.minecraft.server.level.ServerLevel level) {
        Integer id = dev.modding.legacyconnector.v1_7_10.dimension.LegacyDimensions.idOf(level.dimension().location());
        if (id == null || legacyconnector.v1_7_10.net.minecraftforge.common.DimensionManager.mcc$registered(id)) return false;
        if (dev.modding.legacyconnector.v1_7_10.dimension.LegacyDimensions.providerBroken(id)) return true;
        try {
            var w = World.mcc$wrap(level);
            World.mcc$get$provider(w);
            return w.mcc$providerFailed;
        } catch (RuntimeException | LinkageError e) {
            return true;
        }
    }

    private static EntityPlayer player(net.minecraft.world.entity.player.Player p) {
        return (EntityPlayer) EntityBridge.wrap(p);
    }

    private static net.minecraftforge.eventbus.api.Event.Result tri(Event.Result r) {
        return switch (r) {
            case ALLOW -> net.minecraftforge.eventbus.api.Event.Result.ALLOW;
            case DENY -> net.minecraftforge.eventbus.api.Event.Result.DENY;
            default -> net.minecraftforge.eventbus.api.Event.Result.DEFAULT;
        };
    }

    static DamageSource legacySource(net.minecraft.world.damagesource.DamageSource modern) {
        String type = modern.getMsgId();
        // 1.7.10's anvil and falling-block damage had no entity; the modern ones carry the falling block entity, which legacy mobs would take
        // as their attacker (EntityMob.attackEntityFrom keeps the source's entity as its target and casts it to a living entity)
        if (type.equals("anvil")) return DamageSource.anvil;
        if (type.equals("fallingBlock") || type.equals("fallingStalactite")) return DamageSource.fallingBlock;
        if (modern.getDirectEntity() != null || modern.getEntity() != null) return DamageSource.mcc$wrap(modern);
        // Vanilla environmental sources are the legacy singletons (mods compare with == or read the flags: ProjectE's fire immunity).
        switch (type) {
            case "inFire": return DamageSource.inFire;
            case "onFire": return DamageSource.onFire;
            case "lava": return DamageSource.lava;
            case "inWall": return DamageSource.inWall;
            case "drown": return DamageSource.drown;
            case "starve": return DamageSource.starve;
            case "cactus": return DamageSource.cactus;
            case "fall": return DamageSource.fall;
            case "outOfWorld": return DamageSource.outOfWorld;
            // the /kill command: 1.7.10's dealt outOfWorld damage, which mods' damage guards (shields, death prevention) let through
            case "genericKill": return DamageSource.outOfWorld;
            case "generic": return DamageSource.generic;
            case "magic": return DamageSource.magic;
            case "wither": return DamageSource.wither;
            case "anvil": return DamageSource.anvil;
            case "fallingBlock": return DamageSource.fallingBlock;
            default: break;
        }
        return DamageSource.mcc$wrap(modern); // keeps the flags (fire, projectile, ...)
    }

    private static void notifyFailures(net.minecraft.world.entity.player.Player player) {
        if (player.hasPermissions(2)) showRiskNotice(player);
        var failures = dev.modding.legacyconnector.core.LegacyLifecycle.failures();
        if (failures.isEmpty() || !player.hasPermissions(2)) return;
        player.sendSystemMessage(Component.literal("§c[MC Compatibility] " + dev.modding.legacyconnector.core.LegacyLifecycle.failureSummary()
                + " See logs/latest.log and logs/legacyconnector-report.txt."));
    }

    /** The loader's once-per-mod-set summary of risky translated mods ({@code RiskyMods}), shown in chat instead of FML's loading screen. */
    private static void showRiskNotice(net.minecraft.world.entity.player.Player player) {
        try {
            java.nio.file.Path f = net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get().resolve(".legacyconnector").resolve("pending-risk-notice.txt");
            if (!java.nio.file.Files.isRegularFile(f)) return;
            String text = java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
            java.nio.file.Files.deleteIfExists(f);
            player.sendSystemMessage(Component.literal("§e" + text));
        } catch (java.io.IOException | RuntimeException ignored) {
            // only a courtesy message
        }
    }

    private static final ThreadLocal<Boolean> START_BREAK = ThreadLocal.withInitial(() -> false);
    private static final net.minecraft.world.entity.EquipmentSlot[] ARMOR_SLOTS = {net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
            net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET};
    private static int armorTickFailures;
    private static int specialArmorFailures;

    /**
     * 1.7.10 {@code EntityPlayer.damageArmor}: every worn {@code ItemArmor} loses max(1, damage / 4) durability for a hit that does not
     * bypass armor. The modern game wears down only {@code ArmorItem}s, which a legacy armor item (an adapter) is not, so mods' armor
     * (IC2's bronze, Thaumcraft's thaumium) never lost durability. {@code ISpecialArmor} pieces take theirs in {@link #specialArmor}
     * (Forge's {@code damageArmor} of the piece).
     */
    private static void wearLegacyArmor(net.minecraftforge.event.entity.living.LivingDamageEvent e) {
        if (!(e.getEntity() instanceof net.minecraft.world.entity.player.Player player) || player.level().isClientSide()) return;
        var source = e.getSource();
        if (source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR) || e.getAmount() <= 0.0F) return;
        int amount = Math.max(1, (int) (e.getAmount() / 4.0F));
        for (var slot : ARMOR_SLOTS) {
            var stack = player.getItemBySlot(slot);
            if (stack.isEmpty() || stack.getItem() instanceof net.minecraft.world.item.ArmorItem || !stack.isDamageableItem()
                    || !(stack.getItem() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyItemAdapter adapter)
                    || !(adapter.legacyItem() instanceof legacyconnector.v1_7_10.net.minecraft.item.ItemArmor)
                    || adapter.legacyItem() instanceof legacyconnector.v1_7_10.net.minecraftforge.common.ISpecialArmor) continue;
            if (dev.modding.legacyconnector.core.LegacyConfig.legacyArmor() && ((legacyconnector.v1_7_10.net.minecraft.item.ItemArmor) adapter.legacyItem()).damageReduceAmount > 0) continue;
            if (source.is(net.minecraft.tags.DamageTypeTags.IS_FIRE) && stack.getItem().isFireResistant()) continue;
            stack.hurtAndBreak(cappedWear(stack, amount), player, p -> p.broadcastBreakEvent(slot));
        }
    }

    /** At most the wear that can still matter: enough to break the stack even if Unbreaking spared every point it could (per-point loops stay short). */
    public static int cappedWear(net.minecraft.world.item.ItemStack stack, int amount) {
        long left = (long) stack.getMaxDamage() - stack.getDamageValue() + 1;
        return (int) Math.max(1, Math.min(amount, left * 4));
    }

    /** Applies the {@code ISpecialArmor} pieces a living entity wears to incoming damage (1.7.10 slots: 0 boots .. 3 helmet). */
    /** A player using a legacy item whose use action is {@code block} (a 1.7.10 sword held up). */
    private static boolean legacyBlocking(net.minecraft.world.entity.LivingEntity living) {
        if (!(living instanceof net.minecraft.world.entity.player.Player player) || !player.isUsingItem()) return false;
        var stack = player.getUseItem();
        return !stack.isEmpty() && (stack.getItem() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyItemAdapter
                || stack.getItem() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockItemAdapter)
                && stack.getUseAnimation() == net.minecraft.world.item.UseAnim.BLOCK;
    }

    private static void legacyBlock(net.minecraftforge.event.entity.living.LivingHurtEvent e) {
        if (e.isCanceled() || e.getAmount() <= 0.0F || !legacyBlocking(e.getEntity())) return;
        if (legacySource(e.getSource()).isUnblockable()) return;
        e.setAmount((1.0F + e.getAmount()) * 0.5F);
    }

    private static void specialArmor(net.minecraftforge.event.entity.living.LivingHurtEvent e) {
        if (e.isCanceled() || e.getAmount() <= 0.0F || specialArmorFailures > 20) return;
        var living = e.getEntity();
        boolean formula = dev.modding.legacyconnector.core.LegacyConfig.legacyArmor();
        ItemStack[] worn = null;
        boolean plain = false;
        for (int i = 0; i < 4; i++) {
            var stack = living.getItemBySlot(ARMOR_SLOTS[3 - i]);
            if (stack.isEmpty() || !(stack.getItem() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyItemAdapter adapter)) continue;
            Object legacy = adapter.legacyItem();
            boolean special = legacy instanceof legacyconnector.v1_7_10.net.minecraftforge.common.ISpecialArmor;
            boolean plainPiece = formula && legacy instanceof legacyconnector.v1_7_10.net.minecraft.item.ItemArmor armor && armor.damageReduceAmount > 0;
            if (!special && !plainPiece) continue;
            if (worn == null) worn = new ItemStack[4];
            worn[i] = ItemStack.mcc$wrap(stack);
            plain |= plainPiece || special && formula;
        }
        if (worn == null) return;
        try {
            EntityLivingBase victim = (EntityLivingBase) EntityBridge.wrap(living);
            float left = legacyconnector.v1_7_10.net.minecraftforge.common.ISpecialArmor.ArmorProperties.ApplyArmor(victim, worn,
                    legacySource(e.getSource()), e.getAmount());
            if (plain) LegacyArmor1710.excludeFromModernArmor(living);
            if (left <= 0.0F) e.setCanceled(true);
            else e.setAmount(left);
        } catch (RuntimeException | LinkageError ex) {
            if (specialArmorFailures++ < 3) org.slf4j.LoggerFactory.getLogger("LegacyConnector/Events").error("ISpecialArmor of {} failed", living, ex);
        }
    }

    /** 1.7.10 called {@code Item.onArmorTick} for every worn armor stack on every player tick (boots of the traveller, hover armor, ...). */
    private static void armorTick(net.minecraft.world.entity.player.Player player) {
        if (armorTickFailures > 20) return;
        for (var slot : ARMOR_SLOTS) {
            var stack = player.getItemBySlot(slot);
            if (stack.isEmpty() || !(stack.getItem() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyItemAdapter adapter)
                    || !(adapter.legacyItem() instanceof legacyconnector.v1_7_10.net.minecraft.item.Item item)) continue;
            try {
                item.onArmorTick(World.mcc$wrap(player.level()), player(player), ItemStack.mcc$wrap(stack));
            } catch (RuntimeException | LinkageError ex) {
                if (armorTickFailures++ < 3) org.slf4j.LoggerFactory.getLogger("LegacyConnector/Events").error("onArmorTick of {} failed", item.getClass().getName(), ex);
            }
        }
    }

    /**
     * 1.7.10 posted MouseEvent from the in-game input loop only: a world loaded and no screen open (or one that let input through).
     * Posted on the title or loading screen, handlers found no player (Witchery's onMouseEvent threw).
     */
    private static boolean mouseEventsInGame() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        return mc.player != null && mc.level != null && mc.screen == null;
    }

    /**
     * An empty bucket on a source block of a legacy fluid that no handler took: filled through Forge's {@code FluidContainerRegistry} (the
     * filled bucket the fluid's mod registered for the empty bucket), the block drained through {@code IFluidBlock.drain} or removed. 1.7.10
     * left this to each mod's own FillBucketEvent handler, and mods without one had buckets that only poured.
     */
    private static void mcc$fillFromLegacyFluid(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickItem e, World world,
            legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition mop) {
        int x = mop.blockX, y = mop.blockY, z = mop.blockZ;
        var state = e.getLevel().getBlockState(new net.minecraft.core.BlockPos(x, y, z));
        if (!(state.getBlock() instanceof dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter) || BlockBridge.legacyMeta(state) != 0) return;
        legacyconnector.v1_7_10.net.minecraft.block.Block block = BlockBridge.legacyBlock(state);
        legacyconnector.v1_7_10.net.minecraftforge.fluids.Fluid fluid = legacyconnector.v1_7_10.net.minecraftforge.fluids.FluidRegistry.lookupFluidForBlock(block);
        var fluidBlock = block instanceof legacyconnector.v1_7_10.net.minecraftforge.fluids.IFluidBlock fb ? fb : null;
        if (fluid == null && fluidBlock != null) fluid = fluidBlock.getFluid();
        if (fluid == null) return;
        var filled = legacyconnector.v1_7_10.net.minecraftforge.fluids.FluidContainerRegistry.fillFluidContainer(
                new legacyconnector.v1_7_10.net.minecraftforge.fluids.FluidStack(fluid, 1000),
                new legacyconnector.v1_7_10.net.minecraft.item.ItemStack(legacyconnector.v1_7_10.net.minecraft.init.Items.bucket));
        if (filled == null) return;
        var player = e.getEntity();
        var level = e.getLevel();
        if (!level.isClientSide) {
            if (fluidBlock != null) {
                if (!fluidBlock.canDrain(world, x, y, z)) return;
                fluidBlock.drain(world, x, y, z, true);
            }
            if (BlockBridge.legacyBlock(level.getBlockState(new net.minecraft.core.BlockPos(x, y, z))) == block) world.setBlockToAir(x, y, z);
            level.playSound(null, player.getX(), player.getY(), player.getZ(), net.minecraft.sounds.SoundEvents.BUCKET_FILL,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.0F, 1.0F);
        }
        e.setCanceled(true);
        e.setCancellationResult(net.minecraft.world.InteractionResult.sidedSuccess(level.isClientSide));
        if (player.getAbilities().instabuild) return;
        var modern = filled.mcc$modern();
        var inHand = e.getItemStack();
        inHand.shrink(1);
        if (inHand.isEmpty()) player.setItemInHand(e.getHand(), modern);
        else if (!player.getInventory().add(modern)) player.drop(modern, false);
    }
}
