package dev.modding.legacyconnector.v1_12_2;

import dev.modding.legacyconnector.core.flags.Flags;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.Loader;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.LoaderState;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.Mod;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.SidedProxy;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLConstructionEvent;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLEvent;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLInitializationEvent;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLLoadCompleteEvent;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.forgespi.language.ModFileScanData;
import dev.modding.legacyconnector.core.LegacyModRecord;
import dev.modding.legacyconnector.core.LegacyMods;
import dev.modding.legacyconnector.core.LegacyPlatform;
import org.objectweb.asm.Type;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 1.12.2 FML semantics: {@code @Mod} lifecycle handlers, instance/proxy/metadata injection. */
public final class Platform1122 implements LegacyPlatform {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/1.12.2");
    private static final String SIDED_PROXY = Type.getDescriptor(SidedProxy.class);

    static {
        dev.modding.legacyconnector.core.synth.Synth.addStaticResolver(dev.modding.legacyconnector.v1_12_2.bridge.Vanilla1122::resolveStatic);
        dev.modding.legacyconnector.v1_12_2.bridge.Vanilla1122.registerStaticMethods();
        dev.modding.legacyconnector.v1_12_2.bridge.SynthMethods1122.register();
        dev.modding.legacyconnector.compat.Compat1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.SynthItems1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.SynthBlocks1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.RuntimeApis1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.BlockFaces1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.World1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.ClientRegistrations1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.GeneratorOptions1122.register();
        registerServerLifecycle();
        dev.modding.legacyconnector.v1_12_2.dimension.Dimensions1122.registerSelfTest();
        dev.modding.legacyconnector.v1_12_2.bridge.EventBridge1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.Loot1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.LootTables1122.register();
        dev.modding.legacyconnector.v1_12_2.advancement.Advancements1122.register();
        dev.modding.legacyconnector.core.ArrivalUnstick.register();
        dev.modding.legacyconnector.v1_12_2.bridge.WorldEventsW1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.WorldSynth1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.CommonSynth1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.LegacyBiomeClimate1122.register();
        dev.modding.legacyconnector.v1_12_2.bridge.Spawns1122.register();
        dev.modding.legacyconnector.v1_12_2.entity.ModAttributeSync1122.install();
        dev.modding.legacyconnector.v1_12_2.advancement.AdvancementDisplays1122.install();
        dev.modding.legacyconnector.core.FarChunks.install();
        dev.modding.legacyconnector.v1_12_2.bridge.RecipeTransfer1122.install();
    }

    /** The modern server's lifecycle as FML's server events, sent to every 1.12.2 mod's {@code @Mod.EventHandler} methods. */
    private static void registerServerLifecycle() {
        var bus = net.minecraftforge.common.MinecraftForge.EVENT_BUS;
        var legacyServer = legacyconnector.v1_12_2.net.minecraft.server.MinecraftServer.mcc$instance();
        bus.addListener((net.minecraftforge.event.server.ServerAboutToStartEvent e) -> {
            if ((Object) legacyServer instanceof legacyconnector.v1_12_2.net.minecraft.server.integrated.IntegratedServer integrated) {
                try {
                    integrated.mcc$captureSettings(e.getServer());
                } catch (RuntimeException | LinkageError ex) {
                    LOG.warn("Could not read the world settings for 1.12.2 mods: {}", ex.toString());
                }
            }
            dispatchAll(LoaderState.SERVER_ABOUT_TO_START, () -> new legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent(legacyServer));
        });
        bus.addListener((net.minecraftforge.event.server.ServerStartingEvent e) -> dispatchAll(LoaderState.SERVER_STARTING,
                () -> new legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLServerStartingEvent(legacyServer)));
        bus.addListener((net.minecraftforge.event.server.ServerStartedEvent e) -> dispatchAll(LoaderState.SERVER_STARTED,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLServerStartedEvent::new));
        bus.addListener((net.minecraftforge.event.server.ServerStoppingEvent e) -> dispatchAll(LoaderState.SERVER_STOPPING,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLServerStoppingEvent::new));
        bus.addListener((net.minecraftforge.event.server.ServerStoppedEvent e) -> dispatchAll(LoaderState.SERVER_STOPPED,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLServerStoppedEvent::new));
    }

    private static void dispatchAll(LoaderState state, java.util.function.Supplier<FMLEvent> event) {
        boolean any = false;
        for (LegacyModRecord mod : LegacyMods.ordered()) {
            if (!"1.12.2".equals(mod.version) || mod.instance == null || !(mod.platformData instanceof LegacyModContainer1122)) continue;
            if (!any) {
                Loader.mcc$setState(state);
                any = true;
            }
            try {
                dispatch(mod, event.get());
            } catch (Exception | LinkageError e) {
                LOG.error("{} failed handling a server lifecycle event", mod.legacyId, e);
            }
        }
        if (any && state == LoaderState.SERVER_STOPPED) Loader.mcc$setState(LoaderState.AVAILABLE);
    }

    @Override
    public dev.modding.legacyconnector.core.MissingContent.Lane missingContent() {
        return new dev.modding.legacyconnector.v1_12_2.bridge.MissingContent1122(event -> {
            for (LegacyModRecord mod : LegacyMods.ordered()) {
                if (!"1.12.2".equals(mod.version) || mod.instance == null || !(mod.platformData instanceof LegacyModContainer1122 container)) continue;
                event.applyModContainer(container);
                try {
                    dispatch(mod, event);
                } catch (Exception | LinkageError e) {
                    LOG.error("{} failed handling the missing names of a world", mod.legacyId, e);
                }
            }
        }, event -> {
            try {
                post(event);
            } catch (RuntimeException | LinkageError e) {
                LOG.error("A 1.12.2 mod failed handling the missing names of a world", e);
            }
        });
    }

