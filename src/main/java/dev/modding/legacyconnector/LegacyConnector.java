package dev.modding.legacyconnector;

import com.mojang.serialization.Codec;
import dev.modding.legacyconnector.core.LegacyLifecycle;
import dev.modding.legacyconnector.core.LegacyMods;
import dev.modding.legacyconnector.core.flags.Flags;
import dev.modding.legacyconnector.core.network.LegacyNetwork;
import dev.modding.legacyconnector.core.pack.CoreData;
import dev.modding.legacyconnector.core.pack.GeneratedPack;
import dev.modding.legacyconnector.core.worldgen.LegacyWorldGenFeature;
import dev.modding.legacyconnector.v1_7_10.Assets1710;
import dev.modding.legacyconnector.v1_7_10.Data1710;
import dev.modding.legacyconnector.v1_7_10.Platform1710;
import dev.modding.legacyconnector.v1_7_10.bridge.CreativeTabBridge;
import dev.modding.legacyconnector.v1_7_10.bridge.EventBridge1710;
import dev.modding.legacyconnector.v1_7_10.bridge.FuelBridge;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/**
 * Runtime half of Legacy Connector For Forge (Minecraft 1.20.1).
 * Legacy 1.7.10 and 1.12.2 mods are discovered, translated, and handed to FML by the
 * loader service (see the {@code :loader} project); this mod provides the legacy APIs they
 * link against and drives their lifecycle on Forge 1.20.1.
 */
@Mod(LegacyConnector.MOD_ID)
public final class LegacyConnector {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("LegacyConnector");
    public static final String MOD_ID = "legacyconnector";

    private static final DeferredRegister<Feature<?>> FEATURES = DeferredRegister.create(Registries.FEATURE, MOD_ID);
    public static final RegistryObject<LegacyWorldGenFeature> LEGACY_WORLDGEN =
            FEATURES.register("legacy_worldgen", () -> new LegacyWorldGenFeature(NoneFeatureConfiguration.CODEC));

    static {
        FEATURES.register("legacy_biome", () -> new dev.modding.legacyconnector.core.worldgen.LegacyBiomeFeature(NoneFeatureConfiguration.CODEC));
        FEATURES.register("legacy_generator", dev.modding.legacyconnector.core.worldgen.LegacyGeneratorFeature::new);
        FEATURES.register("legacy_generator_deep", dev.modding.legacyconnector.core.worldgen.LegacyGeneratorDeepFeature::new);
        FEATURES.register("legacy_worldgen_deep", dev.modding.legacyconnector.v1_7_10.bridge.LegacyDeepWorldGenFeature::new);
    }

    private static final DeferredRegister<Codec<? extends ChunkGenerator>> CHUNK_GENERATORS =
            DeferredRegister.create(Registries.CHUNK_GENERATOR, MOD_ID);
    private static final DeferredRegister<Codec<? extends BiomeSource>> BIOME_SOURCES =
            DeferredRegister.create(Registries.BIOME_SOURCE, MOD_ID);
    private static final DeferredRegister<net.minecraft.world.level.levelgen.placement.PlacementModifierType<?>> PLACEMENT_MODIFIERS =
            DeferredRegister.create(Registries.PLACEMENT_MODIFIER_TYPE, MOD_ID);

