package dev.modding.legacyconnector.v1_12_2.adapter;

import dev.modding.legacyconnector.core.degraded.LegacyCall;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import legacyconnector.v1_12_2.net.minecraft.block.Block;
import legacyconnector.v1_12_2.net.minecraft.block.state.IBlockState;
import legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase;
import legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_12_2.net.minecraft.util.EnumFacing;
import legacyconnector.v1_12_2.net.minecraft.util.EnumHand;
import legacyconnector.v1_12_2.net.minecraft.world.World;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import dev.modding.legacyconnector.v1_12_2.bridge.EntityBridge1122;
import dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122;
import dev.modding.legacyconnector.v1_12_2.bridge.StatesBridge1122;
import dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122;

/**
 * The logic of a hosted 1.12.2 block, shared by its host classes: {@link Legacy1122PlainBlock} (a plain modern block, and its entity, fluid
 * and deepslate-ore kinds) and {@link Legacy1122RailBlock} (a modern rail, for mods' tracks), which forward every block method marked
 * {@link HostOverride} here (generated: tools/dev/gen_block_hosts.py). {@link Legacy1122Block} is the type both share.
 *
 * <p>The modern block standing for a 1.12.2 block. A 1.12 block saved its state as 4 metadata bits, so the modern block keeps exactly
 * that: one {@link #META} property, mapped to the legacy state through the block's own {@code getStateFromMeta}/{@code getMetaFromState}
 * (a rail host keeps its rail shape beside it, always the one of the metadata).</p>
 *
 * <p>Gameplay hooks the mod's block overrides are forwarded with legacy worlds, positions, states and players (as the 1.7.10 adapter
 * does); hooks it does not override keep the modern behaviour. Translated semantics:</p>
 * <ul>
 *     <li>right click: 1.12 called {@code onBlockActivated} for each hand before the item was used; the modern {@code useItemOn} runs
 *     for each hand (also an empty one), so it is the one forwarded, and a false answer lets the item be used;</li>
 *     <li>drops: computed by the legacy code ({@code getItemDropped}, {@code quantityDropped}, {@code damageDropped}, silk touch),
 *     not by loot tables; a mod's own {@code harvestBlock} replaces the modern harvesting;</li>
 *     <li>random ticks: the legacy {@code randomTick} (an update tick by default) when the block asked for them.</li>
 * </ul>
 */