    @Override
    public String version() {
        return "1.12.2";
    }

    @Override
    public void construct(LegacyModRecord mod) throws Exception {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        dev.modding.legacyconnector.v1_12_2.bridge.CoreModPlugins1122.runAll(loader);
        // FML sends the construction boundary once before constructing individual mods. Legacy
        // lifecycle mixins inspect its class loader and complete annotation index at this point.
        if (Loader.instance().getLoaderState() != LoaderState.CONSTRUCTING) {
            Loader.mcc$distributeState(LoaderState.CONSTRUCTING, Loader.instance().getModClassLoader(),
                    legacyconnector.v1_12_2.net.minecraftforge.fml.common.discovery.ASMDataTable.mcc$get(),
                    reverseRequiredDependencies());
        }
        Loader.mcc$loadApiPackages(loader);
        LegacyModContainer1122 container = new LegacyModContainer1122(mod);
        mod.platformData = container;
        // the active container is set before the mod class loads: static initializers ask FML which mod they belong to
        LegacyModContainer1122.setActive(container);
        try {
            // FML's Scala adapter (OpenComputers): an `object` mod is the singleton Foo$.MODULE$, and its handlers live on Foo$
            Class<?> scalaModule;
            try {
                scalaModule = Class.forName(mod.mainClassName + "$", false, loader);
                scalaModule.getField("MODULE$");
            } catch (ClassNotFoundException | NoSuchFieldException e) {
                scalaModule = null;
            }
            if (scalaModule != null) {
                mod.mainClass = scalaModule;
                mod.instance = scalaModule.getField("MODULE$").get(null);
            } else {
                mod.mainClass = Class.forName(mod.mainClassName, true, loader);
                mod.instance = LegacyModInstances1122.create(mod.mainClass);
            }
            injectInstanceAndMetadata(mod, container);
            injectProxies(mod, loader);
            registerSubscribers(mod, loader);
            registerConfigs(mod, loader);
            injectCapabilities(mod, loader);
        } finally {
            LegacyModContainer1122.setActive(null);
        }
        dispatch(mod, new FMLConstructionEvent());
        if (FMLEnvironment.dist.isClient()) dev.modding.legacyconnector.v1_12_2.client.ConfigScreens1122.register(mod);
    }

    /** Forge's construction payload indexes required dependencies by dependency id. */
    private static com.google.common.collect.ListMultimap<String, String> reverseRequiredDependencies() {
        var reverse = com.google.common.collect.ArrayListMultimap.<String, String>create();
        for (LegacyModRecord mod : LegacyMods.ordered()) {
            if (!"1.12.2".equals(mod.version)) continue;
            for (String part : mod.dependencies().split(";")) {
                int colon = part.indexOf(':');
                if (colon < 0 || !part.substring(0, colon).trim().startsWith("required-")) continue;
                String target = part.substring(colon + 1).trim();
                int at = target.indexOf('@');
                if (at >= 0) target = target.substring(0, at).trim();
                if (!target.isEmpty() && !target.equals("*")) reverse.put(target, mod.legacyId);
            }
        }
        return reverse;
    }

    private static void injectInstanceAndMetadata(LegacyModRecord mod, LegacyModContainer1122 container) throws IllegalAccessException {
        for (Field f : mod.mainClass.getDeclaredFields()) {
            Mod.Instance inst = f.getAnnotation(Mod.Instance.class);
            Mod.Metadata meta = f.getAnnotation(Mod.Metadata.class);
            if (inst == null && meta == null) continue;
            f.setAccessible(true);
            Object target = Modifier.isStatic(f.getModifiers()) ? null : mod.instance;
            if (inst != null) {
                Object value = mod.instance;
                if (!inst.value().isEmpty() && !inst.value().equals(mod.legacyId)) {
                    LegacyModRecord other = LegacyMods.byLegacyId(inst.value(), mod.version);
                    value = other == null ? null : other.instance;
                }
                if (value != null && f.getType().isInstance(value)) f.set(target, value);
            }
            if (meta != null) f.set(target, container.getMetadata());
        }
    }