    static {
        PLACEMENT_MODIFIERS.register("distinct", () -> {
            net.minecraft.world.level.levelgen.placement.PlacementModifierType<dev.modding.legacyconnector.core.worldgen.DistinctPlacement> t =
                    () -> dev.modding.legacyconnector.core.worldgen.DistinctPlacement.CODEC;
            dev.modding.legacyconnector.core.worldgen.DistinctPlacement.type = t;
            return t;
        });

        CHUNK_GENERATORS.register("legacy", () -> dev.modding.legacyconnector.v1_7_10.dimension.LegacyChunkGenerator.CODEC);
        CHUNK_GENERATORS.register("legacy_end", () -> dev.modding.legacyconnector.v1_7_10.dimension.LegacyEndChunkGenerator.CODEC);
        CHUNK_GENERATORS.register("legacy_1122", () -> dev.modding.legacyconnector.v1_12_2.dimension.LegacyChunkGenerator1122.CODEC);
        CHUNK_GENERATORS.register("legacy_1122_switch", () -> dev.modding.legacyconnector.v1_12_2.dimension.SwitchGenerator1122.CODEC);
        CHUNK_GENERATORS.register("code_dimension", () -> dev.modding.legacyconnector.core.worldgen.CodeDimensionGenerator.CODEC);

        BIOME_SOURCES.register("legacy", () -> dev.modding.legacyconnector.v1_7_10.dimension.LegacyBiomeSource.CODEC);
        BIOME_SOURCES.register("legacy_1122", () -> dev.modding.legacyconnector.v1_12_2.dimension.LegacyBiomeSource1122.CODEC);
        BIOME_SOURCES.register("legacy_1122_switch", () -> dev.modding.legacyconnector.v1_12_2.dimension.SwitchBiomeSource1122.CODEC);
        BIOME_SOURCES.register("code_dimension", () -> dev.modding.legacyconnector.core.worldgen.CodeDimensionGenerator.SOURCE_CODEC);
        BIOME_SOURCES.register("legacy_layers", () -> dev.modding.legacyconnector.v1_7_10.bridge.LegacyLayeredBiomeSource.CODEC);
    }

    private static final DeferredRegister<net.minecraft.world.level.levelgen.structure.StructureType<?>> STRUCTURE_TYPES =
            DeferredRegister.create(Registries.STRUCTURE_TYPE, MOD_ID);
    private static final DeferredRegister<net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType> STRUCTURE_PIECES =
            DeferredRegister.create(Registries.STRUCTURE_PIECE, MOD_ID);

    static {
        STRUCTURE_TYPES.register("legacy_generator_structure", () -> {
            net.minecraft.world.level.levelgen.structure.StructureType<dev.modding.legacyconnector.core.worldgen.LegacyGeneratorStructure> t =
                    () -> dev.modding.legacyconnector.core.worldgen.LegacyGeneratorStructure.CODEC;
            dev.modding.legacyconnector.core.worldgen.LegacyGeneratorStructure.TYPE = t;
            return t;
        });
        STRUCTURE_PIECES.register("legacy_marker", () -> {
            net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType.ContextlessType t =
                    dev.modding.legacyconnector.core.worldgen.LegacyMarkerPiece::new;
            dev.modding.legacyconnector.core.worldgen.LegacyMarkerPiece.TYPE = t;
            return t;
        });
    }

