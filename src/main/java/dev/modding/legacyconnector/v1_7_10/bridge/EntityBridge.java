package dev.modding.legacyconnector.v1_7_10.bridge;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import legacyconnector.v1_7_10.net.minecraft.entity.Entity;
import legacyconnector.v1_7_10.net.minecraft.entity.EntityLivingBase;
import legacyconnector.v1_7_10.net.minecraft.entity.item.EntityItem;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerClient;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayerMP;
import legacyconnector.v1_7_10.net.minecraft.world.World;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Legacy views of modern entities. One view per modern entity (weakly cached) so that legacy identity checks
 * ({@code entity == player}) and per-entity legacy state keep working.
 */
public final class EntityBridge {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/Entities");
    /**
     * Identity-keyed (Guava weak keys compare by ==): Minecraft's Entity.equals compares ids, and in singleplayer the
     * client and server players share one, which handed the client the server player's view (and vice versa).
     */
    private static final Map<net.minecraft.world.entity.Entity, Entity> VIEWS = new com.google.common.collect.MapMaker().weakKeys().makeMap();

    static {
        dev.modding.legacyconnector.core.ViewSweeper.register("1.7.10 entity", VIEWS,
                dev.modding.legacyconnector.core.ViewLiveness::entityGone);
    }
    private static final java.util.Set<Class<?>> WARNED_HOSTLESS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.atomic.AtomicInteger CLIENT_ENTITY_IDS = new java.util.concurrent.atomic.AtomicInteger(-1000);

    /** Where extended properties of vanilla entities (players) are kept in the modern persistent data. */
    public static final String EXTENDED_KEY = "LegacyConnectorExtended";

    private EntityBridge() {}

    /** Saves the extended properties of every vanilla entity view (world saves, logouts, server stop). */
    public static void registerSaving() {
        dev.modding.legacyconnector.core.EntityLegacyData.keep(EntityBridge::saveExtended, modern -> {
            Entity view = VIEWS.get(modern);
            if (view != null && !view.mcc$hosted()) readSaved(view, modern);
        });
        var bus = net.minecraftforge.common.MinecraftForge.EVENT_BUS;
        bus.addListener((net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) -> saveExtended(e.getEntity()));
        bus.addListener((net.minecraftforge.event.server.ServerStoppingEvent e) -> saveAllExtended());
        bus.addListener((net.minecraftforge.event.level.LevelEvent.Save e) -> saveAllExtended());
    }

    private static void saveAllExtended() {
        java.util.List<net.minecraft.world.entity.Entity> entities;
        synchronized (VIEWS) {
            entities = new java.util.ArrayList<>(VIEWS.keySet());
        }
        for (var e : entities) saveExtended(e);
    }

    /** Writes the extended properties of a vanilla entity's view into its persistent data (before it is saved). */
    public static void saveExtended(net.minecraft.world.entity.Entity modern) {
        Entity view = VIEWS.get(modern);
        if (view == null || view.mcc$hosted() || !view.mcc$hasExtended()) return;
        var tag = new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound();
        view.mcc$saveExtended(tag);
        modern.getPersistentData().put(EXTENDED_KEY, tag.mcc$modern());
    }

    /** The legacy view of a modern entity if one exists already (never creates one). */
    public static Entity knownView(net.minecraft.world.entity.Entity modern) {
        if (modern == null) return null;
        if (dev.modding.legacyconnector.core.perf.Perf.ENTITY_VIEW_CACHE
                && ((dev.modding.legacyconnector.core.perf.LegacySlot) modern).legacyconnector$slot1710() instanceof Entity known) {
            return known;
        }
        return VIEWS.get(modern);
    }

    /** The modern player a mod subclass of the player class (a coremod's class swap) is being constructed as a view of, on this thread. */
    private static final ThreadLocal<net.minecraft.world.entity.Entity> VIEW_BINDING = new ThreadLocal<>();