    /** @SidedProxy may sit on any class of the mod; FML found them through its annotation scan, as we do. */
    private static final java.util.Set<String> INJECTED_PROXIES = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void injectProxies(LegacyModRecord mod, ClassLoader loader) throws Exception {
        List<ModFileScanData.AnnotationData> found = new ArrayList<>();
        var scan = mod.container.getModInfo().getOwningFile().getFile().getScanResult();
        if (scan != null) {
            for (var a : scan.getAnnotations()) if (a.annotationType().getDescriptor().equals(SIDED_PROXY)) found.add(a);
        }
        boolean client = FMLEnvironment.dist.isClient();
        List<String[]> targets = new ArrayList<>();
        for (var a : found) targets.add(new String[] {a.clazz().getClassName(), a.memberName()});
        // the mod class can live outside the mod's own jar (a package several jars carry is merged into one shared jar), where its scan
        // does not reach: its own @SidedProxy fields are read from the class
        Class<?> main = mod.instance != null ? mod.instance.getClass() : mod.mainClass;
        if (main != null) {
            for (Field f : main.getDeclaredFields()) {
                if (!f.isAnnotationPresent(SidedProxy.class)) continue;
                boolean known = false;
                for (String[] t : targets) known |= t[0].equals(main.getName()) && t[1].equals(f.getName());
                if (!known) targets.add(new String[] {main.getName(), f.getName()});
            }
        }
        for (var t : targets) {
            Class<?> owner;
            try {
                owner = Class.forName(t[0], true, loader);
            } catch (ClassNotFoundException | LinkageError e) {
                continue;
            }
            Field f = owner.getDeclaredField(t[1]);
            SidedProxy sp = f.getAnnotation(SidedProxy.class);
            if (sp == null) continue;
            if (!sp.modId().isEmpty() && !sp.modId().equals(mod.legacyId)) continue;
            // a jar holding several mods (Tesla Core Lib: teslacorelib + teslacorelib_registries) must not replace the proxy the first one
            // already constructed with a fresh instance that never got the construction event
            if (!INJECTED_PROXIES.add(t[0] + "#" + t[1])) continue;
            String cls = client ? sp.clientSide() : sp.serverSide();
            if (cls.isEmpty()) {
                // Forge's default: the nested ClientProxy / ServerProxy class of the field type
                // (RTG: the field has an abstract type, RTG$RTGProxy, and its ClientProxy/ServerProxy are nested in the class holding the field)
                String suffix = client ? "$ClientProxy" : "$ServerProxy";
                cls = f.getType().getName();
                for (String nested : new String[] {f.getType().getName() + suffix, owner.getName() + suffix}) {
                    try {
                        Class.forName(nested, false, loader);
                        cls = nested;
                        break;
                    } catch (ClassNotFoundException | LinkageError e) {
                        // try the next candidate
                    }
                }
            }
            Object proxy;
            try {
                var c = Class.forName(cls, true, loader).getDeclaredConstructor();
                c.setAccessible(true);
                proxy = c.newInstance();
            } catch (ClassNotFoundException e) {
                LOG.error("{}: proxy class {} not found", mod.legacyId, cls);
                continue;
            } catch (ReflectiveOperationException | LinkageError e) {
                LOG.error("{}: the proxy {} could not be created ({}): {}", mod.legacyId, cls, e.getClass().getSimpleName(),
                        java.lang.reflect.Modifier.isAbstract(Class.forName(cls, false, loader).getModifiers()) ? "it is abstract" : String.valueOf(e.getMessage()));
                continue;
            }
            f.setAccessible(true);
            f.set(Modifier.isStatic(f.getModifiers()) ? null : mod.instance, proxy);
        }
    }

    /** {@code @CapabilityInject} fields and methods wait in the manager until their capability type is registered. */
    private static void injectCapabilities(LegacyModRecord mod, ClassLoader loader) {
        var scan = mod.container.getModInfo().getOwningFile().getFile().getScanResult();
        if (scan == null) return;
        String desc = Type.getDescriptor(legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.CapabilityInject.class);
        for (var a : scan.getAnnotations()) {
            if (!a.annotationType().getDescriptor().equals(desc)) continue;
            try {
                Class<?> owner = Class.forName(a.clazz().getClassName(), false, loader);
                String member = a.memberName();
                java.lang.reflect.Member target = null;
                if (member.contains("(")) {
                    for (Method m : owner.getDeclaredMethods()) if ((m.getName() + Type.getMethodDescriptor(m)).equals(member)) target = m;
                } else {
                    target = owner.getDeclaredField(member);
                }
                // the capability type may be a class of an absent mod: read its name from the scan data instead of loading it
                Object value = a.annotationData().get("value");
                if (target != null && value instanceof Type t) {
                    legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.CapabilityManager.INSTANCE.mcc$addInjection(t.getClassName(), target);
                }
            } catch (ReflectiveOperationException | LinkageError e) {
                LOG.warn("{}: cannot prepare the capability injection {}: {}", mod.legacyId, a.memberName(), e.toString());
            }
        }
    }

    /** FML also scanned addon and shared-library classes, which have no mod-file scan of their own. */
    private static void injectLibraryCapabilities(ClassLoader loader) {
        var table = legacyconnector.v1_12_2.net.minecraftforge.fml.common.discovery.ASMDataTable.mcc$get();
        String annotation = legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.CapabilityInject.class.getName();
        for (var a : table.getAll(annotation)) {
            try {
                Class<?> owner = Class.forName(a.getClassName(), false, loader);
                String member = a.getObjectName();
                java.lang.reflect.Member target = null;
                if (member.contains("(")) {
                    for (Method m : owner.getDeclaredMethods()) if ((m.getName() + Type.getMethodDescriptor(m)).equals(member)) target = m;
                } else {
                    target = owner.getDeclaredField(member);
                }
                Object value = a.getAnnotationInfo().get("value");
                if (target != null && value instanceof Type t)
                    legacyconnector.v1_12_2.net.minecraftforge.common.capabilities.CapabilityManager.INSTANCE.mcc$addInjection(t.getClassName(), target);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                LOG.warn("Cannot prepare capability injection {}.{}: {}", a.getClassName(), a.getObjectName(), e.toString());
            }
        }
    }

    /** {@code @Config} classes: their static fields are filled from the config file before preInit. */
    private static void registerConfigs(LegacyModRecord mod, ClassLoader loader) {
        var scan = mod.container.getModInfo().getOwningFile().getFile().getScanResult();
        if (scan == null) return;
        String desc = Type.getDescriptor(legacyconnector.v1_12_2.net.minecraftforge.common.config.Config.class);
        for (var a : scan.getAnnotations()) {
            if (!a.annotationType().getDescriptor().equals(desc)) continue;
            try {
                legacyconnector.v1_12_2.net.minecraftforge.common.config.ConfigManager.mcc$register(Class.forName(a.clazz().getClassName(), false, loader));
            } catch (ClassNotFoundException | LinkageError e) {
                LOG.warn("{}: cannot read the config class {}: {}", mod.legacyId, a.clazz().getClassName(), e.toString());
            }
        }
    }