    private static final DeferredRegister<net.minecraft.world.inventory.MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, MOD_ID);
    public static final RegistryObject<net.minecraft.world.inventory.MenuType<dev.modding.legacyconnector.v1_7_10.gui.LegacyMenu>> LEGACY_MENU_1_7_10 =
            MENUS.register("legacy_1_7_10", () -> IForgeMenuType.create(
                    dev.modding.legacyconnector.v1_7_10.bridge.GuiBridge::clientMenu));
    public static final RegistryObject<net.minecraft.world.inventory.MenuType<dev.modding.legacyconnector.v1_12_2.gui.LegacyMenu1122>> LEGACY_MENU_1_12_2 =
            MENUS.register("legacy_1_12_2", () -> IForgeMenuType.create(
                    dev.modding.legacyconnector.v1_12_2.bridge.GuiBridge1122::clientMenu));

    public LegacyConnector() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ModContainer container = ModLoadingContext.get().getActiveContainer();

        dev.modding.legacyconnector.mixinplugin.LegacyMixinPlugin.recordDroppedInjections();
        modBus.addListener((net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent e) ->
                dev.modding.legacyconnector.mixinplugin.LegacyMixinPlugin.recordDroppedInjections());

        LOGGER.info("Legacy Connector For Forge {} (runtime) loaded",
                container.getModInfo().getVersion());
        String switches = Flags.nonDefaultSummary();
        if (!switches.isEmpty()) {
            LOGGER.info("Legacy Connector switches set to a non-default value: {}", switches);
        }

        dev.modding.legacyconnector.core.DirectMemoryGuard.start();
        dev.modding.legacyconnector.core.LegacyLogFilter.install();
        dev.modding.legacyconnector.core.worldgen.LegacyLevelRandom.install();
        dev.modding.legacyconnector.core.EntityCensus.register();
        dev.modding.legacyconnector.v1_7_10.bridge.BreakingTool.register();
        dev.modding.legacyconnector.core.ExitWatchdog.install();
        dev.modding.legacyconnector.core.problems.LegacyProblems.register(modBus);
        dev.modding.legacyconnector.core.LegacyCrashInfo.register();
        dev.modding.legacyconnector.core.scripts.LegacyScripts.register();
        dev.modding.legacyconnector.core.Quarantine.install(java.util.Set.of());
        dev.modding.legacyconnector.core.SilentFailureChecks.register();
        dev.modding.legacyconnector.core.SelfTestWatchdogGuard.register();

        LegacyMods.registerPlatform(new Platform1710());
        LegacyMods.registerPlatform(new dev.modding.legacyconnector.v1_12_2.Platform1122());

        // Register 1.12.2 custom advancement trigger via 1.20.1 CriteriaTriggers.register
        net.minecraft.advancements.CriteriaTriggers.register(dev.modding.legacyconnector.v1_12_2.advancement.LegacyTrigger1122.INSTANCE);

        dev.modding.legacyconnector.core.recipe.OversizedCraftingRecipe.REGISTER.register(modBus);
        dev.modding.legacyconnector.core.recipe.StrictShapedRecipe.REGISTER.register(modBus);
        dev.modding.legacyconnector.v1_7_10.adapter.LegacyCraftingRecipe.REGISTER.register(modBus);
        dev.modding.legacyconnector.v1_12_2.adapter.LegacyRecipes1122.register(modBus);
        dev.modding.legacyconnector.v1_7_10.adapter.LegacyShapedCraftingRecipe.SERIALIZER.getId();
        dev.modding.legacyconnector.v1_7_10.bridge.CoremodChestLoot.SERIALIZER.getId();
        dev.modding.legacyconnector.v1_7_10.bridge.LegacyFishingLoot.REGISTER.register(modBus);
        dev.modding.legacyconnector.core.emulation.LegacyEmulationLoot.REGISTER.register(modBus);
        dev.modding.legacyconnector.core.scripts.ScriptCraftingRecipe.register(modBus);

        IEventBus game = MinecraftForge.EVENT_BUS;
        game.addListener(dev.modding.legacyconnector.core.MissingContent::onMissingMappings);
        game.addListener((net.minecraftforge.event.server.ServerStoppedEvent e) -> dev.modding.legacyconnector.core.MissingContent.onServerStopped());
        dev.modding.legacyconnector.core.worldgen.LegacyClimateModifier.REGISTER.register(modBus);
        modBus.addListener(dev.modding.legacyconnector.v1_12_2.adapter.CauldronWash1122::onCommonSetup);
        modBus.addListener(dev.modding.legacyconnector.v1_7_10.adapter.CauldronWash1710::onCommonSetup);
        game.addListener(dev.modding.legacyconnector.core.scripts.ScriptEntityDrops::onLivingDrops);
        game.addListener(dev.modding.legacyconnector.core.scripts.ScriptTooltips::onDatapackSync);
        dev.modding.legacyconnector.core.RecipeSyncGuard.register();
        if (FMLEnvironment.dist.isClient()) dev.modding.legacyconnector.core.client.ScriptTooltipsClient.register();
        modBus.addListener(dev.modding.legacyconnector.core.emulation.LegacyEmulation::onBuildTab);
        modBus.addListener(dev.modding.legacyconnector.core.crossversion.CrossImc::deliverModern);
        dev.modding.legacyconnector.core.emulation.LegacyEmulation.init();

        FEATURES.register(modBus);
        CHUNK_GENERATORS.register(modBus);
        BIOME_SOURCES.register(modBus);
        PLACEMENT_MODIFIERS.register(modBus);
        STRUCTURE_TYPES.register(modBus);
        STRUCTURE_PIECES.register(modBus);

        modBus.addListener(dev.modding.legacyconnector.core.worldgen.BiomePlacement::onCommonSetup);
        modBus.addListener(dev.modding.legacyconnector.v1_7_10.entity.LegacyHosts::onAttributeCreation);
        modBus.addListener(dev.modding.legacyconnector.v1_12_2.entity.Hosts1122::onAttributeCreation);
        modBus.addListener(dev.modding.legacyconnector.v1_7_10.entity.LegacyHosts::onSpawnPlacements);
        modBus.addListener(dev.modding.legacyconnector.v1_12_2.entity.Hosts1122::onSpawnPlacements);

        MENUS.register(modBus);
        modBus.addListener((net.minecraftforge.registries.RegisterEvent e) -> {
            if (e.getRegistryKey().equals(Registries.MENU)) {
                dev.modding.legacyconnector.v1_7_10.bridge.GuiBridge.setMenuType(LEGACY_MENU_1_7_10.get());
                dev.modding.legacyconnector.v1_12_2.bridge.GuiBridge1122.setMenuType(LEGACY_MENU_1_12_2.get());
            }
        });

        // Forge 1.20.1 capabilities & chunk loading
        dev.modding.legacyconnector.api.internal.CapabilityRules.register(game);
        dev.modding.legacyconnector.v1_12_2.bridge.ChunkCapabilities1122.register(game);
        dev.modding.legacyconnector.core.LegacyChunkLoading.init();

        dev.modding.legacyconnector.core.NativeMods.startOptional("biolith", () -> dev.modding.legacyconnector.compat.biolith.BiolithEnd.init());

        if (FMLEnvironment.dist.isClient()) {
            dev.modding.legacyconnector.core.client.StitchedAtlases.register(modBus);
            dev.modding.legacyconnector.core.client.LateProjectileRemoval.register();
            dev.modding.legacyconnector.core.client.FrameStallLog.register();
            dev.modding.legacyconnector.v1_7_10.client.Client1710.register(modBus);
            dev.modding.legacyconnector.v1_12_2.client.Client1122.register(modBus);
            dev.modding.legacyconnector.client.FaintCutout.register(modBus);
            dev.modding.legacyconnector.client.LegacyConnectorClient.register(container);
            dev.modding.legacyconnector.core.pack.ModernizedTextures.register();
            dev.modding.legacyconnector.core.client.LegacyGuiIcons.register();
        }

        modBus.addListener(EventPriority.LOWEST, LegacyLifecycle::onRegister);
        modBus.addListener(LegacyLifecycle::onCommonSetup);
        modBus.addListener(dev.modding.legacyconnector.core.scripts.ScriptItemProperties::onCommonSetup);
        modBus.addListener(LegacyLifecycle::onLoadComplete);
        modBus.addListener(LegacyLifecycle::onInterModEnqueue);
        modBus.addListener(GeneratedPack::onAddPackFinders);
        modBus.addListener(dev.modding.legacyconnector.core.pack.GameResourcesFolderPack::onAddPackFinders);
        modBus.addListener(dev.modding.legacyconnector.v1_7_10.LegacyModPacks::onAddPackFinders);

        LegacyNetwork.init();
        dev.modding.legacyconnector.core.network.LightRecheck.install();
        dev.modding.legacyconnector.compat.mods.ModHooks.install();

        modBus.addListener(CreativeTabBridge::onBuildContents);
        modBus.addListener(dev.modding.legacyconnector.v1_12_2.bridge.CreativeTabBridge1122::onBuildContents);
        modBus.addListener(dev.modding.legacyconnector.v1_7_10.entity.LegacySpawnEggs::addToTab);

        GeneratedPack.addContributor(new CoreData());
        GeneratedPack.addContributor(new Data1710());
        GeneratedPack.addContributor(new dev.modding.legacyconnector.v1_12_2.Data1122());
        GeneratedPack.addContributor(new dev.modding.legacyconnector.v1_12_2.Assets1122());
        GeneratedPack.addContributor(new Assets1710());
        GeneratedPack.addRecipeContributor((type, out) -> {
            if (type != net.minecraft.server.packs.PackType.SERVER_DATA) return;
            dev.modding.legacyconnector.compat.Compat1710.beforeRecipes();
            dev.modding.legacyconnector.v1_7_10.bridge.RecipeBridge.generate(out);
        });
        GeneratedPack.addContributor((type, out) -> {
            if (type != net.minecraft.server.packs.PackType.SERVER_DATA) return;
            dev.modding.legacyconnector.v1_7_10.bridge.VanillaOreRecipes1710.generate(out);
            dev.modding.legacyconnector.v1_7_10.bridge.VanillaRecipes1710.generateRemovals(out);
            dev.modding.legacyconnector.v1_7_10.bridge.VanillaSmeltingRemovals.generate(out);
        });
        dev.modding.legacyconnector.compat.Compat1710.register();
        GeneratedPack.addRecipeContributor(dev.modding.legacyconnector.v1_7_10.bridge.Achievements1710::contribute);
        GeneratedPack.addRecipeContributor(dev.modding.legacyconnector.v1_11_2.bridge.Achievements1112::contribute);
        dev.modding.legacyconnector.compat.LibraryCompat.init(modBus);
        dev.modding.legacyconnector.v1_7_10.bridge.Achievements1710.register();
        dev.modding.legacyconnector.core.worldgen.LegacyStructureIndex.register();
        GeneratedPack.addRecipeContributor((type, out) -> {
            if (type == net.minecraft.server.packs.PackType.SERVER_DATA) dev.modding.legacyconnector.v1_12_2.bridge.RecipeBridge1122.generate(out);
        });
        dev.modding.legacyconnector.core.pack.LegacyRecipeSync.watch(dev.modding.legacyconnector.v1_7_10.bridge.VanillaRecipes1710::changedSinceGenerate);
        dev.modding.legacyconnector.core.pack.LegacyRecipeSync.watch(dev.modding.legacyconnector.v1_7_10.bridge.VanillaSmeltingRemovals::changedSinceGenerate);
        dev.modding.legacyconnector.core.pack.LegacyRecipeSync.watch(dev.modding.legacyconnector.v1_7_10.bridge.RecipeBridge::changedSinceGenerate);
        dev.modding.legacyconnector.core.pack.LegacyRecipeSync.watch(dev.modding.legacyconnector.v1_12_2.bridge.RecipeBridge1122::changedSinceGenerate);
        dev.modding.legacyconnector.v1_7_10.bridge.SameThings1710.register();
        dev.modding.legacyconnector.v1_12_2.bridge.SameThings1122.register();
        GeneratedPack.addRecipeContributor(dev.modding.legacyconnector.core.recipe.SameThings::contribute);

        game.addListener(EventPriority.HIGHEST, dev.modding.legacyconnector.v1_7_10.bridge.ItemBridge::onAttributeModifiers);
        dev.modding.legacyconnector.core.LevelReleases.register(game);
        dev.modding.legacyconnector.core.registry.RenamedIds.register(game);
        dev.modding.legacyconnector.core.WorldStateReset.register(game);
        dev.modding.legacyconnector.core.DimensionWeather.register(game);
        dev.modding.legacyconnector.core.pack.LegacyRecipeSync.register(game);
        EventBridge1710.register(game);
        dev.modding.legacyconnector.v1_7_10.bridge.ForgeEvents1710.register(game);
        dev.modding.legacyconnector.v1_7_10.bridge.DimensionPhysics1710.register(game);
        dev.modding.legacyconnector.v1_12_2.bridge.DimensionPhysics1122.register(game);
        dev.modding.legacyconnector.v1_7_10.compat.chromaticraft.ChromaDimensionBarriers.register(game);
        dev.modding.legacyconnector.v1_12_2.entity.Entities1122.register(game);
        dev.modding.legacyconnector.v1_12_2.bridge.FluidBridge1122.register(game);

        game.addListener((net.minecraftforge.event.server.ServerAboutToStartEvent e) -> dev.modding.legacyconnector.core.StackHolders.clearEncoderCache());
        dev.modding.legacyconnector.core.permission.NativePermissions.listen();
        game.addListener((net.minecraftforge.event.server.ServerAboutToStartEvent e) -> dev.modding.legacyconnector.core.NameMappings.addAliases(
                dev.modding.legacyconnector.core.NameMappings.Kind.BIOME, e.getServer().registryAccess().registryOrThrow(Registries.BIOME)));
        game.addListener((net.minecraftforge.event.server.ServerAboutToStartEvent e) -> dev.modding.legacyconnector.core.NameMappings.aliasRenamedSubtypes());
        game.addListener((net.minecraftforge.event.server.ServerStartedEvent e) -> {
            try {
                for (int id : legacyconnector.v1_7_10.net.minecraftforge.common.DimensionManager.mcc$modDimensions().keySet())
                    dev.modding.legacyconnector.v1_7_10.dimension.LegacyDimensions.id(id);
            } catch (Throwable t) {
                LOGGER.debug("legacy dimension names not decided", t);
            }
            try {
                dev.modding.legacyconnector.v1_7_10.bridge.ItemBridge.learnSubtypeNames();
            } catch (Throwable t) {
                LOGGER.debug("subtype names not learned", t);
            }
            dev.modding.legacyconnector.core.NameMappings.writeResolved(
                    net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve("legacyconnector").resolve("names.txt"));
        });
        game.addListener((net.minecraftforge.event.server.ServerStoppedEvent e) -> dev.modding.legacyconnector.core.StackHolders.clearEncoderCache());
        game.addListener((net.minecraftforge.event.server.ServerStoppedEvent e) -> {
            if (!e.getServer().isDedicatedServer()) return;
            Thread exit = new Thread(() -> {
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException ex) {
                    return;
                }
                StringBuilder names = new StringBuilder();
                for (Thread t : Thread.getAllStackTraces().keySet()) {
                    if (t.isAlive() && !t.isDaemon() && t != Thread.currentThread() && !t.getName().equals("main")) names.append(' ').append(t.getName());
                }
                LOGGER.info("The server has stopped and saved; exiting now. Threads that would have kept the JVM alive:{}", names);
                System.exit(0);
            }, "legacyconnector-exit");
            exit.setDaemon(true);
            exit.start();
        });

        dev.modding.legacyconnector.core.ConfigPacketSizes.register(game);
        dev.modding.legacyconnector.core.MixinSelfCheckHook.register(game);
        dev.modding.legacyconnector.core.DevConsoles.register(game);
        dev.modding.legacyconnector.core.TickProfile.register(game);
        dev.modding.legacyconnector.core.DimensionTour.register(game);

        int stopTicks = Flags.AUTOSTOP_TICKS.getInt(0);
        if (stopTicks > 0) {
            int[] ticks = {0};
            game.addListener((TickEvent.ServerTickEvent e) -> {
                if (e.phase != TickEvent.Phase.END) return;
                if (++ticks[0] != stopTicks) return;
                LOGGER.info("Test autostop after {} ticks: saving and stopping", stopTicks);
                long chunks = 0;
                for (var level : e.getServer().getAllLevels()) chunks += level.getChunkSource().getLoadedChunksCount();
                Runtime rt = Runtime.getRuntime();
                LOGGER.info("Before the stop: {} chunks loaded, heap {} MB used of {} MB", chunks, (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20);
                long start = System.nanoTime();
                e.getServer().halt(false);
                LOGGER.info("Stop requested in {} ms", (System.nanoTime() - start) / 1_000_000);
            });
        }
        dev.modding.legacyconnector.v1_7_10.bridge.ChestLootBridge1710.register(game);
        game.addListener(FuelBridge::onBurnTime);
        if (FMLEnvironment.dist.isClient()) EventBridge1710.registerClient(game);
    }
}