    /**
     * Runs a legacy constructor of a mod class that extends a shim player class (the class swap): the shim's base constructors adopt {@code modern}
     * instead of making a stand-in fake player. Returns what the constructor made.
     */
    public static Object construct(net.minecraft.world.entity.Entity modern, java.util.concurrent.Callable<?> constructor) throws ReflectiveOperationException {
        var previous = VIEW_BINDING.get();
        VIEW_BINDING.set(modern);
        try {
            return constructor.call();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ReflectiveOperationException(e);
        } finally {
            if (previous != null) VIEW_BINDING.set(previous);
            else VIEW_BINDING.remove();
        }
    }

    /** Called by the shim player constructors: the modern player being viewed by the class a swap constructs (read once), or null. */
    public static net.minecraft.world.entity.Entity takeViewBinding() {
        var m = VIEW_BINDING.get();
        if (m != null) VIEW_BINDING.remove();
        return m;
    }

    /** The modern entities whose view this thread is constructing. */
    private static final ThreadLocal<java.util.Set<net.minecraft.world.entity.Entity>> CREATING =
            ThreadLocal.withInitial(() -> java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
    /** Views constructed on this thread whose {@code EntityConstructing} / {@code readSaved} hooks are currently running. */
    private static final ThreadLocal<java.util.Map<net.minecraft.world.entity.Entity, Entity>> INITIALIZING =
            ThreadLocal.withInitial(java.util.IdentityHashMap::new);
    private static final java.util.concurrent.locks.ReentrantLock[] VIEW_STRIPES = createStripes();

    private static java.util.concurrent.locks.ReentrantLock[] createStripes() {
        var locks = new java.util.concurrent.locks.ReentrantLock[64];
        for (int i = 0; i < locks.length; i++) locks[i] = new java.util.concurrent.locks.ReentrantLock();
        return locks;
    }

    private static java.util.concurrent.locks.ReentrantLock stripeFor(net.minecraft.world.entity.Entity modern) {
        int h = System.identityHashCode(modern);
        return VIEW_STRIPES[(h ^ (h >>> 16)) & (VIEW_STRIPES.length - 1)];
    }

    public static Entity wrap(net.minecraft.world.entity.Entity modern) {
        if (modern == null) return null;
        if (modern instanceof dev.modding.legacyconnector.core.host.LegacyPartEntity part && part.legacy() instanceof Entity legacy) return legacy;
        // perf.entityViewCache: the view kept on the entity (wrapped for every legacy event and callback of every entity each tick);
        // VIEWS stays the record of all views (saving, sweeping), the field only mirrors it
        if (dev.modding.legacyconnector.core.perf.Perf.ENTITY_VIEW_CACHE
                && ((dev.modding.legacyconnector.core.perf.LegacySlot) modern).legacyconnector$slot1710() instanceof Entity known) {
            return known;
        }
        Entity view = VIEWS.get(modern);
        if (view != null) {
            remember(modern, view);
            return view;
        }
        Entity inFlight = INITIALIZING.get().get(modern);
        if (inFlight != null) return inFlight;
        if (CREATING.get().contains(modern)) return null;

        var stripe = stripeFor(modern);
        boolean locked = false;
        try {
            locked = stripe.tryLock(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            view = VIEWS.get(modern);
            if (view != null) {
                remember(modern, view);
                return view;
            }
            inFlight = INITIALIZING.get().get(modern);
            if (inFlight != null) return inFlight;
            // while its view is being constructed the entity has none yet: 1.7.10 code run by the constructor (a coremod's constructor insertion,
            // CoremodConstructorTails) saw the object only as `this`, never through the game (Minecraft.thePlayer was set after the player was
            // constructed; Smart Moving resets its options when it is still null), and a lookup here would construct another view, endlessly
            var creating = CREATING.get();
            if (!creating.add(modern)) return null;
            try {
                view = create(modern);
            } finally {
                creating.remove(modern);
            }
            var init = INITIALIZING.get();
            init.put(modern, view);
            try {
                // Legacy fired EntityConstructing for every entity; mods attach attributes and extended properties here.
                view.mcc$fireConstructing();
                readSaved(view, modern);
                VIEWS.put(modern, view);
                remember(modern, view);
            } finally {
                init.remove(modern);
            }
            return view;
        } finally {
            if (locked) stripe.unlock();
        }
    }

    /** Gives a view the extended properties kept in the persistent data; asked also when they saved nothing (mods set their defaults there). */
    private static void readSaved(Entity view, net.minecraft.world.entity.Entity modern) {
        if (!view.mcc$hasExtended() || !modern.getPersistentData().contains(EXTENDED_KEY, 10)) return;
        view.mcc$loadExtended(new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound(modern.getPersistentData().getCompound(EXTENDED_KEY)));
    }

    /** The view already made for a modern entity, or null (no view is created). */
    public static Entity existing(net.minecraft.world.entity.Entity modern) {
        return modern == null ? null : VIEWS.get(modern);
    }

    private static Entity create(net.minecraft.world.entity.Entity modern) {
        if (modern instanceof net.minecraftforge.common.util.FakePlayer fp) return new legacyconnector.v1_7_10.net.minecraftforge.common.util.FakePlayer(fp);
        if (modern instanceof Player swappedPlayer) {
            // a coremod made the game construct a mod subclass of the player class: the legacy view is an instance of it
            Entity swapped = PlayerSwaps1710.view(swappedPlayer);
            if (swapped != null) return swapped;
        }
        if (modern instanceof ServerPlayer sp) return new EntityPlayerMP(sp);
        if (modern instanceof Player p) {
            if (!p.level().isClientSide()) return new EntityPlayerClient(p);
            // The local player is a LocalPlayer (client class); compare by name to keep this class server-safe.
            boolean local = false;
            for (Class<?> c = p.getClass(); c != null && !local; c = c.getSuperclass()) {
                local = c.getName().equals("net.minecraft.client.player.LocalPlayer");
            }
            return local ? new legacyconnector.v1_7_10.net.minecraft.client.entity.EntityClientPlayerMP(p)
                    : new legacyconnector.v1_7_10.net.minecraft.client.entity.EntityOtherPlayerMP(p);
        }
        if (dev.modding.legacyconnector.core.swap.ClassSwaps.NON_PLAYER) {
            // a coremod made the game construct a mod subclass of this entity's class (dormant unless a swap names a class other than a player's)
            Entity swapped = PlayerSwaps1710.view(modern);
            if (swapped != null) return swapped;
        }
        if (modern instanceof ItemEntity item) return new EntityItem(item);
        if (modern instanceof net.minecraft.world.entity.ExperienceOrb orb) return new legacyconnector.v1_7_10.net.minecraft.entity.item.EntityXPOrb(orb);
        if (modern instanceof net.minecraft.world.entity.npc.Villager villager) return new VillagerView(villager);
        if (modern instanceof net.minecraft.world.entity.vehicle.AbstractMinecartContainer cart) return new MinecartContainerView(cart);
        if (modern instanceof net.minecraft.world.entity.vehicle.AbstractMinecart cart) return new MinecartView(cart);
        if (modern instanceof net.minecraft.world.entity.vehicle.Boat boat) return new legacyconnector.v1_7_10.net.minecraft.entity.item.EntityBoat(boat);
        if (modern instanceof net.minecraft.world.entity.decoration.ItemFrame frame) return new legacyconnector.v1_7_10.net.minecraft.entity.item.EntityItemFrame(frame);
        if (modern instanceof net.minecraft.world.entity.decoration.Painting painting) return new legacyconnector.v1_7_10.net.minecraft.entity.item.EntityPainting(painting);
        if (modern instanceof net.minecraft.world.entity.decoration.LeashFenceKnotEntity knot) return new legacyconnector.v1_7_10.net.minecraft.entity.EntityLeashKnot(knot);
        if (modern instanceof net.minecraft.world.entity.item.FallingBlockEntity falling) return new legacyconnector.v1_7_10.net.minecraft.entity.item.EntityFallingBlock(falling);
        if (modern instanceof net.minecraft.world.entity.boss.enderdragon.EndCrystal crystal) return new legacyconnector.v1_7_10.net.minecraft.entity.item.EntityEnderCrystal(crystal);
        if (modern instanceof net.minecraft.world.entity.LightningBolt bolt) return new legacyconnector.v1_7_10.net.minecraft.entity.effect.EntityLightningBolt(bolt);
        if (modern instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow && !(modern instanceof net.minecraft.world.entity.projectile.ThrownTrident)) {
            return new legacyconnector.v1_7_10.net.minecraft.entity.projectile.EntityArrow(arrow);
        }
        if (modern instanceof net.minecraft.world.entity.projectile.FishingHook hook) return new legacyconnector.v1_7_10.net.minecraft.entity.projectile.EntityFishHook(hook);
        if (modern instanceof LivingEntity living) {
            Entity typed = VanillaMobViews.create(living);
            return typed != null ? typed : new LivingView(living);
        }
        return new View(modern);
    }

    /** Registers an existing legacy object as the view of a freshly created modern entity. */
    public static void bind(Entity legacy, net.minecraft.world.entity.Entity modern) {
        legacy.mcc$entity = modern;
        VIEWS.put(modern, legacy);
        remember(modern, legacy);
    }

    /** Mirrors a VIEWS entry into the entity's own field (perf.entityViewCache). */
    private static void remember(net.minecraft.world.entity.Entity modern, Entity view) {
        if (dev.modding.legacyconnector.core.perf.Perf.ENTITY_VIEW_CACHE) {
            ((dev.modding.legacyconnector.core.perf.LegacySlot) modern).legacyconnector$setSlot1710(view);
        }
    }

    public static boolean spawn(World world, Entity entity) {
        return spawn(world, entity, true);
    }

    /** {@code event}: whether a server level posts the join event for it ({@code Chunk.addEntity} had none, {@code spawnEntityInWorld} posted it). */
    public static boolean spawn(World world, Entity entity, boolean event) {
        // the level object only (entity lookup, host creation); the entity is added through world.mcc$level(), the generation region while generating
        Level level = world.mcc$levelObject();
        if (level == null) return false;
        // a mod's own plain arrow entity is shot as a vanilla arrow (ModArrows1710)
        if (dev.modding.legacyconnector.v1_7_10.entity.ModArrows1710.replace(entity, level)) return true;
        if (entity instanceof legacyconnector.v1_7_10.net.minecraft.entity.projectile.EntityArrow arrow) arrow.mcc$beforeSpawn();
        if (entity.mcc$entity == null) {
            // Constructed without a world (or before the world was known): give it a host now.
            var host = dev.modding.legacyconnector.v1_7_10.entity.LegacyHosts.adopt(entity, world);
            if (host == null) {
                if (WARNED_HOSTLESS.add(entity.getClass())) {
                    LOG.warn("Legacy entity {} could not be given a modern host", entity.getClass().getName());
                }
                return false;
            }
            entity.mcc$hosted(host.mcc$self());
        }
        VIEWS.put(entity.mcc$entity, entity);
        remember(entity.mcc$entity, entity);
        dev.modding.legacyconnector.core.EntityKinds.spawning(entity.mcc$entity);
        // 1.7.10 added a dead entity and dropped it on the next tick; the modern level refuses it (and logs every attempt).
        if (entity.mcc$entity.isRemoved()) return false;
        if (level instanceof net.minecraft.server.level.ServerLevel sl && sl.getEntity(entity.mcc$entity.getUUID()) == entity.mcc$entity) return true;
        // A player a mod moves to another world by hand (Mystcraft's linking: respawn packet, removed from the old world's
        // lists, position set, then spawned into the new world): the modern player changes level here, at that position.
        if (entity.mcc$entity instanceof ServerPlayer sp && level instanceof ServerLevel target && sp.level() != target) {
            sp.teleportTo(target, sp.getX(), sp.getY(), sp.getZ(), sp.getYRot(), sp.getXRot());
            return true;
        }
        if (entity.mcc$hosted() && !level.isClientSide()) {
            ((dev.modding.legacyconnector.v1_7_10.entity.LegacyHost) entity.mcc$entity).mcc$syncWatcher(entity.mcc$dataWatcher().mcc$toTag());
        }
        // a client world refuses addFreshEntity (the server sends entities); 1.6.4 mods spawn client-side helpers themselves (Crafting
        // Dead's hit boxes around every mob, the targets of its client-side bullet ray trace)
        if (level.isClientSide() && level instanceof net.minecraft.client.multiplayer.ClientLevel client) {
            assignClientOnlyId(entity.mcc$entity);
            client.putNonPlayerEntity(entity.mcc$entity.getId(), entity.mcc$entity);
            return true;
        }
        var target = world.mcc$level();
        // A generator that spawns outside the chunks of its generation region (CandyCraft's underground village places its villagers
        // across a chunk border): 1.7.10 loaded that chunk; the region throws "Requested chunk unavailable". The entity joins the real
        // level on the server thread instead, where its chunk loads as any other entity's would.
        if (target instanceof net.minecraft.world.level.WorldGenLevel region && !(target instanceof ServerLevel) && level instanceof ServerLevel sl
                && !dev.modding.legacyconnector.core.worldgen.RegionChunks.readable(region, net.minecraft.core.SectionPos.blockToSectionCoord(entity.mcc$entity.getBlockX()),
                        net.minecraft.core.SectionPos.blockToSectionCoord(entity.mcc$entity.getBlockZ()))) {
            var e = entity.mcc$entity;
            sl.getServer().execute(() -> {
                if (!e.isRemoved() && sl.getEntity(e.getUUID()) == null) sl.addFreshEntity(e);
            });
            return true;
        }
        // 1.7.10 took a second entity with a UUID already in the world (a copy rebuilt from saved NBT next to its original: captured,
        // cloned or moved mobs); the modern level refuses it and the entity is lost. The copy gets a UUID of its own, as spawn eggs do.
        if (target instanceof ServerLevel sl) {
            var same = sl.getEntity(entity.mcc$entity.getUUID());
            if (same != null && same != entity.mcc$entity && !same.isRemoved()) entity.mcc$entity.setUUID(java.util.UUID.randomUUID());
        }
        dev.modding.legacyconnector.core.worldgen.GenerationTraders.deferTrades(target, entity.mcc$entity);
        boolean added = event || !(target instanceof ServerLevel server) ? target.addFreshEntity(entity.mcc$entity) : addWithoutEvent(server, entity.mcc$entity);
        if (added && target instanceof net.minecraft.world.level.WorldGenLevel region && !(target instanceof ServerLevel)) {
            DeferredGenWrites.entityAdded(region, entity.mcc$entity);
        }
        return added;
    }

    private static boolean addWithoutEvent(ServerLevel level, net.minecraft.world.entity.Entity modern) {
        if (!level.entityManager.addNewEntityWithoutEvent(modern)) return false;
        modern.onAddedToWorld();
        // what the layer itself does on the join event
        DimensionPhysics1710.joined(modern, level);
        CoremodSitesMobs.joined(modern);
        return true;
    }

    public static void travelToDimension(Entity entity, int dimension) {
        if (entity.mcc$entity == null || !(entity.mcc$entity.level() instanceof ServerLevel current)) return;
        ServerLevel target = DimensionBridge.level(current.getServer(), dimension);
        if (target == null) return;
        var m = entity.mcc$entity;
        if (m instanceof ServerPlayer sp) {
            if (legacyconnector.v1_7_10.net.minecraft.server.management.ServerConfigurationManager.mcc$afterJoining(sp, () -> travelToDimension(entity, dimension))) return;
            // 1.7.10's default teleporter found or built a portal at a safe spot; the coordinates are kept, out of the rock
            net.minecraft.core.BlockPos safe = safeSpot(target, sp.blockPosition());
            dev.modding.legacyconnector.core.LegacyTravel.move(sp, target, safe.getX() + 0.5D, safe.getY(), safe.getZ() + 0.5D);
        } else {
            m.changeDimension(target, new net.minecraftforge.common.util.ITeleporter() {});
        }
    }

    static int nextClientEntityId() {
        return CLIENT_ENTITY_IDS.decrementAndGet();
    }

    /** Client-only entities must use negative IDs so they never collide with server-assigned positive entity IDs. */
    static void assignClientOnlyId(net.minecraft.world.entity.Entity modern) {
        if (modern != null && modern.getId() >= 0) {
            modern.setId(nextClientEntityId());
        }
    }

    /**
     * {@code pos} if a player fits there, else the nearest place in its column with two free blocks over solid ground
     * (above first, then below), else the top of the column.
     */
    public static net.minecraft.core.BlockPos safeSpot(ServerLevel level, net.minecraft.core.BlockPos pos) {
        level.getChunk(pos);
        if (fits(level, pos)) return pos;
        for (int y = pos.getY() + 1; y < level.getMaxBuildHeight() - 1; y++) {
            var p = pos.atY(y);
            if (fits(level, p)) return p;
        }
        for (int y = pos.getY() - 1; y > level.getMinBuildHeight(); y--) {
            var p = pos.atY(y);
            if (fits(level, p)) return p;
        }
        return level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, pos);
    }

    private static boolean fits(ServerLevel level, net.minecraft.core.BlockPos p) {
        return level.getBlockState(p).getCollisionShape(level, p).isEmpty() && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()
                && !level.getBlockState(p.below()).getCollisionShape(level, p.below()).isEmpty();
    }

    public static String legacyName(Entity entity) {
        if (entity.mcc$entity == null) return entity.getClass().getSimpleName();
        var key = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.mcc$entity.getType());
        return key.getPath();
    }