    /** {@code @Mod.EventBusSubscriber} classes: their static handlers go on the Forge bus when the mod is constructed. */
    private static void registerSubscribers(LegacyModRecord mod, ClassLoader loader) {
        var scan = mod.container.getModInfo().getOwningFile().getFile().getScanResult();
        if (scan == null) return;
        String desc = Type.getDescriptor(Mod.EventBusSubscriber.class);
        boolean client = FMLEnvironment.dist.isClient();
        for (var a : scan.getAnnotations()) {
            if (!a.annotationType().getDescriptor().equals(desc)) continue;
            try {
                Class<?> cls = Class.forName(a.clazz().getClassName(), false, loader);
                Mod.EventBusSubscriber sub = cls.getAnnotation(Mod.EventBusSubscriber.class);
                if (sub == null || !SubscriberOwnership1122.belongsToMod(sub.modid(), mod.legacyId)) continue;
                boolean match = false;
                for (var side : sub.value()) match |= client ? side == legacyconnector.v1_12_2.net.minecraftforge.fml.relauncher.Side.CLIENT
                        : side == legacyconnector.v1_12_2.net.minecraftforge.fml.relauncher.Side.SERVER;
                if (match) legacyconnector.v1_12_2.net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(cls);
            } catch (ClassNotFoundException | LinkageError e) {
                LOG.warn("{}: cannot register the event subscriber {}: {}", mod.legacyId, a.clazz().getClassName(), e.toString());
            }
        }
    }

    /** Invokes every {@code @Mod.EventHandler} method of the mod whose parameter accepts {@code event}. */
    private static void dispatch(LegacyModRecord mod, FMLEvent event) throws Exception {
        LegacyModContainer1122 container = (LegacyModContainer1122) mod.platformData;
        LegacyModContainer1122.setActive(container);
        try {
            try {
                dev.modding.legacyconnector.core.SafeLog.repairAfter("the code before 1.12.2 registry event " + event.getClass().getSimpleName());
                container.mcc$bus().post(event);
            } catch (RuntimeException | LinkageError e) {
                dev.modding.legacyconnector.core.SafeLog.repairAfter(mod.legacyId + " (container bus " + event.getClass().getSimpleName() + ")");
                LOG.warn("{}: a lifecycle listener on the container bus failed for {}: {}", mod.legacyId, event.getClass().getSimpleName(), e.toString());
            }
            for (Method m : LifecycleHandlers1122.of(mod.mainClass, FMLEnvironment.dist.isClient())) {
                if (m.getParameterTypes()[0].isInstance(event)) {
                    m.setAccessible(true);
                    dev.modding.legacyconnector.core.SafeLog.repairAfter("the code before " + mod.legacyId + "'s " + event.getClass().getSimpleName());
                    try {
                        m.invoke(Modifier.isStatic(m.getModifiers()) ? null : mod.instance, event);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        dev.modding.legacyconnector.core.SafeLog.repairAfter(mod.legacyId + " (" + event.getClass().getSimpleName() + ")");
                        throw e.getCause() instanceof Exception ex ? ex : new RuntimeException(e.getCause());
                    } finally {
                        dev.modding.legacyconnector.core.SafeLog.repairAfter(mod.legacyId + " (" + event.getClass().getSimpleName() + ")");
                    }
                }
            }
            // handlers other mods added to the container's table (FMLModContainer.eventMethods)
            for (var e : new ArrayList<>(container.mcc$eventMethods().entries())) {
                if (!e.getKey().isInstance(event)) continue;
                Method m = e.getValue();
                m.setAccessible(true);
                dev.modding.legacyconnector.core.SafeLog.repairAfter("the code before " + mod.legacyId + "'s " + event.getClass().getSimpleName());
                try {
                    m.invoke(Modifier.isStatic(m.getModifiers()) ? null : mod.instance, event);
                } catch (java.lang.reflect.InvocationTargetException ex) {
                    dev.modding.legacyconnector.core.SafeLog.repairAfter(mod.legacyId + " (" + event.getClass().getSimpleName() + ")");
                    throw ex.getCause() instanceof Exception cause ? cause : new RuntimeException(ex.getCause());
                } finally {
                    dev.modding.legacyconnector.core.SafeLog.repairAfter(mod.legacyId + " (" + event.getClass().getSimpleName() + ")");
                }
            }
        } finally {
            dev.modding.legacyconnector.core.SafeLog.repairAfter("1.12.2 event " + event.getClass().getSimpleName());
            LegacyModContainer1122.setActive(null);
        }
    }