public final class Legacy1122BlockCore {
    /**
     * Legacy blocks whose hardness a legacy script set after they were built (core/scripts/ScriptLegacyProperties): their dig speed asks the
     * legacy hardness, as for a block with its own, since the modern state keeps the destroy time it was built with.
     */
    public static final java.util.Set<Object> SCRIPT_HARDNESS =
            java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));

    public static final IntegerProperty META = IntegerProperty.create("meta", 0, 15);

    /** The modern block this is the logic of (a {@link Legacy1122PlainBlock} or {@link Legacy1122RailBlock}). */
    final Legacy1122Block host;
    /** {@link #host} as a block. */
    final net.minecraft.world.level.block.Block block;

    private final Block legacy;
    private final boolean activated;
    private final boolean clicked;
    private final boolean added;
    private final boolean broken;
    private final boolean neighbor;
    private final boolean updateTick;
    private final boolean randomTick;
    private final boolean displayTick;
    private final boolean placedBy;
    private final boolean harvested;
    private final boolean playerDestroy;
    private final boolean collision;
    private final boolean walk;
    private final boolean fallen;
    private final boolean landed;
    private final boolean underwater;
    private final boolean soundType;
    private final boolean sideRendered;
    private final boolean event;
    private final boolean harvest;
    private final boolean removed;
    private final boolean comparator;
    private final boolean pickItem;
    private final boolean collisionList;
    private final boolean pushReaction;
    private final boolean relativeHardness;
    private final boolean positionHardness;
    /** The block traces rays over its collision boxes and has no bounding box of its own (1.12 stairs): those boxes are its outline. */
    private final boolean tracedBoxes;
    /**
     * The block is selected by its own collisionRayTrace, which does not trace its collision boxes (Thermal Dynamics ducts: the arms, servos and
     * filters are cuboids their tile entity hands to the ray tracer, while the bounding box is the centre): 1.12 picked what the ray tracer answers,
     * so the outline and the hit test are that, sampled, instead of the block's static bounds.
     */
    private final boolean rayTraced;
    // hooks taking an IBlockAccess
    private final boolean bounds;
    private final boolean collisionBox;
    /** The block overrides {@code isFireSource} (Forge: fire on top of it never burns out). */
    private final boolean fireSource;
    private final boolean harvestRule;
    private final boolean replaceable;
    private final boolean lightValue;
    /** The block overrides getRenderType (EnumBlockRenderType.INVISIBLE: only a tile entity renderer or nothing draws it). */
    private final boolean renderType;
    private final boolean lightOpacity;
    private final boolean slipperiness;
    private final boolean dropsList;
    /** The mod overrides dropBlockAsItemWithChance (a crop's rare extra seed is spawned there, not in getDrops). */
    private final boolean dropWithChance;
    private final boolean pickBlock;
    private final boolean explosionResistance;
    private final boolean flammability;
    private final boolean fireSpread;
    private final boolean flammable;
    private final boolean sustainsPlants;
    private final boolean customExplosion;
    private final boolean redstoneConnect;
    private final boolean weakPowerCheck;
    private final boolean explosionDrops;
    private final boolean rainFill;
    private final boolean enchantBonus;
    private final boolean entityDestroy;
    private final boolean pathNode;
    private final boolean powerSource;
    private final boolean expDrop;
    private final boolean weakPower;
    private final boolean strongPower;
    private final boolean landingEffects;
    private final boolean runningEffects;
    private final boolean neighborChange;
    private final boolean weakChanges;
    private final boolean beaconColor;
    private final boolean selectedBox;
    private final boolean beaconBase;
    private final boolean validRotations;
    private final boolean localizedName;
    private final boolean turnsState;
    private final boolean mirrorsState;
    private int failures;
    /** Set while legacy code computes a shape or breaking speed: the shim's defaults ask the modern block again, which must not recurse. */
    private static final ThreadLocal<boolean[]> IN_LEGACY_SHAPE = ThreadLocal.withInitial(() -> new boolean[1]);
    private static final ThreadLocal<boolean[]> IN_LEGACY_HARDNESS = ThreadLocal.withInitial(() -> new boolean[1]);

    Legacy1122BlockCore(Legacy1122Block host, Block legacy) {
        this(host, legacy, true);
    }

    /** @param initial false for a core published again by {@link #rebindAll} (the host's states are registered already) */
    private Legacy1122BlockCore(Legacy1122Block host, Block legacy, boolean initial) {
        this.host = host;
        this.block = (net.minecraft.world.level.block.Block) host;
        this.legacy = legacy;
        Class<?> W = World.class, P = legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.class, S = IBlockState.class;
        this.activated = overrides(legacy, "onBlockActivated", W, P, S, EntityPlayer.class, EnumHand.class, EnumFacing.class, float.class, float.class, float.class);
        this.clicked = overrides(legacy, "onBlockClicked", W, P, EntityPlayer.class);
        this.added = overrides(legacy, "onBlockAdded", W, P, S);
        this.broken = overrides(legacy, "breakBlock", W, P, S);
        this.neighbor = overrides(legacy, "neighborChanged", S, W, P, Block.class, P);
        this.updateTick = overrides(legacy, "updateTick", W, P, S, Random.class);
        this.randomTick = updateTick || overrides(legacy, "randomTick", W, P, S, Random.class);
        this.displayTick = overrides(legacy, "randomDisplayTick", S, W, P, Random.class);
        this.placedBy = overrides(legacy, "onBlockPlacedBy", W, P, S, EntityLivingBase.class, legacyconnector.v1_12_2.net.minecraft.item.ItemStack.class);
        this.harvested = overrides(legacy, "onBlockHarvested", W, P, S, EntityPlayer.class);
        this.playerDestroy = overrides(legacy, "onPlayerDestroy", W, P, S);
        this.collision = overrides(legacy, "onEntityCollision", W, P, S, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class);
        this.walk = overrides(legacy, "onEntityWalk", W, P, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class);
        this.fallen = overrides(legacy, "onFallenUpon", W, P, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class, float.class);
        this.landed = overrides(legacy, "onLanded", W, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class);
        this.underwater = legacy.getMaterialLegacy() == legacyconnector.v1_12_2.net.minecraft.block.material.Material.WATER
                && !(legacy instanceof legacyconnector.v1_12_2.net.minecraftforge.fluids.IFluidBlock)
                && !(legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockLiquid);
        this.soundType = overrides(legacy, "getSoundType", S, W, P, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class);
        this.sideRendered = overrides(legacy, "shouldSideBeRendered", S, legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess.class, P, EnumFacing.class);
        this.event = overrides(legacy, "eventReceived", S, W, P, int.class, int.class);
        this.harvest = overrides(legacy, "harvestBlock", W, EntityPlayer.class, P, S, legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntity.class,
                legacyconnector.v1_12_2.net.minecraft.item.ItemStack.class);
        this.removed = overrides(legacy, "removedByPlayer", S, W, P, EntityPlayer.class, boolean.class);
        this.comparator = overrides(legacy, "hasComparatorInputOverride", S);
        this.pickItem = overrides(legacy, "getItem", W, P, S);
        Class<?> BB = legacyconnector.v1_12_2.net.minecraft.util.math.AxisAlignedBB.class;
        this.collisionList = overrides(legacy, "addCollisionBoxToList", S, W, P, BB, java.util.List.class, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class,
                boolean.class);
        this.pushReaction = overrides(legacy, "getPushReaction", S);
        this.relativeHardness = overrides(legacy, "getPlayerRelativeBlockHardness", S, EntityPlayer.class, W, P);
        this.positionHardness = overrides(legacy, "getBlockHardness", S, W, P);
        Class<?> A = legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess.class;
        // a 1.8 block that sets its bounds per position (setBlockBoundsBasedOnState) has world-dependent bounds like a 1.12 getBoundingBox override
        boolean byState = legacyconnector.v1_12_2.net.minecraft.block.Block.MCC_BOUNDS_BY_STATE.get(legacy.getClass());
        this.bounds = byState || overrides(legacy, "getBoundingBox", S, A, P);
        this.collisionBox = byState || legacyconnector.v1_12_2.net.minecraft.block.Block.MCC_COLLISION18.get(legacy.getClass()) || overrides(legacy, "getCollisionBoundingBox", S, A, P);
        this.fireSource = overrides(legacy, "isFireSource", W, P, legacyconnector.v1_12_2.net.minecraft.util.EnumFacing.class);
        this.harvestRule = overrides(legacy, "canHarvestBlock", A, P, EntityPlayer.class);
        Class<?> V = legacyconnector.v1_12_2.net.minecraft.util.math.Vec3d.class;
        this.tracedBoxes = collisionList && !bounds && overrides(legacy, "collisionRayTrace", S, W, P, V, V);
        this.rayTraced = !tracedBoxes && overrides(legacy, "collisionRayTrace", S, W, P, V, V);
        this.replaceable = overrides(legacy, "isReplaceable", A, P);
        this.lightValue = positionalLight(legacy);
        // (a 1.8 block states its render type as a number: also without a tile entity base class, -1 or -2 is a block no model draws)
        this.renderType = overrides(legacy, "getRenderType", S) || overrides(legacy, "getRenderType") && Block.MCC_RENDER18.get(legacy.getClass());
        this.lightOpacity = overrides(legacy, "getLightOpacity", S, A, P);
        this.slipperiness = overrides(legacy, "getSlipperiness", S, A, P, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class);
        this.dropWithChance = overrides(legacy, "dropBlockAsItemWithChance", W, P, S, float.class, int.class);
        this.dropsList = overrides(legacy, "getDrops", legacyconnector.v1_12_2.net.minecraft.util.NonNullList.class, A, P, S, int.class)
                || overrides(legacy, "getDrops", A, P, S, int.class);
        this.pickBlock = overrides(legacy, "getPickBlock", S, legacyconnector.v1_12_2.net.minecraft.util.math.RayTraceResult.class, W, P, EntityPlayer.class);
        this.powerSource = overrides(legacy, "canProvidePower", S);
        this.expDrop = overrides(legacy, "getExpDrop", S, A, P, int.class);
        this.weakPower = overrides(legacy, "getWeakPower", S, A, P, EnumFacing.class);
        this.strongPower = overrides(legacy, "getStrongPower", S, A, P, EnumFacing.class);
        this.explosionResistance = overrides(legacy, "getExplosionResistance", W, P, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class,
                legacyconnector.v1_12_2.net.minecraft.world.Explosion.class);
        Class<?> E = legacyconnector.v1_12_2.net.minecraft.entity.Entity.class;
        this.flammability = overrides(legacy, "getFlammability", A, P, EnumFacing.class);
        this.fireSpread = overrides(legacy, "getFireSpreadSpeed", A, P, EnumFacing.class);
        this.flammable = overrides(legacy, "isFlammable", A, P, EnumFacing.class);
        this.sustainsPlants = overrides(legacy, "canSustainPlant", S, A, P, EnumFacing.class, legacyconnector.v1_12_2.net.minecraftforge.common.IPlantable.class);
        this.customExplosion = overrides(legacy, "onBlockExploded", W, P, legacyconnector.v1_12_2.net.minecraft.world.Explosion.class);
        this.redstoneConnect = overrides(legacy, "canConnectRedstone", S, A, P, EnumFacing.class);
        this.weakPowerCheck = overrides(legacy, "shouldCheckWeakPower", S, A, P, EnumFacing.class);
        this.explosionDrops = overrides(legacy, "canDropFromExplosion", legacyconnector.v1_12_2.net.minecraft.world.Explosion.class);
        this.validRotations = overrides(legacy, "getValidRotations", W, P);
        this.localizedName = overrides(legacy, "getLocalizedName");
        this.turnsState = overrides(legacy, "withRotation", IBlockState.class, legacyconnector.v1_12_2.net.minecraft.util.Rotation.class);
        this.mirrorsState = overrides(legacy, "withMirror", IBlockState.class, legacyconnector.v1_12_2.net.minecraft.util.Mirror.class);
        this.landingEffects = overrides(legacy, "addLandingEffects", S, legacyconnector.v1_12_2.net.minecraft.world.WorldServer.class, P, S, EntityLivingBase.class, int.class);
        this.runningEffects = overrides(legacy, "addRunningEffects", S, W, P, legacyconnector.v1_12_2.net.minecraft.entity.Entity.class);
        this.neighborChange = overrides(legacy, "onNeighborChange", A, P, P);
        this.weakChanges = overrides(legacy, "getWeakChanges", A, P);
        this.beaconColor = overrides(legacy, "getBeaconColorMultiplier", S, W, P, P);
        this.selectedBox = overrides(legacy, "getSelectedBoundingBox", S, W, P);
        this.beaconBase = overrides(legacy, "isBeaconBase", legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess.class, P, P);
        this.rainFill = overrides(legacy, "fillWithRain", W, P);
        this.enchantBonus = overrides(legacy, "getEnchantPowerBonus", W, P);
        this.entityDestroy = overrides(legacy, "canEntityDestroy", S, A, P, E);
        this.pathNode = overrides(legacy, "getAiPathNodeType", S, A, P) || overrides(legacy, "getAiPathNodeType", S, A, P, legacyconnector.v1_12_2.net.minecraft.entity.EntityLiving.class)
                || legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockDoor || legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockFenceGate;
        if (!initial) return;
        host.mcc$registerDefaultState(host.mcc$synced(block.getStateDefinition().any().setValue(META, 0)));
        synchronized (BY_LEGACY) {
            BY_LEGACY.computeIfAbsent(legacy, k -> new java.util.ArrayList<>(1)).add(host);
        }
    }

    // ------------------------------------------------------------------ registry overrides

    /** The hosts running each legacy block (a base block and its siblings): a registry override rebinds them all at once. */
    private static final java.util.Map<Block, java.util.List<Legacy1122Block>> BY_LEGACY = new java.util.IdentityHashMap<>();

    /**
     * A registry override (1.12's ForgeRegistry: a later registration under a taken name replaces the entry) put {@code replacement} where
     * {@code original} was: every host running the original publishes a core of the replacement (its overrides read again from its class).
     * The modern blocks, their states and ids stay as they are. Answers the hosts, empty when no host runs the original.
     */
    public static java.util.List<Legacy1122Block> rebindAll(Block original, Block replacement) {
        java.util.List<Legacy1122Block> hosts;
        synchronized (BY_LEGACY) {
            if (original == replacement) return java.util.List.of();
            hosts = BY_LEGACY.remove(original);
            if (hosts == null) return java.util.List.of();
            BY_LEGACY.computeIfAbsent(replacement, k -> new java.util.ArrayList<>(hosts.size())).addAll(hosts);
        }
        for (Legacy1122Block host : hosts) host.mcc$setCore(new Legacy1122BlockCore(host, replacement, false));
        return hosts;
    }

    /** The hosts running {@code legacy}; empty for a block no host runs. */
    public static java.util.List<Legacy1122Block> hostsOf(Block legacy) {
        synchronized (BY_LEGACY) {
            var hosts = BY_LEGACY.get(legacy);
            return hosts == null ? java.util.List.of() : new java.util.ArrayList<>(hosts);
        }
    }

    /**
     * After {@link #rebindAll}: writes what the replacement's constructor set (sound, hardness, resistance, slipperiness, light) into the modern
     * blocks and their states, and once the registries are frozen builds the states' caches again from the replacement's answers.
     */
    public static void refreshSwapped(java.util.List<Legacy1122Block> hosts) {
        boolean cachesBuilt = ((net.minecraft.core.MappedRegistry<?>) net.minecraft.core.registries.BuiltInRegistries.BLOCK).frozen;
        for (Legacy1122Block host : hosts) {
            Legacy1122BlockCore core = host.mcc$core();
            try {
                core.refreshProperties();
                if (cachesBuilt) dev.modding.legacyconnector.util.StateCaches.rebuild(core.block);
            } catch (RuntimeException | LinkageError e) {
                org.slf4j.LoggerFactory.getLogger("LegacyConnector/Blocks").warn("Registry override of {}: its properties could not be read",
                        core.legacy.getClass().getName(), e);
            }
        }
    }

    private static BlockBehaviour.Properties blockProperties(BlockBehaviour b) {
        return dev.modding.legacyconnector.core.util.ModernBlockAccess.properties(b);
    }

    /** The properties the registration read from the legacy block (BlockBridge1122.register), read again from the one now behind the host. */
    private void refreshProperties() {
        var properties = blockProperties(block);
        var legacySound = legacy.getSoundType();
        if (legacySound != null) {
            var sound = legacySound.mcc$toModern();
            block.soundType = sound;
            properties.soundType = sound;
        }
        float hardness = legacy.mcc$hardness();
        float destroy = hardness < 0 ? -1.0F : hardness;
        // 1.12 kept three times the setResistance value and divided by five when an explosion asked (as at registration)
        float resistance = hardness < 0 ? 3600000.0F : legacy.mcc$resistance() / 5.0F;
        block.explosionResistance = resistance;
        properties.explosionResistance = resistance;
        block.friction = legacy.slipperiness;
        properties.friction = legacy.slipperiness;
        properties.destroyTime = destroy;
        int light = Math.min(15, Math.max(0, legacy.mcc$light()));
        properties.lightEmission = s -> light;
        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            state.destroySpeed = destroy;
            state.lightEmission = light;
        }
    }

    /**
     * Whether the block's or item's class declares the method below the base class: the mod's own classes and the shim's vanilla
     * subclasses (BlockFalling, BlockRotatedPillar, ...) count; Block, Item and ItemBlock themselves do not (their defaults are what
     * the modern game already does); synthesized vanilla classes only pass calls up, so they are looked through.
     */
    public static boolean overrides(Object obj, String name, Class<?>... params) {
        return LegacyOverrideLookup1122.overrides(obj.getClass(), name, params);
    }

    private static final java.util.Map<Class<?>, Boolean> OWN_RAYS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether the block's class answers {@code collisionRayTrace} itself (the hit then carries what the mod's ray tracer found: sub-hit indices, cuboids). */
    public static boolean mcc$tracesOwnRays(Block block) {
        if (block == null) return false;
        return OWN_RAYS.computeIfAbsent(block.getClass(), c -> overrides(block, "collisionRayTrace", IBlockState.class, World.class,
                legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.class, legacyconnector.v1_12_2.net.minecraft.util.math.Vec3d.class,
                legacyconnector.v1_12_2.net.minecraft.util.math.Vec3d.class));
    }

    private static final java.util.Map<Class<?>, Boolean> OWN_LEAVES_ANSWER = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether a tree may grow into the hosted block at {@code pos}, when its class overrides {@code canBeReplacedByLeaves}; null: the modern tags decide. */
    public static Boolean mcc$leavesReplaceable(net.minecraft.world.level.LevelSimulatedReader reader, BlockPos pos) {
        if (!(reader instanceof net.minecraft.world.level.BlockGetter level)) return null;
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof Legacy1122Block host)) return null;
        Block block = host.legacy();
        if (block == null || !OWN_LEAVES_ANSWER.computeIfAbsent(block.getClass(), c -> overrides(block, "canBeReplacedByLeaves", IBlockState.class,
                legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess.class, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.class))) return null;
        try {
            return block.canBeReplacedByLeaves(state(state), WorldBridge1122.access(level), legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.mcc$of(pos));
        } catch (RuntimeException | LinkageError e) {
            return null; // asked for every leaf of every tree: no log line, the tags decide
        }
    }

    /** The states of every host: the metadata (a rail host adds its shape). Runs inside the Block constructor, before the core exists. */
    static void defineStates(StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        builder.add(META);
    }

    public Block legacy() {
        return legacy;
    }

    /** The modern state of a metadata value (with what the host keeps beside it in line: a rail's shape). */
    public BlockState stateForMeta(int meta) {
        return host.mcc$synced(block.defaultBlockState().setValue(META, meta & 15));
    }

    @HostOverride
    public String getDescriptionId() {
        String key = legacy.getUnlocalizedName() + ".name";
        if (!aliased) {
            aliased = true;
            // 1.12 named a block in the world through its item stack (the item's key: an ItemBlock that adds the mod's namespace); a key no lang
            // file has falls back to that, the way the stack of the block is named
            dev.modding.legacyconnector.v1_7_10.bridge.LegacyLang.alias(key, () -> nameCandidates(key));
            // a block nothing names (no lang key, no item: a technical block) shows a readable name, never the raw key
            dev.modding.legacyconnector.v1_7_10.bridge.LegacyLang.fallbackText(key,
                    dev.modding.legacyconnector.v1_7_10.bridge.LegacyLang.readable(legacy.getUnlocalizedName()));
        }
        return key;
    }

    /**
     * The keys a 1.12 block with no text under its own key is named by, as 1.12's tools named it: its item's key (an ItemBlock that adds the
     * mod's namespace), its key with the registry namespace added (the same convention, for a block without an item: a double slab), its
     * pick item's key.
     */
    private java.util.List<String> nameCandidates(String key) {
        java.util.List<String> keys = new java.util.ArrayList<>(3);
        var item = block.asItem();
        if (item != null && item != net.minecraft.world.item.Items.AIR) keys.add(item.getDescriptionId(new net.minecraft.world.item.ItemStack(item)));
        String ns = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).getNamespace();
        int dot = key.indexOf('.');
        if (dot > 0 && key.indexOf(':') < 0) {
            keys.add(key.substring(0, dot + 1) + ns + ":" + key.substring(dot + 1));
            keys.add(key.substring(0, dot + 1) + legacyNamespace() + ":" + key.substring(dot + 1));
        }
        try {
            var pick = legacy.getItem(null, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.ORIGIN, legacy.getDefaultState());
            var modern = pick == null || pick.isEmpty() ? null : dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.toModern(pick);
            if (modern != null && !modern.isEmpty() && modern.getItem() != item) keys.add(modern.getDescriptionId());
        } catch (RuntimeException | LinkageError e) {
            // a pick item that needs the world: not a candidate
        }
        return keys;
    }

    /** The block's legacy registry namespace (the mod id as the mod wrote it; the modern id may be lower-cased or renamed). */
    private String legacyNamespace() {
        try {
            var rn = legacy.getRegistryName();
            return rn == null ? "" : rn.getNamespace();
        } catch (RuntimeException | LinkageError e) {
            return "";
        }
    }

    private volatile boolean aliased;

    /**
     * The block's name as the game shows it (look-at overlays, the stats screen, commands). A block that overrides 1.12's
     * getLocalizedName (a name built from its own state or data) shows that; the rest keep the translated description id.
     */
    @HostOverride
    public net.minecraft.network.chat.MutableComponent getName() {
        if (localizedName) {
            try {
                String name = legacy.getLocalizedName();
                if (name != null) return net.minecraft.network.chat.Component.literal(name);
            } catch (RuntimeException | LinkageError e) {
                failure("getLocalizedName", e);
            }
        }
        return host.mcc$super$getName();
    }

    /** Forge's {@code addLandingEffects}: the block's own particles where an entity lands; true replaces the vanilla dust. */
    @HostOverride
    public boolean addLandingEffects(BlockState state, ServerLevel level, BlockPos pos, BlockState entityState, LivingEntity entity, int particles) {
        if (landingEffects) {
            try {
                if (world(level) instanceof legacyconnector.v1_12_2.net.minecraft.world.WorldServer ws
                        && legacy.addLandingEffects(state(state, level, pos), ws, pos(pos), state(entityState),
                                entity(entity) instanceof EntityLivingBase l ? l : null, particles)) return true;
            } catch (RuntimeException | LinkageError e) {
                failure("addLandingEffects", e);
            }
        }
        return host.mcc$super$addLandingEffects(state, level, pos, entityState, entity, particles);
    }

    /** Forge's {@code addRunningEffects}: the block's own particles under a running entity; true replaces the vanilla ones. */
    @HostOverride
    public boolean addRunningEffects(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (runningEffects) {
            try {
                if (legacy.addRunningEffects(state(state, level, pos), world(level), pos(pos), entity(entity))) return true;
            } catch (RuntimeException | LinkageError e) {
                failure("addRunningEffects", e);
            }
        }
        return host.mcc$super$addRunningEffects(state, level, pos, entity);
    }

    /** Forge's {@code onNeighborChange}: a neighbour's tile entity changed (comparator output, inventories next to the block). */
    @HostOverride
    public void onNeighborChange(BlockState state, LevelReader level, BlockPos pos, BlockPos neighbor) {
        if (neighborChange) {
            try {
                legacy.onNeighborChange(WorldBridge1122.access(level), pos(pos), pos(neighbor));
                return;
            } catch (RuntimeException | LinkageError e) {
                failure("onNeighborChange", e);
            }
        }
        host.mcc$super$onNeighborChange(state, level, pos, neighbor);
    }

    /** Forge's {@code getWeakChanges}: whether the block hears {@link #onNeighborChange} through a solid block next to it. */
    @HostOverride
    public boolean getWeakChanges(BlockState state, LevelReader level, BlockPos pos) {
        if (weakChanges) {
            try {
                return legacy.getWeakChanges(WorldBridge1122.access(level), pos(pos));
            } catch (RuntimeException | LinkageError e) {
                failure("getWeakChanges", e);
            }
        }
        return host.mcc$super$getWeakChanges(state, level, pos);
    }

    /** Forge's {@code getBeaconColorMultiplier}: the colour a beacon beam takes through the block (1.12: RGB floats, 1.21: an ARGB int). */
    @HostOverride
    public float[] getBeaconColorMultiplier(BlockState state, LevelReader level, BlockPos pos, BlockPos beaconPos) {
        if (beaconColor && level instanceof Level l) {
            try {
                float[] rgb = legacy.getBeaconColorMultiplier(state(state, l, pos), world(l), pos(pos), pos(beaconPos));
                if (rgb != null && rgb.length >= 3) return rgb;
            } catch (RuntimeException | LinkageError e) {
                failure("getBeaconColorMultiplier", e);
            }
        }
        return host.mcc$super$getBeaconColorMultiplier(state, level, pos, beaconPos);
    }

    /**
     * The mod's {@code getSelectedBoundingBox} (world coordinates), when it has one: 1.12 drew the outline of the block under the cursor from
     * it, while clicks used the block's own bounds. Null when the mod keeps the default (the modern outline shape is already that).
     */
    public net.minecraft.world.phys.AABB mcc$selectedBox(BlockState state, Level level, BlockPos pos) {
        if (!selectedBox || level == null) return null;
        try {
            var box = legacy.getSelectedBoundingBox(state(state, level, pos), world(level), pos(pos));
            return box == null ? null : new net.minecraft.world.phys.AABB(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        } catch (RuntimeException | LinkageError e) {
            failure("getSelectedBoundingBox", e);
            return null;
        }
    }

    /**
     * Forge's {@code isBeaconBase(world, pos, beacon)} at the block's real place, for the beacon's base scan; null when the block does not
     * override it (the beacon then asks the beacon base tag, as for any block).
     */
    public Boolean mcc$beaconBase(Level level, BlockPos pos, BlockPos beacon) {
        if (!beaconBase || level == null) return null;
        try {
            return legacy.isBeaconBase(world(level), pos(pos), pos(beacon));
        } catch (RuntimeException | LinkageError e) {
            failure("isBeaconBase", e);
            return null;
        }
    }

    /** 1.12's beam colour (red, green, blue from 0 to 1) as the opaque ARGB colour 1.21 mixes. */
    public static int mcc$argb(float[] rgb) {
        int r = Math.round(Math.max(0F, Math.min(1F, rgb[0])) * 255F);
        int g = Math.round(Math.max(0F, Math.min(1F, rgb[1])) * 255F);
        int b = Math.round(Math.max(0F, Math.min(1F, rgb[2])) * 255F);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    // ------------------------------------------------------------------ helpers

    private static World world(Level level) {
        return WorldBridge1122.wrap(level);
    }

    private static legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos(BlockPos pos) {
        return legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.mcc$of(pos);
    }

    private static IBlockState state(BlockState state) {
        return StatesBridge1122.toLegacy(state);
    }

    private Boolean tileHeldProperties;
    private static final ThreadLocal<boolean[]> IN_ACTUAL = ThreadLocal.withInitial(() -> new boolean[1]);

    /**
     * Whether a state property outside the metadata is kept by the block's tile entity: the block has a tile entity, answers getActualState (which
     * reads the property back from it) and has a property that changes nothing in getMetaFromState (Colored Redstone's colour). 1.12 stored such a
     * property in the chunk's state; here only the metadata is stored.
     */
    private boolean tileHeldProperties() {
        Boolean known = tileHeldProperties;
        if (known != null) return known;
        boolean result = false;
        try {
            var base = legacy.getDefaultState();
            if (legacy.hasTileEntity(base) && overrides(legacy, "getActualState", IBlockState.class, legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess.class, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.class)) {
                int meta = legacy.getMetaFromState(base);
                for (var property : legacy.getBlockState().getProperties()) {
                    boolean any = false;
                    for (Object value : property.getAllowedValues()) {
                        @SuppressWarnings({"unchecked", "rawtypes"})
                        IBlockState changed = base.withProperty((legacyconnector.v1_12_2.net.minecraft.block.properties.IProperty) property, (Comparable) value);
                        if (legacy.getMetaFromState(changed) != meta) {
                            any = true;
                            break;
                        }
                    }
                    if (!any && property.getAllowedValues().size() > 1) {
                        result = true;
                        break;
                    }
                }
            }
        } catch (RuntimeException | LinkageError e) {
            result = false;
        }
        tileHeldProperties = result;
        return result;
    }

    /**
     * The legacy state handed to a world callback. For a block whose tile entity holds a state property (see {@link #tileHeldProperties}) it carries
     * that property: a repeater of Colored Redstone swapping to its powered block builds the new state from the one it is given, and a state
     * without the colour made a red repeater (the tile entity of the new block was created with the default colour).
     */
    private IBlockState state(BlockState state, Level level, BlockPos pos) {
        IBlockState legacyState = state(state);
        if (legacyState == null || level == null || !tileHeldProperties() || IN_ACTUAL.get()[0]) return legacyState;
        IN_ACTUAL.get()[0] = true;
        try {
            IBlockState actual = legacy.getActualState(legacyState, WorldBridge1122.access(level), pos(pos));
            return actual != null ? actual : legacyState;
        } catch (RuntimeException | LinkageError e) {
            return legacyState;
        } finally {
            IN_ACTUAL.get()[0] = false;
        }
    }

    private static EntityPlayer player(Player p) {
        return p != null && EntityBridge1122.wrap(p) instanceof EntityPlayer e ? e : null;
    }

    private static legacyconnector.v1_12_2.net.minecraft.entity.Entity entity(Entity e) {
        return EntityBridge1122.wrap(e);
    }

    /** Legacy code throwing in a world callback must not crash the server: logged a few times per block, then the call is skipped. */
    private void failure(String callback, Throwable e) {
        if (failures++ < 3) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/Blocks").error("{} of {} threw; the call is skipped{}", callback, legacy.getClass().getName(),
                    failures == 3 ? " (further failures of this block are not logged)" : "", e);
        }
    }

    // ------------------------------------------------------------------ interaction

    @HostOverride
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
            InteractionHand hand, BlockHitResult hit) {
        if (!activated) return host.mcc$super$use(state, level, pos, player, hand, hit);
        EntityPlayer p = player(player);
        if (p == null) return InteractionResult.PASS;
        Vec3 h = hit.getLocation();
        boolean done;
        AutoCloseable aim = dev.modding.legacyconnector.core.ClickAim.begin(player, h);
        try {
            done = legacy.onBlockActivated(world(level), pos(pos), state(state, level, pos), p, hand == InteractionHand.OFF_HAND ? EnumHand.OFF_HAND : EnumHand.MAIN_HAND,
                    EnumFacing.mcc$of(hit.getDirection()), (float) (h.x - pos.getX()), (float) (h.y - pos.getY()), (float) (h.z - pos.getZ()));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("use", legacy, e, null);
            failure("onBlockActivated", e);
            done = false;
        } finally {
            dev.modding.legacyconnector.core.ClickAim.end(aim);
            Stacks1122.flushViews();
        }
        return done ? InteractionResult.sidedSuccess(level.isClientSide) : InteractionResult.PASS;
    }

    @HostOverride
    protected void attack(BlockState state, Level level, BlockPos pos, Player player) {
        if (!clicked) return;
        try {
            legacy.onBlockClicked(world(level), pos(pos), player(player));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("attack", legacy, e, null);
            failure("onBlockClicked", e);
        } finally {
            Stacks1122.flushViews();
        }
    }

    // ------------------------------------------------------------------ lifecycle in the world

    @HostOverride
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moving) {
        host.mcc$super$onPlace(state, level, pos, oldState, moving);
        if (!added || oldState.is(block)) return;
        try {
            legacy.onBlockAdded(world(level), pos(pos), state(state));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("onPlace", legacy, e, null);
            failure("onBlockAdded", e);
        }
    }

    @HostOverride
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving) {
        // A tile entity block removed as "moving" is carried away whole (Create contraptions, Sable sub-levels copy its NBT); 1.12.2's
        // pistons never moved tile entities, so breakBlock meant destruction and would drop the inventory that also travels (a duplicate).
        boolean carried = moving && state.hasBlockEntity() && level.getBlockEntity(pos) instanceof Legacy1122BlockEntity;
        if (broken && !newState.is(block) && !carried) {
            try {
                legacy.breakBlock(world(level), pos(pos), state(state));
            } catch (RuntimeException | LinkageError e) {
                LegacyCall.failed("onRemove", legacy, e, null);
                failure("breakBlock", e);
            }
        }
        if (keepsTileEntity(state, level, pos, newState)) return;
        host.mcc$super$onRemove(state, level, pos, newState, moving);
    }

    /**
     * Forge's TileEntity.shouldRefresh: a tile entity that says so survives the change to another block and is hosted by it. Recreating it lost
     * what only the tile entity knew (the colour of a mod's repeater placed next to a power source, at its swap to the powered block).
     */
    private boolean keepsTileEntity(BlockState state, Level level, BlockPos pos, BlockState newState) {
        if (newState.is(block) || !state.hasBlockEntity() || !newState.hasBlockEntity()) return false;
        if (!(level.getBlockEntity(pos) instanceof Legacy1122BlockEntity host) || !host.getType().isValid(newState)) return false;
        var tile = host.mcc$legacyIfPresent();
        if (tile == null) return false;
        try {
            return !tile.shouldRefresh(world(level), pos(pos), state(state), state(newState));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("onRemove", legacy, e, null);
            failure("shouldRefresh", e);
            return false;
        }
    }

    @HostOverride
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, net.minecraft.world.level.block.Block neighborBlock, BlockPos from,
            boolean moving) {
        host.mcc$super$neighborChanged(state, level, pos, neighborBlock, from, moving);
        // what a legacy tile offers per side can depend on its neighbours: let cached capabilities (Create, pipes) re-ask
        if (!level.isClientSide && state.hasBlockEntity()) {
            var be = level.getBlockEntity(pos);
            if (be != null) be.invalidateCaps();
        }
        if (!neighbor) return;
        try {
            legacy.neighborChanged(state(state, level, pos), world(level), pos(pos), StatesBridge1122.legacyBlock(neighborBlock.defaultBlockState()), pos(from));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("neighborChanged", legacy, e, null);
            failure("neighborChanged", e);
        }
    }

    @HostOverride
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!updateTick) return;
        World w = world(level);
        try {
            legacy.updateTick(w, pos(pos), state(state, level, pos), w.rand);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("tick", legacy, e, null);
            failure("updateTick", e);
        }
    }

    @HostOverride
    protected boolean isRandomlyTicking(BlockState state) {
        return legacy.getTickRandomly() && randomTick;
    }

    @HostOverride
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        World w = world(level);
        try {
            legacy.randomTick(w, pos(pos), state(state, level, pos), w.rand);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("randomTick", legacy, e, null);
            failure("randomTick", e);
        }
    }

    @HostOverride
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!displayTick) return;
        try {
            legacy.randomDisplayTick(state(state), world(level), pos(pos), new Random(random.nextLong()));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("animateTick", legacy, e, null);
            failure("randomDisplayTick", e);
        }
    }

    @HostOverride
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, net.minecraft.world.item.ItemStack stack) {
        host.mcc$super$setPlacedBy(level, pos, state, placer, stack);
        if (!placedBy) return;
        try {
            var p = placer == null ? null : entity(placer);
            legacy.onBlockPlacedBy(world(level), pos(pos), state(state), p instanceof EntityLivingBase l ? l : null, Stacks1122.view(stack));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("setPlacedBy", legacy, e, null);
            failure("onBlockPlacedBy", e);
        } finally {
            Stacks1122.flushViews();
        }
    }

    @HostOverride
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (harvested && !removed) {
            try {
                legacy.onBlockHarvested(world(level), pos(pos), state(state), player(player));
            } catch (RuntimeException | LinkageError e) {
                LegacyCall.failed("playerWillDestroy", legacy, e, null);
                failure("onBlockHarvested", e);
            }
        }
        host.mcc$super$playerWillDestroy(level, pos, state, player);
    }

    @HostOverride
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, boolean willHarvest,
            net.minecraft.world.level.material.FluidState fluid) {
        if (!removed) return host.mcc$super$onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        // The mod's removedByPlayer calls onBlockHarvested itself, as Forge's did. Modern Forge's default
        // onDestroyedByPlayer first calls Block.playerWillDestroy, which sends the 2001 break event (sound and
        // particles); a mod that replaces removedByPlayer still needs that event.
        host.mcc$super$playerWillDestroy(level, pos, state, player);
        try {
            return legacy.removedByPlayer(state(state), world(level), pos(pos), player(player), willHarvest);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("onDestroyedByPlayer", legacy, e, null);
            failure("removedByPlayer", e);
            return host.mcc$super$onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        }
    }

    @HostOverride
    public void destroy(LevelAccessor level, BlockPos pos, BlockState state) {
        host.mcc$super$destroy(level, pos, state);
        if (!playerDestroy || !(level instanceof Level l)) return;
        try {
            legacy.onPlayerDestroy(world(l), pos(pos), state(state));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("destroy", legacy, e, null);
            failure("onPlayerDestroy", e);
        }
    }

    @HostOverride
    protected boolean triggerEvent(BlockState state, Level level, BlockPos pos, int id, int param) {
        boolean handled = host.mcc$super$triggerEvent(state, level, pos, id, param);
        if (!event) {
            // BlockContainer.eventReceived passed the event to the tile entity
            if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockContainer) {
                BlockEntity be = level.getBlockEntity(pos);
                return be != null && be.triggerEvent(id, param) || handled;
            }
            return handled;
        }
        try {
            return legacy.eventReceived(state(state), world(level), pos(pos), id, param) || handled;
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("triggerEvent", legacy, e, null);
            failure("eventReceived", e);
            return handled;
        }
    }

    // ------------------------------------------------------------------ entities

    @HostOverride
    protected void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (!collision) return;
        try {
            legacy.onEntityCollision(world(level), pos(pos), state(state), entity(entity));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("entityInside", legacy, e, null);
            failure("onEntityCollision", e);
        }
    }

    @HostOverride
    public void stepOn(Level level, BlockPos pos, BlockState state, Entity entity) {
        if (!walk) {
            host.mcc$super$stepOn(level, pos, state, entity);
            return;
        }
        try {
            legacy.onEntityWalk(world(level), pos(pos), entity(entity));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("stepOn", legacy, e, null);
            failure("onEntityWalk", e);
        }
    }

    @HostOverride
    public void fallOn(Level level, BlockState state, BlockPos pos, Entity entity, float distance) {
        if (!fallen) {
            host.mcc$super$fallOn(level, state, pos, entity, distance);
            return;
        }
        try {
            legacy.onFallenUpon(world(level), pos(pos), entity(entity), distance);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("fallOn", legacy, e, null);
            failure("onFallenUpon", e);
            host.mcc$super$fallOn(level, state, pos, entity, distance);
        }
    }

    /**
     * A block of the water material that is no fluid block (underwater plants, corals): 1.12 counted it as water (entities swam in it, it
     * stood in the sea it was placed in); here it holds a water source, as a waterlogged block does, so water is drawn around it, entities
     * swim in it, and breaking it leaves the water behind instead of a hole the neighbouring plants fall into.
     */
    @HostOverride
    protected net.minecraft.world.level.material.FluidState getFluidState(BlockState state) {
        return underwater ? net.minecraft.world.level.material.Fluids.WATER.getSource(false) : host.mcc$super$getFluidState(state);
    }

    /** Forge's per-state {@code getSoundType(state, world, pos, entity)} (blocks whose sounds depend on their variant). */
    @HostOverride
    public net.minecraft.world.level.block.SoundType getSoundType(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
        if (!soundType || !(level instanceof Level l)) return host.mcc$super$getSoundType(state, level, pos, entity);
        try {
            var legacySound = legacy.getSoundType(state(state), world(l), pos(pos), entity == null ? null : entity(entity));
            if (legacySound != null) return legacySound.mcc$toModern();
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getSoundType", legacy, e, null);
            failure("getSoundType", e);
        }
        return host.mcc$super$getSoundType(state, level, pos, entity);
    }

    /** {@code Block.onLanded}: what an entity's vertical motion becomes when it lands on the block (slime-like bouncing blocks). */
    @HostOverride
    public void updateEntityAfterFallOn(net.minecraft.world.level.BlockGetter getter, Entity entity) {
        if (!landed) {
            host.mcc$super$updateEntityAfterFallOn(getter, entity);
            return;
        }
        try {
            legacy.onLanded(world(entity.level()), entity(entity));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("updateEntityAfterFallOn", legacy, e, null);
            failure("onLanded", e);
            host.mcc$super$updateEntityAfterFallOn(getter, entity);
        }
    }

    // ------------------------------------------------------------------ vanilla base class rules: glass, ladders, bone meal

    /** BlockBreakable (glass, ice): the faces between two of the same block in the same state are not drawn. */
    @HostOverride
    protected boolean skipRendering(BlockState state, BlockState adjacent, net.minecraft.core.Direction direction) {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockBreakable b && b.mcc$hidesSimilarNeighbours() && adjacent.is(block)
                && adjacent.getValue(META).equals(state.getValue(META))) {
            return true;
        }
        if (sideRendered && !legacySideRendered(state, adjacent, direction)) return true;
        return host.mcc$super$skipRendering(state, adjacent, direction);
    }

    /**
     * The block's own {@code shouldSideBeRendered} for a face (translucent blocks that hide the faces between two of themselves: Candy World's
     * gummy blocks). The modern rule sees only the two states, so the legacy code is shown a view of just these two blocks; it can hide a face,
     * never draw one the modern occlusion culls.
     */
    private boolean legacySideRendered(BlockState state, BlockState adjacent, net.minecraft.core.Direction direction) {
        try {
            var getter = new TwoBlocks(state, adjacent, BlockPos.ZERO.relative(direction));
            return legacy.shouldSideBeRendered(state(state), dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122.access(getter), pos(BlockPos.ZERO),
                    EnumFacing.byIndex(direction.get3DDataValue()));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("shouldSideBeRendered", legacy, e, null);
            failure("shouldSideBeRendered", e);
            return true;
        }
    }

    /** A block view of one block at the origin and one neighbour; air everywhere else. */
    private record TwoBlocks(BlockState self, BlockState neighbour, BlockPos neighbourPos) implements net.minecraft.world.level.BlockGetter {
        @Override
        public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            if (pos.equals(BlockPos.ZERO)) return self;
            if (pos.equals(neighbourPos)) return neighbour;
            return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        }

        @Override
        public net.minecraft.world.level.material.FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }
    }

    @HostOverride
    public boolean isLadder(BlockState state, LevelReader level, BlockPos pos, LivingEntity entity) {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockLadder) return true;
        // Forge's Block.isLadder(state, world, pos, entity): mods override it on any block (ladders that are not BlockLadder)
        try {
            var living = entity == null ? null
                    : entity(entity) instanceof legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase l ? l : null;
            if (legacy.isLadder(state(state), WorldBridge1122.access(level), pos(pos), living)) return true;
        } catch (RuntimeException | LinkageError e) {
            failure("isLadder", e);
        }
        return host.mcc$super$isLadder(state, level, pos, entity);
    }

    /** IGrowable blocks (crops, saplings): bone meal asks and grows them through the legacy code. */
    @HostOverride
    public boolean isValidBonemealTarget(LevelReader level, BlockPos pos, BlockState state, boolean isClient) {
        if (!(legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.IGrowable g) || !(level instanceof Level l)) return false;
        try {
            return g.canGrow(world(l), pos(pos), state(state), isClient);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("isValidBonemealTarget", legacy, e, null);
            failure("canGrow", e);
            return false;
        }
    }

    @HostOverride
    public boolean isBonemealSuccess(Level level, RandomSource random, BlockPos pos, BlockState state) {
        if (!(legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.IGrowable g)) return false;
        try {
            World w = world(level);
            return g.canUseBonemeal(w, w.rand, pos(pos), state(state));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("isBonemealSuccess", legacy, e, null);
            failure("canUseBonemeal", e);
            return false;
        }
    }

    @HostOverride
    public void performBonemeal(ServerLevel level, RandomSource random, BlockPos pos, BlockState state) {
        if (!(legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.IGrowable g)) return;
        try {
            World w = world(level);
            g.grow(w, w.rand, pos(pos), state(state));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("performBonemeal", legacy, e, null);
            failure("grow", e);
        }
    }

    // ------------------------------------------------------------------ shape, pistons, breaking speed

    private final net.minecraft.world.phys.shapes.VoxelShape[] staticShapes = new net.minecraft.world.phys.shapes.VoxelShape[16];
    private final boolean[] staticKnown = new boolean[16];

    /** The legacy block's state-only bounds as a shape (null: none, keep the modern one). */
    private net.minecraft.world.phys.shapes.VoxelShape staticShape(BlockState state) {
        int m = state.getValue(META);
        if (staticKnown[m]) return staticShapes[m];
        net.minecraft.world.phys.shapes.VoxelShape shape = null;
        try {
            var b = legacy.mcc$staticBounds(state(state));
            if (b != null) {
                shape = b.minX <= 0 && b.minY <= 0 && b.minZ <= 0 && b.maxX >= 1 && b.maxY >= 1 && b.maxZ >= 1 ? net.minecraft.world.phys.shapes.Shapes.block()
                        : net.minecraft.world.phys.shapes.Shapes.box(Math.max(0, b.minX), Math.max(0, b.minY), Math.max(0, b.minZ), Math.min(1, b.maxX),
                                Math.min(1, b.maxY), Math.min(1, b.maxZ));
            }
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("staticShape", legacy, e, null);
            shape = null;
        }
        staticShapes[m] = shape;
        staticKnown[m] = true;
        return shape;
    }

    @HostOverride
    protected net.minecraft.world.phys.shapes.VoxelShape getShape(BlockState state, net.minecraft.world.level.BlockGetter getter, BlockPos pos,
            net.minecraft.world.phys.shapes.CollisionContext context) {
        Level level = levelOf(getter);
        if (tracedBoxes && level != null && !IN_LEGACY_SHAPE.get()[0] && level.getBlockState(pos).is(block)) {
            // the block is selected through its collision boxes (1.12 stairs: collisionRayTrace over each box), so they are its outline
            var b = collisionBoxes(state, level, pos, null);
            if (b != null && !b.isEmpty()) return b;
        }
        if (rayTraced && level != null && !IN_LEGACY_SHAPE.get()[0] && level.getBlockState(pos).is(block)) {
            var b = sampledShape(state, level, pos);
            if (b != null) return b;
        }
        if (bounds && !IN_LEGACY_SHAPE.get()[0]) {
            var b = legacyBox(state, getter, pos, false);
            if (b != null) return level == null ? b : targeted(b, level, pos, context);
        }
        var s = staticShape(state);
        return s != null ? s : host.mcc$super$getShape(state, getter, pos, context);
    }

    /**
     * A box larger than the block's cell (each block of a multi-block answers the whole one) for a player's look: the click names the cell the look meets
     * the box in, see {@link dev.modding.legacyconnector.core.WholeBox}.
     */
    private net.minecraft.world.phys.shapes.VoxelShape targeted(net.minecraft.world.phys.shapes.VoxelShape shape, Level level, BlockPos pos,
            net.minecraft.world.phys.shapes.CollisionContext context) {
        if (shape.isEmpty() || !(context instanceof net.minecraft.world.phys.shapes.EntityCollisionContext ec)
                || !(ec.getEntity() instanceof net.minecraft.world.entity.player.Player player)) return shape;
        var box = shape.bounds().move(pos);
        if (!dev.modding.legacyconnector.core.WholeBox.leaves(box, pos)) return shape;
        var eye = player.getEyePosition();
        var end = eye.add(player.getViewVector(1.0F).scale(player.getBlockReach() + 1.0));
        return dev.modding.legacyconnector.core.WholeBox.target(box, pos, dev.modding.legacyconnector.core.WorldPositions.toFrame(level, pos, eye),
                dev.modding.legacyconnector.core.WorldPositions.toFrame(level, pos, end), met -> {
                    var other = level.getBlockState(met);
                    if (!other.is(block)) return false;
                    var its = legacyBox(other, level, met, false);
                    return its != null && !its.isEmpty() && dev.modding.legacyconnector.core.WholeBox.same(its.bounds().move(met), box);
                });
    }

    /**
     * The level behind a shape query: the level itself, or the chunk entity movement asks (BlockCollisions passes the chunk as the getter: the
     * mod's collision boxes were never asked while walking, and the empty-world bounds, a full cube for stairs, were walked against).
     */
    private static Level levelOf(net.minecraft.world.level.BlockGetter getter) {
        if (getter instanceof Level level) return level;
        // a chunk or a mod's own view of a level (Sable's ship collision): the level it reads (see LevelViews)
        return dev.modding.legacyconnector.core.LevelViews.of(getter) instanceof Level level ? level : null;
    }

    private static final int SAMPLES = 16;
    /** Sampled shapes by position for the client and the server world (a few ticks old at most: attachments change rarely, the outline is asked every frame). */
    private final java.util.concurrent.ConcurrentHashMap<Long, Sampled> sampledClient = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<Long, Sampled> sampledServer = new java.util.concurrent.ConcurrentHashMap<>();

    // Blocks are registry singletons shared by every level. Identical position/state/tick values in two
    // dimensions need not have the same tile-dependent ray shape. A weak reference avoids retaining a closed world.
    private record Sampled(java.lang.ref.WeakReference<Level> level, long tick, BlockState state, net.minecraft.world.phys.shapes.VoxelShape shape) {}

    /** Whether a line's hits lie wholly in the next cell (the sampling rays start a quarter block outside): when the same block stands there, a part of a multiblock's box that cell answers for. */
    static boolean besideCell(double lo, double hi) {
        return hi <= 0.0005 && lo < -0.0005 || lo >= 0.9995 && hi > 1.0005;
    }

    /**
     * The shape a block that is selected by its own collisionRayTrace has: rays along the three axes from both sides, a 16 x 16 grid each, give the
     * voxels it hits between the entry and the exit of each line. The shape is kept for ten ticks. Null when the block never answers.
     */
    private net.minecraft.world.phys.shapes.VoxelShape sampledShape(BlockState state, Level level, BlockPos pos) {
        var cache = level.isClientSide ? sampledClient : sampledServer;
        long now = level.getGameTime();
        Long key = pos.asLong();
        Sampled old = cache.get(key);
        if (old != null && old.level.get() == level && old.state == state && now - old.tick < 10 && now >= old.tick) return old.shape;
        boolean[] guard = IN_LEGACY_SHAPE.get();
        guard[0] = true;
        net.minecraft.world.phys.shapes.VoxelShape shape = null;
        try {
            int n = SAMPLES;
            boolean[][][] grid = new boolean[n][n][n];
            boolean any = false, beside = false;
            var w = world(level);
            var lp = pos(pos);
            var ls = state(state);
            for (int axis = 0; axis < 3; axis++) {
                int a1 = (axis + 1) % 3, a2 = (axis + 2) % 3;
                for (int u = 0; u < n; u++) {
                    for (int v = 0; v < n; v++) {
                        double[] hit = new double[2];
                        boolean[] got = new boolean[2];
                        for (int dir = 0; dir < 2; dir++) {
                            double[] s0 = new double[3], e0 = new double[3];
                            s0[a1] = e0[a1] = (u + 0.5) / n;
                            s0[a2] = e0[a2] = (v + 0.5) / n;
                            s0[axis] = dir == 0 ? -0.25 : 1.25;
                            e0[axis] = dir == 0 ? 1.25 : -0.25;
                            var r = legacy.collisionRayTrace(ls, w, lp,
                                    new legacyconnector.v1_12_2.net.minecraft.util.math.Vec3d(pos.getX() + s0[0], pos.getY() + s0[1], pos.getZ() + s0[2]),
                                    new legacyconnector.v1_12_2.net.minecraft.util.math.Vec3d(pos.getX() + e0[0], pos.getY() + e0[1], pos.getZ() + e0[2]));
                            if (r == null || r.hitVec == null) continue;
                            double[] h = {r.hitVec.x - pos.getX(), r.hitVec.y - pos.getY(), r.hitVec.z - pos.getZ()};
                            hit[dir] = h[axis];
                            got[dir] = true;
                        }
                        if (!got[0] && !got[1]) continue;
                        // the line from the entry to the exit; one hit alone marks the voxel it is in
                        double lo = got[0] ? hit[0] : hit[1], hi = got[1] ? hit[1] : hit[0];
                        if (hi < lo) {
                            double t = lo;
                            lo = hi;
                            hi = t;
                        }
                        if (besideCell(lo, hi) && level.getBlockState(pos.relative(net.minecraft.core.Direction.Axis.VALUES[axis], lo < 0 ? -1 : 1)).is(block)) {
                            beside = true;
                            continue;
                        }
                        int i0 = Math.max(0, Math.min(n - 1, (int) Math.floor((lo + 0.0005) * n))), i1 = Math.max(0, Math.min(n - 1, (int) Math.floor((hi - 0.0005) * n)));
                        if (i1 < i0) i1 = i0;
                        for (int i = i0; i <= i1; i++) {
                            int[] c = new int[3];
                            c[axis] = i;
                            c[a1] = u;
                            c[a2] = v;
                            grid[c[0]][c[1]][c[2]] = true;
                            any = true;
                        }
                    }
                }
            }
            if (any) {
                List<net.minecraft.world.phys.shapes.VoxelShape> boxes = new ArrayList<>();
                double d = 1.0D / n;
                for (int y = 0; y < n; y++) {
                    for (int z = 0; z < n; z++) {
                        int x = 0;
                        while (x < n) {
                            if (!grid[x][y][z]) {
                                x++;
                                continue;
                            }
                            int start = x;
                            while (x < n && grid[x][y][z]) x++;
                            boxes.add(net.minecraft.world.phys.shapes.Shapes.box(start * d, y * d, z * d, x * d, (y + 1) * d, (z + 1) * d));
                        }
                    }
                }
                shape = net.minecraft.world.phys.shapes.Shapes.empty();
                shape = net.minecraft.world.phys.shapes.Shapes.or(shape, boxes.toArray(new net.minecraft.world.phys.shapes.VoxelShape[0])).optimize();
            } else if (beside) {
                shape = net.minecraft.world.phys.shapes.Shapes.empty(); // answered, but only next door
            }
        } catch (RuntimeException | LinkageError e) {
            failure("collisionRayTrace", e);
            shape = null;
        } finally {
            guard[0] = false;
        }
        if (cache.size() > 512) cache.clear();
        if (shape != null) cache.put(key, new Sampled(new java.lang.ref.WeakReference<>(level), now, state, shape));
        return shape;
    }

    /** A legacy block-relative box (getBoundingBox or getCollisionBoundingBox at the position) as a shape; null when it cannot be had. */
    private net.minecraft.world.phys.shapes.VoxelShape legacyBox(BlockState state, net.minecraft.world.level.BlockGetter getter, BlockPos pos, boolean collision) {
        boolean[] guard = IN_LEGACY_SHAPE.get();
        guard[0] = true;
        try {
            var access = WorldBridge1122.access(getter);
            var ls = state(state);
            var b = collision ? legacy.getCollisionBoundingBox(ls, access, pos(pos)) : legacy.getBoundingBox(ls, access, pos(pos));
            if (b == null) return net.minecraft.world.phys.shapes.Shapes.empty();
            if (b.minX <= 0 && b.minY <= 0 && b.minZ <= 0 && b.maxX >= 1 && b.maxY >= 1 && b.maxZ >= 1 && b.maxX <= 1 && b.maxY <= 1 && b.maxZ <= 1) {
                return net.minecraft.world.phys.shapes.Shapes.block();
            }
            return net.minecraft.world.phys.shapes.Shapes.create(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("legacyBox", legacy, e, null);
            failure(collision ? "getCollisionBoundingBox" : "getBoundingBox", e);
            return null;
        } finally {
            guard[0] = false;
        }
    }

    /** Several collision boxes (machines, pipes, frames): what the mod's addCollisionBoxToList adds for a mask around the block. */
    @HostOverride
    protected net.minecraft.world.phys.shapes.VoxelShape getCollisionShape(BlockState state, net.minecraft.world.level.BlockGetter getter, BlockPos pos,
            net.minecraft.world.phys.shapes.CollisionContext context) {
        if (collisionBox && !collisionList && !IN_LEGACY_SHAPE.get()[0]) {
            var b = legacyBox(state, getter, pos, true);
            if (b != null) return b;
        }
        Level level = levelOf(getter);
        if (!collisionList || level == null || IN_LEGACY_SHAPE.get()[0]) return host.mcc$super$getCollisionShape(state, getter, pos, context);
        if (!level.getBlockState(pos).is(block)) {
            // a candidate state asked about before it is in the world (BlockItem.canPlace): 1.12 asked getCollisionBoundingBox then, never
            // addCollisionBoxToList, and the mod's tile entity does not exist yet (RFTools' shield blocks read it there)
            if (collisionBox) {
                var b = legacyBox(state, getter, pos, true);
                if (b != null) return b;
            }
            return host.mcc$super$getCollisionShape(state, getter, pos, context);
        }
        var entity = context instanceof net.minecraft.world.phys.shapes.EntityCollisionContext ec && ec.getEntity() != null ? entity(ec.getEntity()) : null;
        var shape = collisionBoxes(state, level, pos, entity);
        return shape != null ? shape : host.mcc$super$getCollisionShape(state, getter, pos, context);
    }

    /**
     * What the mod's addCollisionBoxToList adds for a mask around the block, as one shape (null when it failed). The state given is the
     * stored one, so the call says it is not the actual state, as 1.12's World.getCollisionBoxes did (stairs and fences work out their
     * shape and connections from it).
     */
    private net.minecraft.world.phys.shapes.VoxelShape collisionBoxes(BlockState state, Level level, BlockPos pos,
            legacyconnector.v1_12_2.net.minecraft.entity.Entity entity) {
        List<legacyconnector.v1_12_2.net.minecraft.util.math.AxisAlignedBB> boxes = new ArrayList<>();
        var mask = new legacyconnector.v1_12_2.net.minecraft.util.math.AxisAlignedBB(pos.getX() - 1, pos.getY() - 1, pos.getZ() - 1, pos.getX() + 2,
                pos.getY() + 2, pos.getZ() + 2);
        boolean[] guard = IN_LEGACY_SHAPE.get();
        guard[0] = true;
        try {
            legacy.addCollisionBoxToList(state(state), world(level), pos(pos), mask, boxes, entity, false);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("collisionBoxes", legacy, e, null);
            failure("addCollisionBoxToList", e);
            return null;
        } finally {
            guard[0] = false;
        }
        var shape = net.minecraft.world.phys.shapes.Shapes.empty();
        for (var b : boxes) {
            if (b == null) continue;
            shape = net.minecraft.world.phys.shapes.Shapes.or(shape, net.minecraft.world.phys.shapes.Shapes.create(b.minX - pos.getX(), b.minY - pos.getY(),
                    b.minZ - pos.getZ(), b.maxX - pos.getX(), b.maxY - pos.getY(), b.maxZ - pos.getZ()));
        }
        return shape;
    }

    @HostOverride
    public net.minecraft.world.level.material.PushReaction getPistonPushReaction(BlockState state) {
        if (!pushReaction) return host.mcc$super$getPistonPushReaction(state);
        try {
            var r = legacy.getPushReaction(state(state));
            return r == null ? host.mcc$super$getPistonPushReaction(state) : r.mcc$modern();
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getPistonPushReaction", legacy, e, null);
            return host.mcc$super$getPistonPushReaction(state);
        }
    }

    @HostOverride
    protected float getDestroyProgress(BlockState state, Player player, net.minecraft.world.level.BlockGetter getter, BlockPos pos) {
        boolean[] guard = IN_LEGACY_HARDNESS.get();
        if (relativeHardness && getter instanceof Level level && !guard[0]) {
            guard[0] = true;
            try {
                return legacy.getPlayerRelativeBlockHardness(state(state), player(player), world(level), pos(pos));
            } catch (RuntimeException | LinkageError e) {
                LegacyCall.failed("getDestroyProgress", legacy, e, null);
                failure("getPlayerRelativeBlockHardness", e);
            } finally {
                guard[0] = false;
            }
        }
        if ((positionHardness || !SCRIPT_HARDNESS.isEmpty() && SCRIPT_HARDNESS.contains(legacy)) && getter instanceof Level level) {
            // 1.12's ForgeHooks.blockStrength: the block's own hardness at the position (a tree trunk's grows with its radius); the modern
            // state only knows one fixed destroy time
            try {
                float hardness = legacy.getBlockHardness(state(state), world(level), pos(pos));
                if (hardness < 0.0F) return 0.0F;
                boolean harvests = net.minecraftforge.event.ForgeEventFactory.doPlayerHarvestCheck(player, state, !state.requiresCorrectToolForDrops() || player.hasCorrectToolForDrops(state));
                return player.getDigSpeed(state, pos) / hardness / (harvests ? 30.0F : 100.0F);
            } catch (RuntimeException | LinkageError e) {
                LegacyCall.failed("getDestroyProgress", legacy, e, null);
                failure("getBlockHardness", e);
            }
        }
        return host.mcc$super$getDestroyProgress(state, player, getter, pos);
    }

    /** Forge's per-block rule of who gets the drops: IC2's cables are metal that any hand harvests. */
    @HostOverride
    public boolean canHarvestBlock(BlockState state, net.minecraft.world.level.BlockGetter getter, BlockPos pos, Player player) {
        if (harvestRule) {
            try {
                return legacy.canHarvestBlock(WorldBridge1122.access(getter), pos(pos), player(player));
            } catch (RuntimeException | LinkageError e) {
                LegacyCall.failed("canHarvestBlock", legacy, e, null);
                failure("canHarvestBlock", e);
            }
        }
        return host.mcc$super$canHarvestBlock(state, getter, pos, player);
    }

    /** Forge's {@code isFireSource}: fire on top of the block (peat, netherrack-likes) burns on without fuel. */
    @HostOverride
    public boolean isFireSource(BlockState state, net.minecraft.world.level.LevelReader level, BlockPos pos, net.minecraft.core.Direction side) {
        if (!fireSource || !(level instanceof Level l)) return host.mcc$super$isFireSource(state, level, pos, side);
        try {
            return legacy.isFireSource(world(l), pos(pos), legacyconnector.v1_12_2.net.minecraft.util.EnumFacing.mcc$of(side));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("isFireSource", legacy, e, null);
            return false;
        }
    }

    // ------------------------------------------------------------------ Forge hooks the 1.7.10 adapter has too

    private static EnumFacing facing(net.minecraft.core.Direction d) {
        return d == null ? null : EnumFacing.mcc$of(d);
    }

    /** Forge's {@code getFlammability}: how easily fire burns the block away, by the block's own rule. */
    @HostOverride
    public int getFlammability(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.core.Direction direction) {
        if (!flammability) return host.mcc$super$getFlammability(state, level, pos, direction);
        try {
            return legacy.getFlammability(WorldBridge1122.access(level), pos(pos), facing(direction));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getFlammability", legacy, e, null);
            return 0;
        }
    }

    /** Forge's {@code getFireSpreadSpeed}: how easily fire spreads to the block. */
    @HostOverride
    public int getFireSpreadSpeed(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.core.Direction direction) {
        if (!fireSpread) return host.mcc$super$getFireSpreadSpeed(state, level, pos, direction);
        try {
            return legacy.getFireSpreadSpeed(WorldBridge1122.access(level), pos(pos), facing(direction));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getFireSpreadSpeed", legacy, e, null);
            return 0;
        }
    }

    @HostOverride
    public boolean isFlammable(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.core.Direction direction) {
        if (flammable) {
            try {
                return legacy.isFlammable(WorldBridge1122.access(level), pos(pos), facing(direction));
            } catch (RuntimeException | LinkageError e) {
                LegacyCall.failed("isFlammable", legacy, e, null);
                return false;
            }
        }
        return flammability ? getFlammability(state, level, pos, direction) > 0 : host.mcc$super$isFlammable(state, level, pos, direction);
    }

    /**
     * Forge's {@code canSustainPlant}: whether a plant grows on the block. A legacy plant is asked as itself; a modern plant (vanilla saplings, crops,
     * flowers) as the legacy plant type of its kind, so the soil's rule answers for it too.
     */
    @HostOverride
    public boolean canSustainPlant(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos,
            net.minecraft.core.Direction facing, net.minecraftforge.common.IPlantable plant) {
        if (!sustainsPlants) return host.mcc$super$canSustainPlant(state, level, pos, facing, plant);
        BlockState plantState = plant.getPlant(level, pos.relative(facing));
        legacyconnector.v1_12_2.net.minecraftforge.common.IPlantable plantable;
        if (plantState.getBlock() instanceof Legacy1122Block adapter) {
            if (!(adapter.legacy() instanceof legacyconnector.v1_12_2.net.minecraftforge.common.IPlantable p)) return host.mcc$super$canSustainPlant(state, level, pos, facing, plant);
            plantable = p;
        } else {
            plantable = ModernPlant.of(plantState);
            if (plantable == null) return host.mcc$super$canSustainPlant(state, level, pos, facing, plant);
        }
        try {
            return legacy.canSustainPlant(state(state), WorldBridge1122.access(level), pos(pos), facing(facing), plantable);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("canSustainPlant", legacy, e, null);
            return host.mcc$super$canSustainPlant(state, level, pos, facing, plant);
        }
    }

    /** A modern plant block seen as the 1.12 {@code IPlantable} a soil's {@code canSustainPlant} asks about. */
    private record ModernPlant(BlockState plant, legacyconnector.v1_12_2.net.minecraftforge.common.EnumPlantType type)
            implements legacyconnector.v1_12_2.net.minecraftforge.common.IPlantable {
        static ModernPlant of(BlockState plant) {
            var block = plant.getBlock();
            if (block instanceof net.minecraft.world.level.block.NetherWartBlock) return new ModernPlant(plant, legacyconnector.v1_12_2.net.minecraftforge.common.EnumPlantType.Nether);
            if (block instanceof net.minecraft.world.level.block.CropBlock || block instanceof net.minecraft.world.level.block.StemBlock) {
                return new ModernPlant(plant, legacyconnector.v1_12_2.net.minecraftforge.common.EnumPlantType.Crop);
            }
            if (block instanceof net.minecraft.world.level.block.CactusBlock || block instanceof net.minecraft.world.level.block.DeadBushBlock) {
                return new ModernPlant(plant, legacyconnector.v1_12_2.net.minecraftforge.common.EnumPlantType.Desert);
            }
            if (block instanceof net.minecraft.world.level.block.SugarCaneBlock) return new ModernPlant(plant, legacyconnector.v1_12_2.net.minecraftforge.common.EnumPlantType.Beach);
            if (block instanceof net.minecraft.world.level.block.BushBlock) return new ModernPlant(plant, legacyconnector.v1_12_2.net.minecraftforge.common.EnumPlantType.Plains);
            return null;
        }

        @Override
        public legacyconnector.v1_12_2.net.minecraftforge.common.EnumPlantType getPlantType(legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess world,
                legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos) {
            return type;
        }

        @Override
        public IBlockState getPlant(legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess world, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos) {
            return state(plant);
        }
    }

    /** Forge's {@code onBlockExploded}: the block's own reaction to being blown up (a mod's bomb block, a block that leaves another behind). */
    @HostOverride
    public void onBlockExploded(BlockState state, Level level, BlockPos pos, net.minecraft.world.level.Explosion explosion) {
        if (!customExplosion) {
            host.mcc$super$onBlockExploded(state, level, pos, explosion);
            return;
        }
        try {
            World world = world(level);
            var center = explosion.getPosition();
            legacy.onBlockExploded(world, pos(pos), new legacyconnector.v1_12_2.net.minecraft.world.Explosion(world, null, center.x, center.y, center.z,
                    explosionRadius(explosion), false, true));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("onBlockExploded", legacy, e, null);
            host.mcc$super$onBlockExploded(state, level, pos, explosion);
        }
    }

    private static float explosionRadius(net.minecraft.world.level.Explosion explosion) {
        return dev.modding.legacyconnector.core.util.ModernBlockAccess.explosionRadius(explosion);
    }

    /** Forge's {@code canDropFromExplosion}: whether the exploded block drops its items. */
    @HostOverride
    public boolean canDropFromExplosion(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.world.level.Explosion explosion) {
        if (!explosionDrops || !(level instanceof Level l)) return host.mcc$super$canDropFromExplosion(state, level, pos, explosion);
        try {
            World world = world(l);
            var center = explosion.getPosition();
            var source = explosion.getDirectSourceEntity();
            return legacy.canDropFromExplosion(new legacyconnector.v1_12_2.net.minecraft.world.Explosion(world, source == null ? null : entity(source), center.x,
                    center.y, center.z, explosionRadius(explosion), false, true));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("canDropFromExplosion", legacy, e, null);
            failure("canDropFromExplosion", e);
            return host.mcc$super$canDropFromExplosion(state, level, pos, explosion);
        }
    }

    /** Forge's {@code canConnectRedstone}: whether redstone dust connects to the block from that side (null: the diagonal checks above and below). */
    @HostOverride
    public boolean canConnectRedstone(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, @javax.annotation.Nullable net.minecraft.core.Direction direction) {
        if (!redstoneConnect) return host.mcc$super$canConnectRedstone(state, level, pos, direction);
        try {
            return legacy.canConnectRedstone(state(state), WorldBridge1122.access(level), pos(pos), facing(direction));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("canConnectRedstone", legacy, e, null);
            failure("canConnectRedstone", e);
            return host.mcc$super$canConnectRedstone(state, level, pos, direction);
        }
    }

    /**
     * Forge's {@code shouldCheckWeakPower}: whether the strong power of the block's neighbours passes through it (a solid block does; a mod's
     * full-looking machine, glass or cable may say no, a part block yes).
     */
    @HostOverride
    public boolean shouldCheckWeakPower(BlockState state, net.minecraft.world.level.SignalGetter level, BlockPos pos, net.minecraft.core.Direction side) {
        if (!weakPowerCheck) return host.mcc$super$shouldCheckWeakPower(state, level, pos, side);
        try {
            return legacy.shouldCheckWeakPower(state(state), WorldBridge1122.access(level), pos(pos), facing(side));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("shouldCheckWeakPower", legacy, e, null);
            failure("shouldCheckWeakPower", e);
            return host.mcc$super$shouldCheckWeakPower(state, level, pos, side);
        }
    }

    /**
     * 1.12's {@code withRotation}: how the block's state turns with a structure, a schematic or a wrench (the modern rotate). A block that does
     * not override it keeps its state, as in 1.12.
     */
    @HostOverride
    public BlockState rotate(BlockState state, net.minecraft.world.level.block.Rotation rotation) {
        if (!turnsState || rotation == net.minecraft.world.level.block.Rotation.NONE || state.getBlock() != block) return host.mcc$super$rotate(state, rotation);
        try {
            IBlockState turned = legacy.withRotation(state(state), legacyconnector.v1_12_2.net.minecraft.util.Rotation.valueOf(rotation.name()));
            return sameBlock(state, turned);
        } catch (RuntimeException | LinkageError e) {
            failure("withRotation", e);
            return state;
        }
    }

    /** 1.12's {@code withMirror}: how the block's state mirrors with a structure (the modern mirror). */
    @HostOverride
    public BlockState mirror(BlockState state, net.minecraft.world.level.block.Mirror mirror) {
        if (!mirrorsState || mirror == net.minecraft.world.level.block.Mirror.NONE || state.getBlock() != block) return host.mcc$super$mirror(state, mirror);
        try {
            IBlockState turned = legacy.withMirror(state(state), legacyconnector.v1_12_2.net.minecraft.util.Mirror.valueOf(mirror.name()));
            return sameBlock(state, turned);
        } catch (RuntimeException | LinkageError e) {
            failure("withMirror", e);
            return state;
        }
    }

    /** The modern state of a turned legacy state of this block (the state itself when the turn changed block or nothing). */
    private BlockState sameBlock(BlockState state, IBlockState turned) {
        if (turned == null || turned.getBlock() != legacy) return state;
        BlockState modern = StatesBridge1122.toModern(turned);
        return modern != null && modern.getBlock() == block ? modern : state;
    }

    /**
     * Forge's {@code rotateBlock} for a modern wrench or rotation request at the block's place: a quarter turn about the vertical axis, done
     * by the mod's own code or Forge's default (which turns a {@code facing} property), as a 1.12 wrench turned it.
     */
    @HostOverride
    public BlockState rotate(BlockState state, LevelAccessor level, BlockPos pos, net.minecraft.world.level.block.Rotation rotation) {
        // rotate() is a query in the modern game (structure templates, schematics, Create contraptions and Sable ships ask it of virtual levels and of
        // states that are not at pos); the legacy method mutates the world. Run it only for the real server world, on its thread, for the state that
        // stands at pos; anything else gets the pure property rotation.
        if (rotation == net.minecraft.world.level.block.Rotation.NONE || level == null || level.getClass() != ServerLevel.class
                || !((ServerLevel) level).getServer().isSameThread() || ((ServerLevel) level).getBlockState(pos) != state) {
            return host.mcc$super$rotate(state, level, pos, rotation);
        }
        Level l = (Level) level;
        // Forge's getValidRotations: the facings the block can be turned to; none (null or empty) means it cannot be turned, which a
        // wrench asked before turning it
        if (validRotations && !rotatable(l, pos)) return state;
        try {
            World w = world(l);
            EnumFacing axis = facing(rotation == net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90 ? net.minecraft.core.Direction.DOWN : net.minecraft.core.Direction.UP);
            boolean turned = legacy.rotateBlock(w, pos(pos), axis);
            if (turned && rotation == net.minecraft.world.level.block.Rotation.CLOCKWISE_180) legacy.rotateBlock(w, pos(pos), axis);
            return turned ? l.getBlockState(pos) : state;
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("rotateBlock", legacy, e, null);
            failure("rotateBlock", e);
            return state;
        }
    }

    /** The block's getValidRotations at its place names any facing (null or none: it cannot be turned there). */
    boolean rotatable(Level level, BlockPos pos) {
        try {
            EnumFacing[] valid = legacy.getValidRotations(world(level), pos(pos));
            return valid != null && valid.length > 0;
        } catch (RuntimeException | LinkageError e) {
            failure("getValidRotations", e);
            return true;
        }
    }

    /** Forge's {@code fillWithRain}: rain falling on the block (a mod's cauldron or barrel fills). */
    @HostOverride
    public void handlePrecipitation(BlockState state, Level level, BlockPos pos, net.minecraft.world.level.biome.Biome.Precipitation precipitation) {
        if (!rainFill || precipitation != net.minecraft.world.level.biome.Biome.Precipitation.RAIN) {
            host.mcc$super$handlePrecipitation(state, level, pos, precipitation);
            return;
        }
        try {
            legacy.fillWithRain(world(level), pos(pos));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("fillWithRain", legacy, e, null);
            failure("fillWithRain", e);
        }
    }

    /** Forge's {@code getEnchantPowerBonus}: a mod's bookshelf powers the enchanting table. */
    @HostOverride
    public float getEnchantPowerBonus(BlockState state, LevelReader level, BlockPos pos) {
        if (!enchantBonus || !(level instanceof Level l)) return host.mcc$super$getEnchantPowerBonus(state, level, pos);
        try {
            return legacy.getEnchantPowerBonus(world(l), pos(pos));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getEnchantPowerBonus", legacy, e, null);
            return 0.0F;
        }
    }

    /** Forge's {@code canEntityDestroy}: whether the dragon or the wither may break the block. */
    @HostOverride
    public boolean canEntityDestroy(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, Entity entity) {
        if (!entityDestroy) return host.mcc$super$canEntityDestroy(state, level, pos, entity);
        try {
            return legacy.canEntityDestroy(state(state), WorldBridge1122.access(level), pos(pos), EntityBridge1122.wrap(entity));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("canEntityDestroy", legacy, e, null);
            return true;
        }
    }

    /**
     * Mob pathing: the block's own {@code getAiPathNodeType}, and mods' doors and fence gates as doors and gates (villagers and zombies open
     * wooden doors, mobs walk through open gates), as the 1.7.10 adapter does.
     */
    @HostOverride
    public net.minecraft.world.level.pathfinder.BlockPathTypes getBlockPathType(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos,
            @javax.annotation.Nullable net.minecraft.world.entity.Mob mob) {
        if (!pathNode) return host.mcc$super$getBlockPathType(state, level, pos, mob);
        try {
            var access = WorldBridge1122.access(level);
            IBlockState legacyState = state(state);
            var node = legacy.getAiPathNodeType(legacyState, access, pos(pos),
                    mob == null ? null : EntityBridge1122.wrap(mob) instanceof legacyconnector.v1_12_2.net.minecraft.entity.EntityLiving l ? l : null);
            if (node == null) {
                IBlockState actual = legacy.getActualState(legacyState, access, pos(pos));
                if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockDoor) {
                    boolean open = actual.getValue(legacyconnector.v1_12_2.net.minecraft.block.BlockDoor.OPEN);
                    if (open) return net.minecraft.world.level.pathfinder.BlockPathTypes.DOOR_OPEN;
                    return legacy.getMaterialLegacy() == legacyconnector.v1_12_2.net.minecraft.block.material.Material.IRON
                            ? net.minecraft.world.level.pathfinder.BlockPathTypes.DOOR_IRON_CLOSED : net.minecraft.world.level.pathfinder.BlockPathTypes.DOOR_WOOD_CLOSED;
                }
                if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.block.BlockFenceGate) {
                    return actual.getValue(legacyconnector.v1_12_2.net.minecraft.block.BlockFenceGate.OPEN) ? net.minecraft.world.level.pathfinder.BlockPathTypes.OPEN
                            : net.minecraft.world.level.pathfinder.BlockPathTypes.FENCE;
                }
                return host.mcc$super$getBlockPathType(state, level, pos, mob);
            }
            return switch (node.name()) {
                case "DANGER_CACTUS" -> net.minecraft.world.level.pathfinder.BlockPathTypes.DANGER_OTHER;
                case "DAMAGE_CACTUS" -> net.minecraft.world.level.pathfinder.BlockPathTypes.DAMAGE_OTHER;
                default -> net.minecraft.world.level.pathfinder.BlockPathTypes.valueOf(node.name());
            };
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getAiPathNodeType", legacy, e, null);
            return host.mcc$super$getBlockPathType(state, level, pos, mob);
        }
    }

    /**
     * 1.12 asked {@code isTopSolid} (an opaque full cube by the block's own answers, not its collision box) where fire, torches and plants need a
     * solid top, so a block with a lower collision box (peat: 14/16) still carried fire. The modern check reads this shape, so such a block supports
     * as a full block.
     */
    @HostOverride
    protected net.minecraft.world.phys.shapes.VoxelShape getBlockSupportShape(BlockState state, net.minecraft.world.level.BlockGetter getter, BlockPos pos) {
        if (collisionBox && !collisionList && !IN_LEGACY_SHAPE.get()[0]) {
            try {
                var ls = state(state);
                var box = legacyBox(state, getter, pos, true);
                if (box != null && !box.isEmpty() && box.max(net.minecraft.core.Direction.Axis.Y) < 1.0 && legacy.isTopSolid(ls)) {
                    return net.minecraft.world.phys.shapes.Shapes.block();
                }
            } catch (RuntimeException | LinkageError e) {
                // the default shape
            }
        }
        return host.mcc$super$getBlockSupportShape(state, getter, pos);
    }

    // ------------------------------------------------------------------ redstone

    @HostOverride
    protected boolean hasAnalogOutputSignal(BlockState state) {
        if (!comparator) return false;
        try {
            return legacy.hasComparatorInputOverride(state(state));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("hasAnalogOutputSignal", legacy, e, null);
            return false;
        }
    }

    @HostOverride
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        try {
            return legacy.getComparatorInputOverride(state(state), world(level), pos(pos));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getAnalogOutputSignal", legacy, e, null);
            failure("getComparatorInputOverride", e);
            return 0;
        }
    }

    // ------------------------------------------------------------------ drops

    /** The drops the legacy block gives at a position (its default rule unless the mod changed the parts it is made of). */
    public List<legacyconnector.v1_12_2.net.minecraft.item.ItemStack> legacyDrops(World world, legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos pos,
            IBlockState state, int fortune) {
        try {
            if (dropsList) {
                // Forge asked the List form, which by default fills through the NonNullList one: a mod may override either (IC2's machines
                // and cables override the List form, whose drops were never asked)
                var drops = legacy.getDrops(world, pos, state, fortune);
                return drops == null ? List.of() : drops;
            }
            return legacy.mcc$defaultDrops(state, fortune);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("legacyDrops", legacy, e, null);
            failure("getDrops", e);
            return List.of();
        }
    }

    @HostOverride
    protected List<net.minecraft.world.item.ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        ServerLevel level = params.getLevel();
        Vec3 origin = params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return List.of();
        BlockPos pos = BlockPos.containing(origin);
        net.minecraft.world.item.ItemStack tool = params.getOptionalParameter(LootContextParams.TOOL);
        int fortune = 0;
        boolean silk = false;
        if (tool != null && !tool.isEmpty()) {
            fortune = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.BLOCK_FORTUNE, tool);
            silk = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.SILK_TOUCH, tool) > 0;
        }
        final int fortuneLevel = fortune;
        World w = world(level);
        IBlockState legacyState = state(state);
        Entity breaker = params.getOptionalParameter(LootContextParams.THIS_ENTITY);
        BlockEntity oldHost = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntity oldTile = oldHost instanceof Legacy1122BlockEntity host ? host.legacy() : null;
        if (oldTile != null) w.mcc$useDropTile(pos(pos), oldTile);
        List<legacyconnector.v1_12_2.net.minecraft.item.ItemStack> drops;
        try {
            if (silk && legacy.canSilkHarvest(w, pos(pos), legacyState, breaker instanceof Player p ? player(p) : null)) {
                drops = new ArrayList<>();
                drops.add(legacy.mcc$silkTouchDrop(legacyState));
            } else {
                drops = dropWithChance
                        ? legacyconnector.v1_12_2.net.minecraft.block.Block.mcc$captureSpawns(() -> legacy.dropBlockAsItemWithChance(w, pos(pos), legacyState, 1.0F, fortuneLevel))
                        : legacyDrops(w, pos(pos), legacyState, fortune);
            }
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getDrops", legacy, e, null);
            failure("getDrops", e);
            return List.of();
        } finally {
            if (oldTile != null) w.mcc$clearDropTile();
        }
        List<net.minecraft.world.item.ItemStack> out = new ArrayList<>();
        for (var s : drops) if (s != null && !s.isEmpty()) out.add(Stacks1122.toModern(s));
        return out;
    }

    /** A mod's own harvestBlock replaces the modern harvesting (exhaustion and drops), as in 1.12. */
    @HostOverride
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state, BlockEntity blockEntity, net.minecraft.world.item.ItemStack tool) {
        if (!harvest) {
            host.mcc$super$playerDestroy(level, player, pos, state, blockEntity, tool);
            return;
        }
        try {
            var te = blockEntity instanceof Legacy1122BlockEntity host ? host.legacy() : null;
            legacy.harvestBlock(world(level), player(player), pos(pos), state(state), te, Stacks1122.view(tool));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("playerDestroy", legacy, e, null);
            failure("harvestBlock", e);
        } finally {
            Stacks1122.flushViews();
        }
    }

    private Boolean subtypeItems;

    /** The block's item has several subtypes: the pick-block key gives the one of the clicked state (getItem: damageDropped), not the first. */
    private boolean hasSubtypeItems() {
        Boolean b = subtypeItems;
        if (b == null) {
            var item = dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.itemOf(legacy);
            if (item == null) return false;
            subtypeItems = b = dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.variants(item).size() > 1;
        }
        return b;
    }

    @HostOverride
    public net.minecraft.world.item.ItemStack getCloneItemStack(net.minecraft.world.level.BlockGetter level, BlockPos pos, BlockState state) {
        return level instanceof LevelReader lr ? cloneItemStack(lr, pos, state, null, null) : net.minecraft.world.item.ItemStack.EMPTY;
    }

    /** Forge's pick-block with the player and the hit, which mods read (IC2 Classic's cables check whether the player sneaks). */
    @HostOverride
    public net.minecraft.world.item.ItemStack getCloneItemStack(BlockState state, net.minecraft.world.phys.HitResult target, BlockGetter level,
            BlockPos pos, Player player) {
        return level instanceof net.minecraft.world.level.LevelReader lr ? cloneItemStack(lr, pos, state, target, player) : net.minecraft.world.item.ItemStack.EMPTY;
    }

    private net.minecraft.world.item.ItemStack cloneItemStack(LevelReader level, BlockPos pos, BlockState state, net.minecraft.world.phys.HitResult target,
            Player player) {
        if (pickBlock && level instanceof Level l) {
            try {
                var at = target != null ? target.getLocation() : net.minecraft.world.phys.Vec3.atCenterOf(pos);
                var side = target instanceof net.minecraft.world.phys.BlockHitResult b ? legacyconnector.v1_12_2.net.minecraft.util.EnumFacing.mcc$of(b.getDirection())
                        : legacyconnector.v1_12_2.net.minecraft.util.EnumFacing.UP;
                var hit = new legacyconnector.v1_12_2.net.minecraft.util.math.RayTraceResult(
                        new legacyconnector.v1_12_2.net.minecraft.util.math.Vec3d(at.x, at.y, at.z), side, pos(pos));
                var s = legacy.getPickBlock(state(state), hit, world(l), pos(pos), player == null ? null : player(player));
                if (s != null && !s.isEmpty()) return Stacks1122.toModern(s);
            } catch (RuntimeException | LinkageError e) {
                LegacyCall.failed("getPickBlock", legacy, e, null);
                failure("getPickBlock", e);
            }
        }
        if ((pickItem || hasSubtypeItems()) && level instanceof Level l) {
            try {
                var s = legacy.getItem(world(l), pos(pos), state(state));
                if (s != null && !s.isEmpty()) return Stacks1122.toModern(s);
            } catch (RuntimeException | LinkageError e) {
                LegacyCall.failed("getPickBlock", legacy, e, null);
                failure("getItem", e);
            }
        }
        return host.mcc$super$getCloneItemStack(level, pos, state);
    }

    // ------------------------------------------------------------------ hooks taking an IBlockAccess

    @HostOverride
    protected boolean canBeReplaced(BlockState state, net.minecraft.world.item.context.BlockPlaceContext context) {
        if (!replaceable) return host.mcc$super$canBeReplaced(state, context);
        try {
            return legacy.isReplaceable(world(context.getLevel()), pos(context.getClickedPos()));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("canBeReplaced", legacy, e, null);
            failure("isReplaceable", e);
            return host.mcc$super$canBeReplaced(state, context);
        }
    }

    /**
     * EnumBlockRenderType.INVISIBLE: the block's model is not drawn (invisible helper blocks, blocks drawn by their tile entity renderer).
     * ENTITYBLOCK_ANIMATED: 1.12's chunk renderer skipped it too, only the tile entity renderer draws it (animated plants drew their
     * static block model inside the moving one).
     */
    @HostOverride
    protected net.minecraft.world.level.block.RenderShape getRenderShape(BlockState state) {
        if (!renderType) return host.mcc$super$getRenderShape(state);
        try {
            var type = legacy.getRenderType(state(state));
            if (type == legacyconnector.v1_12_2.net.minecraft.util.EnumBlockRenderType.INVISIBLE) {
                return net.minecraft.world.level.block.RenderShape.INVISIBLE;
            }
            if (type == legacyconnector.v1_12_2.net.minecraft.util.EnumBlockRenderType.ENTITYBLOCK_ANIMATED) {
                return net.minecraft.world.level.block.RenderShape.ENTITYBLOCK_ANIMATED;
            }
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getRenderShape", legacy, e, null);
            failure("getRenderType", e);
        }
        return host.mcc$super$getRenderShape(state);
    }

    @HostOverride
    public int getLightEmission(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos) {
        if (!lightValue) return host.mcc$super$getLightEmission(state, level, pos);
        var view = dev.modding.legacyconnector.core.LightViews.forQuery(state, level, pos);
        if (view == null) return host.mcc$super$getLightEmission(state, level, pos);
        try {
            return Math.max(0, Math.min(15, legacy.getLightValue(state(state), WorldBridge1122.access(view), pos(pos))));
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            LegacyCall.failed("getLightEmission", legacy, e, null);
            failure("getLightValue", e);
            return host.mcc$super$getLightEmission(state, level, pos);
        }
    }

    /** A chunk being lit is searched for light sources by block state: one whose light the legacy code works out must say so. */
    @HostOverride

    /**
     * Whether the block works out its light itself, so the declared value ({@code setLightLevel}) does not say what it gives: it overrides
     * Forge's {@code getLightValue(state, world, pos)}, the 1.9+ {@code getLightValue(state)}, or 1.8.9's {@code getLightValue(world, pos)} or
     * {@code getLightValue()}.
     */
    static boolean positionalLight(Object block) {
        Class<?> S = IBlockState.class, A = legacyconnector.v1_12_2.net.minecraft.world.IBlockAccess.class,
                P = legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.class;
        return overrides(block, "getLightValue", S, A, P) || overrides(block, "getLightValue", S)
                || overrides(block, "getLightValue", A, P) || overrides(block, "getLightValue");
    }

    @HostOverride
    protected int getLightBlock(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos) {
        try {
            // A full collision shape need not obstruct the sky: 1.12 used the state's opacity.
            IBlockState old = state(state);
            int opacity = lightOpacity ? legacy.getLightOpacity(old, WorldBridge1122.access(level), pos(pos)) : old.getLightOpacity();
            return Math.max(0, Math.min(15, opacity));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getLightBlock", legacy, e, null);
            failure("getLightOpacity", e);
            return host.mcc$super$getLightBlock(state, level, pos);
        }
    }

    @HostOverride
    public float getFriction(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
        if (!slipperiness) return legacy.slipperiness; // read live, as in 1.12: a mod may change the field at any time
        try {
            return legacy.getSlipperiness(state(state), WorldBridge1122.access(level), pos(pos), entity == null ? null : entity(entity));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getFriction", legacy, e, null);
            failure("getSlipperiness", e);
            return host.mcc$super$getFriction(state, level, pos, entity);
        }
    }

    @HostOverride
    public float getExplosionResistance(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.world.level.Explosion explosion) {
        if (!explosionResistance || !(level instanceof Level l)) return host.mcc$super$getExplosionResistance(state, level, pos, explosion);
        try {
            var source = explosion == null ? null : explosion.getDirectSourceEntity();
            // the explosion math is the same in both versions: (resistance + 0.3) * 0.3 per step
            return legacy.getExplosionResistance(world(l), pos(pos), source == null ? null : entity(source), null);
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getExplosionResistance", legacy, e, null);
            failure("getExplosionResistance", e);
            return host.mcc$super$getExplosionResistance(state, level, pos, explosion);
        }
    }

    // ------------------------------------------------------------------ redstone output (buttons, levers, mod emitters)

    @HostOverride
    protected boolean isSignalSource(BlockState state) {
        if (!powerSource) return host.mcc$super$isSignalSource(state);
        try {
            return legacy.canProvidePower(state(state));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("isSignalSource", legacy, e, null);
            return false;
        }
    }

    @HostOverride
    protected int getSignal(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.core.Direction direction) {
        if (!weakPower) return host.mcc$super$getSignal(state, level, pos, direction);
        try {
            return Math.max(0, Math.min(15, legacy.getWeakPower(state(state), WorldBridge1122.access(level), pos(pos), EnumFacing.mcc$of(direction))));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getSignal", legacy, e, null);
            failure("getWeakPower", e);
            return 0;
        }
    }

    @HostOverride
    protected int getDirectSignal(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.core.Direction direction) {
        if (!strongPower) return host.mcc$super$getDirectSignal(state, level, pos, direction);
        try {
            return Math.max(0, Math.min(15, legacy.getStrongPower(state(state), WorldBridge1122.access(level), pos(pos), EnumFacing.mcc$of(direction))));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getDirectSignal", legacy, e, null);
            failure("getStrongPower", e);
            return 0;
        }
    }

    /** The experience a mod's block drops when broken (Forge's getExpDrop, with the tool's fortune). */
    @HostOverride
    public int getExpDrop(BlockState state, LevelReader level, RandomSource randomSource, BlockPos pos, int fortuneLevel, int silkTouchLevel) {
        if (!expDrop) return host.mcc$super$getExpDrop(state, level, randomSource, pos, fortuneLevel, silkTouchLevel);
        try {
            return Math.max(0, legacy.getExpDrop(state(state), WorldBridge1122.access(level), pos(pos), fortuneLevel));
        } catch (RuntimeException | LinkageError e) {
            LegacyCall.failed("getExpDrop", legacy, e, null);
            failure("getExpDrop", e);
            return 0;
        }
    }
}