    public static EntityPlayer clientPlayer() {
        if (!FMLEnvironment.dist.isClient()) return null;
        return ClientAccess.player();
    }

    /** Isolated so the dedicated server never loads client classes. */
    static final class ClientAccess {
        static EntityPlayer player() {
            var p = net.minecraft.client.Minecraft.getInstance().player;
            return p == null ? null : (EntityPlayer) wrap(p);
        }
    }

    /** View for modern living entities without a dedicated legacy class. */
    public static final class LivingView extends EntityLivingBase {
        LivingView(LivingEntity modern) {
            super(modern);
        }
    }

    /** View for modern villagers. */
    public static final class VillagerView extends legacyconnector.v1_7_10.net.minecraft.entity.passive.EntityVillager {
        VillagerView(net.minecraft.world.entity.npc.Villager modern) {
            super(modern);
        }
    }

    /** View for modern minecarts; the legacy cart types are numbered like the modern ones. */
    public static final class MinecartView extends legacyconnector.v1_7_10.net.minecraft.entity.item.EntityMinecart {
        MinecartView(net.minecraft.world.entity.vehicle.AbstractMinecart modern) {
            super(modern);
        }

        @Override
        public int getMinecartType() {
            return ((net.minecraft.world.entity.vehicle.AbstractMinecart) mcc$entity).getMinecartType().ordinal();
        }
    }

    /** View for modern chest and hopper carts. */
    public static final class MinecartContainerView extends legacyconnector.v1_7_10.net.minecraft.entity.item.EntityMinecartContainer {
        MinecartContainerView(net.minecraft.world.entity.vehicle.AbstractMinecartContainer modern) {
            super(modern);
        }

        @Override
        public int getMinecartType() {
            return ((net.minecraft.world.entity.vehicle.AbstractMinecart) mcc$entity).getMinecartType().ordinal();
        }

        @Override
        public int getSizeInventory() {
            return ((net.minecraft.world.entity.vehicle.AbstractMinecartContainer) mcc$entity).getContainerSize();
        }
    }

    /** View for any other modern entity. */
    public static final class View extends Entity {
        View(net.minecraft.world.entity.Entity modern) {
            super(modern);
        }
    }
}