    /** The capabilities Forge itself registers exist before any mod's preInit. */
    @Override
    public void beforePreInit() {
        Loader.mcc$buildPackageOwners();
        injectLibraryCapabilities(Thread.currentThread().getContextClassLoader());
        // Forge populated the vanilla registries before mods indexed them during preInit.
        // the 1.12 sound registry in its original order (numeric ids), before any mod registers its own
        try {
            dev.modding.legacyconnector.v1_12_2.bridge.Registries1122R.initializeVanillaSoundEvents();
        } catch (Throwable t) {
            LOG.error("Could not populate the vanilla sound registry", t);
        }
        dev.modding.legacyconnector.v1_12_2.bridge.Vanilla1122.ensureLoaded();
        dev.modding.legacyconnector.v1_12_2.entity.Hosts1122.registerFallbacks();
        dev.modding.legacyconnector.compat.groovyscript.GroovyScript1122Compat.prepareLegacyDecompiler();
        dev.modding.legacyconnector.compat.Compat1122.beforePreInit();
        legacyconnector.v1_12_2.net.minecraftforge.fluids.capability.CapabilityFluidHandler.register();
        legacyconnector.v1_12_2.net.minecraftforge.items.CapabilityItemHandler.register();
        legacyconnector.v1_12_2.net.minecraftforge.energy.CapabilityEnergy.register();
        // Baubles' capabilities exist before any mod's @CapabilityInject for them is resolved (only with Curios: the Baubles bridge)
        if (dev.modding.legacyconnector.core.NativeMods.isLoaded("curios")) legacyconnector.v1_12_2.baubles.api.cap.BaublesCapabilities.mcc$init();
        // Patchouli's guide book is a modern item 1.12 recipes and loot name
        if (dev.modding.legacyconnector.compat.patchouli.PatchouliBooks1122.active()) dev.modding.legacyconnector.compat.patchouli.PatchouliBooks1122.registerBridge();
        syncConfigs();
        // mods create their own registries here, before any preInit (EnderIO needs its mod object registry then)
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.NewRegistry());
        Loader.mcc$distributeState(LoaderState.PREINITIALIZATION, legacyconnector.v1_12_2.net.minecraftforge.fml.common.discovery.ASMDataTable.mcc$get(), Loader.instance().getConfigDir());
    }

    /**
     * The {@code @Config} classes of all mods. Forge syncs them while it constructs a mod, so they are loaded and filled when it posts NewRegistry: a mod may set
     * up content in such a class and read it in a NewRegistry handler. Here it waits for the vanilla registries, which such a class may read.
     */
    private static void syncConfigs() {
        for (LegacyModRecord mod : LegacyMods.ordered()) {
            if (!"1.12.2".equals(mod.version) || dev.modding.legacyconnector.core.LegacyLifecycle.hasFailed(mod)
                    || !(mod.platformData instanceof LegacyModContainer1122 container)) continue;
            LegacyModContainer1122.setActive(container);
            try {
                legacyconnector.v1_12_2.net.minecraftforge.common.config.ConfigManager.sync(mod.legacyId, legacyconnector.v1_12_2.net.minecraftforge.common.config.Config.Type.INSTANCE);
            } finally {
                LegacyModContainer1122.setActive(null);
            }
        }
    }

    private static boolean fillsInstalled;

    /** What add-ons of this version need of a mod whose older version serves them, before the first mod's preInit. */
    private static synchronized void installFills() {
        if (fillsInstalled) return;
        fillsInstalled = true;
        dev.modding.legacyconnector.core.crossversion.CrossFills.install("1.12.2");
    }

    @Override
    public void preInit(LegacyModRecord mod) throws Exception {
        installFills();
        var event = new FMLPreInitializationEvent(mod);
        java.io.File own = new java.io.File(new java.io.File(Loader.instance().getConfigDir(), "1.12.2"), mod.legacyId);
        // a mod that once found the shared file unreadable keeps its own folder, so its settings are never overwritten or lost
        if (new java.io.File(own, ".legacyconnector-own-config").isFile()) event.mcc$useConfigDir(own);
        try {
            dispatch(mod, event);
        } catch (Exception e) {
            if (event.mcc$hasConfigDir() || !configParseFailure(e)) throw e;
            // The config folder is shared by every legacy version: a file of the same name that a mod of another Minecraft version wrote
            // (CodeChickenLib 1.7.10's codechickenlib.cfg for the 1.12.2 library) cannot be read by this one. The file stays as it is; this
            // mod gets config/1.12.2/<id>/ from now on.
            LOG.warn("{}: a configuration file in the shared config folder could not be read ({}); using {} for this mod from now on", mod.legacyId, rootMessage(e), own);
            own.mkdirs();
            try {
                java.nio.file.Files.writeString(new java.io.File(own, ".legacyconnector-own-config").toPath(), "config folder of " + mod.legacyId + " (1.12.2)\n");
            } catch (java.io.IOException io) {
                LOG.warn("{}: cannot mark {}: {}", mod.legacyId, own, io.toString());
            }
            var retry = new FMLPreInitializationEvent(mod);
            retry.mcc$useConfigDir(own);
            dispatch(mod, retry);
        }
        if (dev.modding.legacyconnector.core.flags.Flags.DEBUG_ASM.get() != null
                && mod.platformData instanceof LegacyModContainer1122 container) {
            try {
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.discovery.ASMDataTable.mcc$get().mcc$debugFields(container);
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Cannot inspect annotation fields for {}: {}", mod.legacyId, e.toString());
            }
        }
    }

    private static boolean configParseFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String n = t.getClass().getName().toLowerCase(java.util.Locale.ROOT), m = String.valueOf(t.getMessage()).toLowerCase(java.util.Locale.ROOT);
            if (n.contains("config") && (n.contains("exception") || n.contains("error")) && (m.contains("pars") || n.contains("pars") || m.contains("invalid"))) return true;
            if (t.getCause() == t) break;
        }
        return false;
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        return t.toString();
    }

    @Override
    public void init(LegacyModRecord mod) throws Exception {
        Loader.mcc$distributeState(LoaderState.INITIALIZATION);
        dispatch(mod, new FMLInitializationEvent());
    }

    @Override
    public void interMod(LegacyModRecord mod) throws Exception {
        Loader.mcc$setState(LoaderState.INITIALIZATION);
        // IMC is delivered after every mod's init and before any postInit
        var messages = legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLInterModComms.mcc$drain(mod.legacyId);
        if (!messages.isEmpty()) dispatch(mod, new legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLInterModComms.IMCEvent(messages));
    }

    @Override
    public void lateInterMod(LegacyModRecord mod) throws Exception {
        var messages = legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLInterModComms.mcc$drain(mod.legacyId);
        if (!messages.isEmpty()) dispatch(mod, new legacyconnector.v1_12_2.net.minecraftforge.fml.common.event.FMLInterModComms.IMCEvent(messages));
    }

    @Override
    public void coreModPhase(String phase) {
        if ("postInit".equals(phase)) {
            injectItemStackHolders(); // Forge reinjects after IMC, before postInit
            Loader.mcc$distributeState(LoaderState.POSTINITIALIZATION);
        }
    }

    @Override
    public void postInit(LegacyModRecord mod) throws Exception {
        dispatch(mod, new FMLPostInitializationEvent());
    }

    /** Forge 1.12 posted the registry events after preInit: blocks first, then items (item blocks look their block up). */
    @Override
    public void registryEvents() {
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(
                dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.BLOCKS));
        injectObjectHolders(); // Forge fills the holders after each registry event: item registration reads block holders
        java.util.Set<String> blocksMissingForItems = new java.util.TreeSet<>(MISSING_BLOCK_HOLDERS);
        // Forge registers the enabled universal bucket during the item registry event.
        dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.registerForgeBucket();
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(
                dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.ITEMS));
        injectObjectHolders(); // later registry events (recipes) read the holders
        dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.flushPendingBlockItems(); // an ItemBlock whose block came after its item is registered now
        // Forge 1.12 posted the other registries sorted by name and filled the object holders after each one: Vampirism's skills
        // (vampirism:skills) are built from the actions registered before them (vampirism:actions) through holder fields; and a
        // mod registry named before "minecraft:" (bloodmagic:blood_orbs) is complete before the recipes event reads its holders
        var customs = new java.util.ArrayList<>(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.customRegistries());
        customs.sort(java.util.Comparator.comparing(r -> {
            var name = dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.customName(r);
            return name == null ? "~" : name.toString().toLowerCase(java.util.Locale.ROOT);
        }));
        java.util.List<dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.Reg<?>> early = new java.util.ArrayList<>();
        java.util.List<dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.Reg<?>> late = new java.util.ArrayList<>();
        for (var custom : customs) {
            var name = dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.customName(custom);
            (name != null && name.toString().toLowerCase(java.util.Locale.ROOT).compareTo("minecraft:") < 0 ? early : late).add(custom);
        }
        for (var custom : early) postCustom(custom);
        // Forge sorts the remaining registries by name. Both must be populated before recipes: mods such as
        // CraftTweaker snapshot entity and biome definitions at the start of the recipe registry event.
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.BIOMES));
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.ENTITIES));
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.SOUND_EVENTS));

        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.POTIONS));
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.ENCHANTMENTS));
        injectObjectHolders(); // Forge posted the recipes event last, in init: recipe code reads the potion, sound and enchantment holders
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.RECIPES));
        // vanilla potion types are registry entries before any mod code runs (JSON recipe ingredients and constants name them)
        dev.modding.legacyconnector.v1_12_2.bridge.Registries1122R.registerVanillaPotionTypes();
        dev.modding.legacyconnector.v1_12_2.bridge.JsonRecipes1122.load(); // Forge then loaded each mod's assets/<mod>/recipes JSON
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register<>(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.DATA_SERIALIZERS));
        injectObjectHolders();
        // registries typed by classes only the synthesizer has; the events go out once the type is known
        dev.modding.legacyconnector.v1_12_2.bridge.Registries1122R.postSynthesized(Platform1122::post);
        for (var custom : late) postCustom(custom);
        if (FMLEnvironment.dist.isClient()) {
            post(new legacyconnector.v1_12_2.net.minecraftforge.client.event.ModelRegistryEvent());
            dev.modding.legacyconnector.v1_12_2.client.Client1122.earlyStitchPre();
        }
        MISSING_HOLDERS.clear();
        injectObjectHolders();
        if (!MISSING_HOLDERS.isEmpty()) LOG.warn("Object holders with nothing registered under their name: {}", MISSING_HOLDERS);
        // block holders the item registry event saw empty although the name exists by now: item blocks made from them got a null block
        blocksMissingForItems.removeAll(MISSING_HOLDERS);
        if (!blocksMissingForItems.isEmpty()) LOG.warn("Block holders still empty when the items were registered (their names came later): {}", blocksMissingForItems);
        injectItemStackHolders(); // Forge injects these after all registry events, before init
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void postCustom(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.Reg<?> custom) {
        if (custom.getRegistrySuperType() == null) return;
        injectObjectHolders();
        post(new legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register(custom));
        injectObjectHolders(); // Forge filled the holders right after the registry's event: the recipes event reads them
    }

    private static final java.util.Set<String> LOG_MODDED_HOLDERS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> MISMATCHED_HOLDERS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> MISSING_HOLDERS = new java.util.TreeSet<>();
    private static final java.util.Set<String> MISSING_BLOCK_HOLDERS = new java.util.TreeSet<>();

    /** Populate static stack holders from the active item registry, preserving metadata and SNBT. */
    private static void injectItemStackHolders() {
        int injected = 0;
        java.util.Set<Field> seen = new java.util.HashSet<>();
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        var table = legacyconnector.v1_12_2.net.minecraftforge.fml.common.discovery.ASMDataTable.mcc$get();
        String annotation = legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.GameRegistry.ItemStackHolder.class.getName();
        // The global FML scan also includes legacy classes moved to a shared game library, and
        // avoids visiting one translated file once for each mod container it declares.
        for (var a : table.getAll(annotation)) {
            try {
                Class<?> owner = Class.forName(a.getClassName(), false, loader);
                Field field = owner.getDeclaredField(a.getObjectName());
                if (!seen.add(field)) continue;
                var holder = field.getAnnotation(legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.GameRegistry.ItemStackHolder.class);
                if (holder == null || !Modifier.isStatic(field.getModifiers()) || field.getType() != legacyconnector.v1_12_2.net.minecraft.item.ItemStack.class) continue;
                var value = legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.GameRegistry.makeItemStack(holder.value(), holder.meta(), 1, holder.nbt());
                dev.modding.legacyconnector.core.StaticFields.set(field, value);
                injected++;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                LOG.warn("Cannot inject item stack holder {}.{}: {}", a.getClassName(), a.getObjectName(), e.toString());
            }
        }
        if (injected != 0) LOG.info("Injected {} legacy item stack holder(s)", injected);
    }

    /** {@code ObjectHolderRegistry.applyObjectHolders()}: mods refill their holders after registering late. */
    public static void applyObjectHolders() {
        injectObjectHolders();
    }

    /** {@code @GameRegistry.ObjectHolder} fields (and classes with a mod id) receive the registered block or item of their name. */
    private static void injectObjectHolders() {
        String desc = Type.getDescriptor(legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.GameRegistry.ObjectHolder.class);
        for (LegacyModRecord mod : LegacyMods.all()) {
            if (!"1.12.2".equals(mod.version) || mod.container == null) continue;
            var scan = mod.container.getModInfo().getOwningFile().getFile().getScanResult();
            if (scan == null) continue;
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            for (var a : scan.getAnnotations()) {
                if (!a.annotationType().getDescriptor().equals(desc)) continue;
                try {
                    Class<?> owner = Class.forName(a.clazz().getClassName(), false, loader);
                    String member = a.memberName();
                    if (member.equals(a.clazz().getClassName()) || member.isEmpty()) {
                        var holder = owner.getAnnotation(legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.GameRegistry.ObjectHolder.class);
                        if (holder == null) continue;
                        for (Field f : dev.modding.legacyconnector.core.HolderFields.ofClass(owner,
                                legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.GameRegistry.ObjectHolder.class)) {
                            holderField(f, holder.value() + ":" + f.getName().toLowerCase(java.util.Locale.ROOT));
                        }
                    } else {
                        Field f = owner.getDeclaredField(member);
                        var holder = f.getAnnotation(legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.GameRegistry.ObjectHolder.class);
                        if (holder != null) holderField(f, holder.value().contains(":") ? holder.value() : mod.legacyId + ":" + holder.value());
                    }
                } catch (ReflectiveOperationException | LinkageError e) {
                    LOG.warn("{}: cannot inject the object holder {}: {}", mod.legacyId, a.memberName(), e.toString());
                }
            }
        }
        // API libraries (an original jar beside its native successor): their holders name the native mod's content
        dev.modding.legacyconnector.v1_12_2.bridge.ApiLibraryHolders1122.inject();
    }

    /** The registry whose entry type the field type is or extends (a holder may be typed by the entry's own class), quietly null if none. */
    private static legacyconnector.v1_12_2.net.minecraftforge.registries.IForgeRegistry<?> registryFor(Class<?> type) {
        java.util.List<legacyconnector.v1_12_2.net.minecraftforge.registries.IForgeRegistry> all = new java.util.ArrayList<>();
        java.util.Collections.addAll(all, legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.ForgeRegistries.POTIONS,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.ForgeRegistries.ENCHANTMENTS,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.ForgeRegistries.SOUND_EVENTS,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.ForgeRegistries.BIOMES,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.ForgeRegistries.ENTITIES,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.ForgeRegistries.VILLAGER_PROFESSIONS,
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.registry.ForgeRegistries.POTION_TYPES,
                // TerraFirmaCraft reads its serializer back through a holder: without it every one of its animals failed to initialise
                dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.DATA_SERIALIZERS,
                dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.RECIPES);
        all.addAll(dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.customRegistries());
        for (var reg : all) {
            Class<?> superType = reg == null ? null : reg.getRegistrySuperType();
            if (superType != null && superType.isAssignableFrom(type)) return reg;
        }
        return null;
    }

    private static void holderField(Field f, String name) {
        var key = new legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation(name);
        Object value = null;
        if (legacyconnector.v1_12_2.net.minecraft.block.Block.class.isAssignableFrom(f.getType())) value = dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.BLOCKS.find(key);
        else if (legacyconnector.v1_12_2.net.minecraft.item.Item.class.isAssignableFrom(f.getType())) value = dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.ITEMS.getValue(key);
        else if (legacyconnector.v1_12_2.net.minecraftforge.registries.IForgeRegistryEntry.class.isAssignableFrom(f.getType())) {
            // any other registry, mods' own included (TerraFirmaCraft's Metal holders, read by its item registration)
            var reg = registryFor(f.getType());
            if (reg != null && reg.containsKey(key)) value = reg.getValue(key);
            else if (LOG_MODDED_HOLDERS.add(f.getDeclaringClass().getName() + "." + f.getName())) {
                // a mod's own registry entry (Vampirism's actions read by its skills): say why it stays null, once per field
                LOG.debug("Object holder {}.{} ({}): {} for {}", f.getDeclaringClass().getSimpleName(), f.getName(), name,
                        reg == null ? "no registry holds " + f.getType().getName() : "nothing registered in " + reg.getRegistrySuperType().getSimpleName(), key);
            }
        }
        if (value == null || !f.getType().isInstance(value)) {
            if (value == null && (legacyconnector.v1_12_2.net.minecraft.block.Block.class.isAssignableFrom(f.getType())
                    || legacyconnector.v1_12_2.net.minecraft.item.Item.class.isAssignableFrom(f.getType()))) MISSING_HOLDERS.add(name);
            if (value == null && legacyconnector.v1_12_2.net.minecraft.block.Block.class.isAssignableFrom(f.getType())) MISSING_BLOCK_HOLDERS.add(name);
            // found under the name, but not the field's type: the holder stays as it was (Forge 1.12 did the same); say why, once per field
            if (value != null && MISMATCHED_HOLDERS.add(f.getDeclaringClass().getName() + "." + f.getName())) LOG.warn(Holders1122.describeMismatch(f, name, value));
            return;
        }
        try {
            dev.modding.legacyconnector.core.StaticFields.set(f, value);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warn("Cannot inject {} into {}: {}", name, f, e.toString());
        }
    }


    static void post(legacyconnector.v1_12_2.net.minecraftforge.fml.common.eventhandler.Event event) {
        legacyconnector.v1_12_2.net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(event);
        if (event instanceof legacyconnector.v1_12_2.net.minecraftforge.event.RegistryEvent.Register) {
            dev.modding.legacyconnector.v1_12_2.bridge.CoreLibRegistry1122.afterRegistryEvent(event);
        }
    }

    @Override
    public void afterPostInit() {
        Loader.mcc$distributeState(LoaderState.AVAILABLE);
        legacyconnector.v1_12_2.net.minecraft.world.biome.Biome.mcc$registerNumbered(); // 1.8 biomes, registered by number only
        legacyconnector.v1_12_2.net.minecraft.stats.StatList.mcc$fillArrays(dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.modItems());
        dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.completeSubtypes(); // mods' own registries are filled by now
        dev.modding.legacyconnector.v1_12_2.bridge.SubtypeBlocks1122.register(); // ore blocks whose subtypes need different block tags: one block each
        dev.modding.legacyconnector.v1_12_2.bridge.TwinOres1122.register(); // the ore dictionary is complete by now
        dev.modding.legacyconnector.v1_12_2.bridge.SubtypeBlocks1122.finish();
        dev.modding.legacyconnector.v1_12_2.bridge.Enchantments1122.register();
        // multiblocks the mods made in preInit (before their blocks were modern blocks) go to the modern Patchouli now
        if (dev.modding.legacyconnector.compat.patchouli.PatchouliBooks1122.active()) dev.modding.legacyconnector.compat.patchouli.PatchouliApi1122.flush();
        PlacementSelfTest1122.register();
        dev.modding.legacyconnector.compat.top.TopSelfTest1122.register();
        OracleSelfTest1122.register();
        dev.modding.legacyconnector.compat.Compat1122.beforeFluids();
        dev.modding.legacyconnector.v1_12_2.bridge.FluidBridge1122.register();
        dev.modding.legacyconnector.compat.Compat1122.afterFluids();
        dev.modding.legacyconnector.v1_12_2.bridge.TileEntityBridge1122.registerType();
        if (dev.modding.legacyconnector.core.NativeMods.isLoaded("curios")) dev.modding.legacyconnector.compat.curios.CuriosBaubles1122.registerItems();
        dev.modding.legacyconnector.compat.waila.Waila1122.processPlugins();
        dev.modding.legacyconnector.compat.top.TopBridge1122.processRegistrations();
        java.util.Map<String, int[]> perMod = new java.util.TreeMap<>();
        for (var item : dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.modItems()) {
            var name = item.getRegistryName();
            if (name != null) perMod.computeIfAbsent(name.getNamespace(), k -> new int[2])[0]++;
        }
        for (var block : dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.BLOCKS.getValues()) {
            var name = block.getRegistryName();
            if (name != null && block.mcc$modern != null && !"minecraft".equals(name.getNamespace())) perMod.computeIfAbsent(name.getNamespace(), k -> new int[2])[1]++;
        }
        StringBuilder sb = new StringBuilder();
        perMod.forEach((k, v) -> sb.append(' ').append(k).append('=').append(v[0]).append('/').append(v[1]));
        LOG.info("1.12.2 items/blocks per mod:{}", sb);
        String unlisted = dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.unlistedSummary();
        if (!unlisted.isEmpty()) LOG.info("1.12.2 block subtypes no creative tab lists, registered as items:{}", unlisted);
        String dbg = Flags.DEBUG_ITEMS.get();
        if (dbg != null) {
            StringBuilder ids = new StringBuilder();
            for (var item : dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.modItems()) {
                var name = item.getRegistryName();
                if (name != null && name.getNamespace().equals(dbg)) ids.append(' ').append(name.getPath());
            }
            LOG.info("1.12.2 items of {}:{}", dbg, ids);
        }
        LOG.info("1.12.2 content registered: {} blocks, {} items, {} recipes, {} fluids, {} ore dictionary names",
                dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.modItems().stream().filter(i -> i instanceof legacyconnector.v1_12_2.net.minecraft.item.ItemBlock).count(),
                dev.modding.legacyconnector.v1_12_2.bridge.ItemBridge1122.modItems().size(),
                dev.modding.legacyconnector.v1_12_2.bridge.Registries1122.RECIPES.getValues().size(),
                legacyconnector.v1_12_2.net.minecraftforge.fluids.FluidRegistry.getRegisteredFluids().size(),
                legacyconnector.v1_12_2.net.minecraftforge.oredict.OreDictionary.getOreNames().length);
        dev.modding.legacyconnector.v1_12_2.bridge.CreativeTabBridge1122.registerTabs();
        dev.modding.legacyconnector.v1_12_2.bridge.LegacyWorldPresets1122.registerNames();
    }

    @Override
    public void loadComplete(LegacyModRecord mod) throws Exception {
        dispatch(mod, new FMLLoadCompleteEvent());
    }
}
