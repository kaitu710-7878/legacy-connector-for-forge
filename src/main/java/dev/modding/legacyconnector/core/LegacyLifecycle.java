package dev.modding.legacyconnector.core;

import dev.modding.legacyconnector.core.flags.Flags;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.registries.GameData;
import net.minecraftforge.registries.RegisterEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Maps the legacy FML lifecycle onto NeoForge's.
 *
 * <pre>
 * legacy (1.7.10 / 1.12.2)                 NeoForge 1.21.1
 * ---------------------------------------  ---------------------------------------------------------------
 * construction (sequential)                last RegisterEvent - registries are still unfrozen, so legacy code
 * preInit                                  may construct and register blocks/items/entities imperatively,
 * [1.12] RegistryEvent.Register&lt;T&gt;         exactly like it did on the old FML
 * init
 * postInit
 * loadComplete / IMC                       FMLCommonSetupEvent (main thread via enqueueWork)
 * </pre>
 *
 * <p>A hosted mod whose classes native 1.21.1 mods call (the loader's {@code legacyconnector.nativeCalled}) runs its postInit and loadComplete
 * later, in {@code InterModEnqueueEvent}'s work queue: after every mod's common setup, where native mods register with the library as its
 * 1.21.1 release allows (an API that closes registration at postInit, such as a driver registry, still takes them). What such a mod registers
 * in postInit comes after the registries are frozen and is left out, counted as {@code late_registration} in the problems report.
 */
public final class LegacyLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger("Legacy Connector");
    private static volatile boolean registrationOpen;
    private static boolean ran;
    private static final java.util.concurrent.atomic.AtomicBoolean LOAD_COMPLETE_STARTED = new java.util.concurrent.atomic.AtomicBoolean();
    private static final Map<LegacyModRecord, Throwable> FAILED = new LinkedHashMap<>();

    private LegacyLifecycle() {}

    public static boolean isRegistrationOpen() {
        return registrationOpen;
    }

    public static Map<LegacyModRecord, Throwable> failures() {
        if (CLIENT_ONLY.isEmpty()) return FAILED;
        Map<LegacyModRecord, Throwable> real = new LinkedHashMap<>(FAILED);
        real.keySet().removeAll(CLIENT_ONLY);
        return real;
    }

    /** True when the mod failed in a loading phase: it is disabled, so the server lifecycle must not dispatch to it either. */
    public static boolean hasFailed(LegacyModRecord mod) {
        return FAILED.containsKey(mod);
    }

    /**
     * True if the legacy mod with this modern id (or registry namespace) failed before its content was complete (construction or preInit) and its
     * content is hidden. A mod that stopped in a later phase is {@linkplain #isPartlyLoaded partly loaded}: its blocks, items and tabs stay.
     */
    public static boolean isFailed(String modernId) {
        if (modernId == null) return false;
        for (var e : FAILED.entrySet()) if (e.getKey().modernId.equals(modernId) && !partly(e.getValue())) return true;
        return false;
    }

    /**
     * True when the mod stopped in a phase after preInit (init, imc, postInit, loadComplete): what it registered by then (blocks, items, entities,
     * event handlers) stays in the game and works, only the rest of its loading is skipped. Reported as "partly loaded", not as failed to load.
     */
    public static boolean isPartlyLoaded(LegacyModRecord mod) {
        Throwable t = FAILED.get(mod);
        return t != null && partly(t);
    }

    /** The phase the mod stopped in, or null when it did not fail. */
    public static String failedPhase(LegacyModRecord mod) {
        return FAILED.get(mod) instanceof LegacyModException e ? e.phase() : null;
    }

    private static boolean partly(Throwable t) {
        return t instanceof LegacyModException e && LATE_PHASES.contains(e.phase());
    }

    private static final java.util.Set<String> LATE_PHASES = java.util.Set.of("init", "imc", "postInit", "loadComplete");

    /** One line for players: the mods that did not load, then the ones that stopped part way, each with the phase. Empty when none. */
    public static String failureSummary() {
        List<String> failed = new ArrayList<>();
        List<String> partial = new ArrayList<>();
        failures().forEach((m, t) -> (partly(t) ? partial : failed).add(m.legacyId + (t instanceof LegacyModException e ? " (" + e.phase() + ")" : "")));
        StringBuilder sb = new StringBuilder();
        if (!failed.isEmpty()) sb.append(failed.size()).append(" legacy mod(s) failed to load and are disabled: ").append(String.join(", ", failed)).append(". ");
        if (!partial.isEmpty()) sb.append(partial.size()).append(" legacy mod(s) partly loaded (their content is in the game, loading stopped in the phase shown): ")
                .append(String.join(", ", partial)).append(". ");
        failures().forEach((mod, failure) -> {
            if (failure instanceof LegacyModException e && e.clash() != null) sb.append(e.clash().sentence()).append(". ");
        });
        return sb.toString().trim();
    }

    private static volatile ResourceLocation cachedLastRegistry;

    private static ResourceLocation lastRegistry() {
        ResourceLocation cached = cachedLastRegistry;
        if (cached != null) return cached;
        ResourceLocation fallback = net.minecraftforge.registries.ForgeRegistries.Keys.GLOBAL_LOOT_MODIFIER_SERIALIZERS.location();
        try {
            java.lang.reflect.Field f = net.minecraftforge.registries.RegistryManager.class.getDeclaredField("registries");
            f.setAccessible(true);
            Object raw = f.get(net.minecraftforge.registries.RegistryManager.ACTIVE);
            if (raw instanceof Map<?, ?> map) {
                java.util.Set<ResourceLocation> all = new java.util.HashSet<>();
                for (Object k : map.keySet()) {
                    if (k instanceof ResourceLocation rl) all.add(rl);
                }
                for (net.minecraft.core.Registry<?> reg : net.minecraft.core.registries.BuiltInRegistries.REGISTRY) {
                    all.add(reg.key().location());
                }
                java.util.LinkedHashSet<ResourceLocation> ordered =
                        new java.util.LinkedHashSet<>(net.minecraft.core.MappedRegistry.getKnownRegistries());
                ordered.retainAll(all);
                ordered.addAll(all.stream().sorted(ResourceLocation::compareNamespaced).toList());
                ResourceLocation last = null;
                for (ResourceLocation rl : ordered) {
                    if (!rl.equals(net.minecraft.core.registries.BuiltInRegistries.ROOT_REGISTRY_NAME)) last = rl;
                }
                if (last != null) {
                    cachedLastRegistry = last;
                    return last;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.debug("Could not determine exact final registry from RegistryManager.ACTIVE; using fallback {}", fallback, e);
        }
        cachedLastRegistry = fallback;
        return fallback;
    }

    public static void onRegister(RegisterEvent event) {
        if (ran || !event.getRegistryKey().location().equals(lastRegistry())) return;
        ran = true;
        if (LegacyMods.ordered().isEmpty()) return;
        List<net.minecraftforge.registries.ForgeRegistry<?>> unfrozen = new ArrayList<>();
        registrationOpen = true;
        try {
            unfreezeLockedForgeRegistries(unfrozen);
            dev.modding.legacyconnector.core.SafeLog.repairAfter("the registry events before legacy mod loading");
            runLoading();
        } finally {
            for (net.minecraftforge.registries.ForgeRegistry<?> registry : unfrozen) {
                try {
                    registry.freeze();
                } catch (RuntimeException e) {
                    LOG.warn("Failed to re-freeze Forge registry {}", registry.getRegistryName(), e);
                }
            }
            registrationOpen = false;
            dev.modding.legacyconnector.core.SafeLog.repairAfter("legacy mod loading");
            int orphans = dev.modding.legacyconnector.core.registry.LegacyRegistrar.discardOrphans();
            if (orphans > 0) LOG.warn("Discarded {} legacy registry object(s) that were created but never registered (failed or duplicate registrations)", orphans);
        }
    }

    /**
     * In Forge 1.20.1, {@code GameData.postRegisterEvents()} freezes each {@link net.minecraftforge.registries.ForgeRegistry}
     * (locking its {@code NamespacedWrapper}) right after its own {@code RegisterEvent} finishes. Since legacy mods register
     * blocks, items, entities, tile entities, etc. imperatively across preInit/init/postInit inside the final RegisterEvent,
     * temporarily unfreeze all currently locked Forge registries and restore their frozen state in {@code finally}.
     */
    private static void unfreezeLockedForgeRegistries(List<net.minecraftforge.registries.ForgeRegistry<?>> unfrozen) {
        java.util.Set<net.minecraftforge.registries.ForgeRegistry<?>> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        try {
            java.lang.reflect.Field f = net.minecraftforge.registries.RegistryManager.class.getDeclaredField("registries");
            f.setAccessible(true);
            Object raw = f.get(net.minecraftforge.registries.RegistryManager.ACTIVE);
            if (raw instanceof Map<?, ?> map) {
                for (Object value : map.values()) {
                    if (value instanceof net.minecraftforge.registries.ForgeRegistry<?> fr && fr.isLocked() && seen.add(fr)) {
                        fr.unfreeze();
                        unfrozen.add(fr);
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warn("Could not enumerate RegistryManager.ACTIVE.registries directly; falling back to BuiltInRegistries scan", e);
        }
        for (net.minecraft.core.Registry<?> registry : net.minecraft.core.registries.BuiltInRegistries.REGISTRY) {
            net.minecraftforge.registries.ForgeRegistry<?> fr = net.minecraftforge.registries.RegistryManager.ACTIVE.getRegistry(registry.key().location());
            if (fr != null && fr.isLocked() && seen.add(fr)) {
                fr.unfreeze();
                unfrozen.add(fr);
            }
        }
        LOG.debug("Temporarily unfroze {} Forge registry/registries for legacy mod loading", unfrozen.size());
    }

    private static void runLoading() {
        List<LegacyModRecord> mods = LegacyMods.ordered();
        if (mods.isEmpty()) {
            return;
        }
        LOG.info("Loading {} legacy mod(s): {}", mods.size(), mods);
        dev.modding.legacyconnector.compat.jdk.JdkInternals.exportToLegacyMods();
        long start = System.currentTimeMillis();
        progressStart(mods.size() * 5);
        try {
            runPhases(mods, start);
        } finally {
            progressEnd();
        }
    }

    /**
     * The loading screen's bar for the legacy phases. They run inside the last RegisterEvent, so without it the screen kept the name of
     * that registry (a modded one, such as Veil's {@code shader_buffer}) for the whole legacy load and that mod looked slow.
     */
    private static net.minecraftforge.fml.loading.progress.ProgressMeter progress;

    private static void progressStart(int steps) {
        try {
            renameRegistryBars();
            progress = net.minecraftforge.fml.loading.progress.StartupNotificationManager.addProgressBar("Legacy mods", Math.max(1, steps));
        } catch (RuntimeException | LinkageError e) {
            progress = null;
        }
    }

    /**
     * The bars that name the registry whose event the legacy load runs in (NeoForge's and a performance mod's registration bars): while
     * the legacy mods load they say so, and get their own label back afterwards. Otherwise the last registry's name (a stand-in's
     * {@code thaumaturge:wand_rod}) sat on the screen for the whole legacy load and looked stuck.
     */
    private static final java.util.Map<net.minecraftforge.fml.loading.progress.ProgressMeter, String> RENAMED = new java.util.IdentityHashMap<>();

    private static void renameRegistryBars() {
        String name = lastRegistry().toString();
        for (var meter : net.minecraftforge.fml.loading.progress.StartupNotificationManager.getCurrentProgress()) {
            String text = meter.label() == null ? null : meter.label().getText();
            if (text == null || !text.contains(name)) continue;
            RENAMED.put(meter, text);
            meter.label("Loading legacy mods");
        }
    }

    private static void restoreRegistryBars() {
        try {
            RENAMED.forEach((meter, text) -> meter.label(text));
        } catch (RuntimeException | LinkageError ignored) {
            // cosmetic
        }
        RENAMED.clear();
    }

    private static void progressStep(String phase, LegacyModRecord mod) {
        var meter = progress;
        if (meter == null) return;
        try {
            meter.label("Legacy mods: " + phase + " " + mod.legacyId);
            meter.increment();
        } catch (RuntimeException | LinkageError e) {
            progress = null;
        }
    }

    private static void progressEnd() {
        restoreRegistryBars();
        var meter = progress;
        progress = null;
        if (meter == null) return;
        try {
            meter.complete();
        } catch (RuntimeException | LinkageError ignored) {
            // the screen drops the bar by itself
        }
    }

    private static void runPhases(List<LegacyModRecord> mods, long start) {

        dev.modding.legacyconnector.api.internal.AddonHost.enter(dev.modding.legacyconnector.api.LegacyPhase.DISCOVERED);
        phase(mods, "construction", m -> LegacyMods.platform(m.version).construct(m));
        for (LegacyPlatform p : LegacyMods.platforms()) p.beforePreInit();
        for (LegacyPlatform p : LegacyMods.platforms()) p.coreModPhase("preInit");
        phase(mods, "preInit", m -> LegacyMods.platform(m.version).preInit(m));
        dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter.refreshAll();
        for (LegacyPlatform p : LegacyMods.platforms()) {
            try {
                p.registryEvents();
            } catch (Throwable t) {
                LOG.error("Legacy {} registry events failed", p.version(), t);
            }
        }
        phase(mods, "init", m -> LegacyMods.platform(m.version).init(m));
        for (LegacyPlatform p : LegacyMods.platforms()) p.coreModPhase("init");
        dev.modding.legacyconnector.api.internal.AddonHost.enter(dev.modding.legacyconnector.api.LegacyPhase.INTER_MOD); // addons send their messages before delivery
        phase(mods, "imc", m -> LegacyMods.platform(m.version).interMod(m));
        for (LegacyPlatform p : LegacyMods.platforms()) p.coreModPhase("postInit");
        DEFERRED.clear();
        Set<String> called = nativeCalled();
        List<LegacyModRecord> now = new ArrayList<>();
        for (LegacyModRecord m : mods) (m.legacyId != null && called.contains(m.legacyId.toLowerCase(java.util.Locale.ROOT)) ? DEFERRED : now).add(m);
        if (!DEFERRED.isEmpty()) LOG.info("postInit of {} waits for the native mods' common setup (native mods call them)", DEFERRED);
        phase(now, "postInit", m -> LegacyMods.platform(m.version).postInit(m));
        for (LegacyPlatform p : LegacyMods.platforms()) p.afterPostInit();
        dev.modding.legacyconnector.v1_7_10.adapter.LegacyBlockAdapter.refreshAll();
        dev.modding.legacyconnector.v1_7_10.bridge.BlockBridge.flushPendingOreTwins();
        try {
            ModernNames.apply(); // the modern versions' ids for legacy content, while the registries are open
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Modern names failed", e);
        }
        dev.modding.legacyconnector.v1_7_10.bridge.TwinOreItems1710.register(); // the ore dictionary is complete by now
        dev.modding.legacyconnector.api.internal.AddonHost.enter(dev.modding.legacyconnector.api.LegacyPhase.REGISTERED);
        dev.modding.legacyconnector.core.flatten.VanillaFlattening.saveFixedItems();
        LOG.info("Legacy mods loaded in {} ms ({} failed)", System.currentTimeMillis() - start, FAILED.size() - CLIENT_ONLY.size());
    }

    /**
     * The required dependencies of this legacy mod that the loader found not installed ("X requires Y (range), which is not installed"), empty
     * when none. The mod still loads; if it fails, {@link LegacyModException} starts its message with these.
     */
    public static List<String> missingDependencies(String legacyId) {
        String lines = Flags.MISSING_DEPENDENCIES.get("");
        List<String> out = new ArrayList<>();
        if (lines.isBlank() || legacyId == null) return out;
        for (String line : lines.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0 && line.substring(0, tab).equalsIgnoreCase(legacyId)) out.add(line.substring(tab + 1));
        }
        return out;
    }

    public static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(LegacyLifecycle::runLoadComplete);
    }

    private static void runLoadComplete() {
        // A failed startup resource reload can repeat common setup. Legacy FML loadComplete is a one-shot
        // lifecycle phase, and repeating callbacks can duplicate registrations or corrupt mod state.
        if (!LOAD_COMPLETE_STARTED.compareAndSet(false, true)) return;
        List<LegacyModRecord> now = new ArrayList<>(LegacyMods.ordered());
        now.removeAll(DEFERRED);
        for (LegacyPlatform p : LegacyMods.platforms()) p.coreModPhase("loadComplete");
        phase(now, "loadComplete", m -> LegacyMods.platform(m.version).loadComplete(m));
        if (!LegacyMods.isEmpty()) dev.modding.legacyconnector.api.internal.AddonHost.enter(dev.modding.legacyconnector.api.LegacyPhase.LOAD_COMPLETE);
    }

    /** Hosted mods whose postInit and loadComplete wait for the native mods' common setup (see the class comment). */
    private static final List<LegacyModRecord> DEFERRED = new ArrayList<>();
    private static volatile boolean deferredRunning;

    /** Whether a deferred postInit or loadComplete is running (registrations then come after the freeze: {@code LegacyRegistrar}). */
    public static boolean isDeferredPhase() {
        return deferredRunning;
    }

    static Set<String> nativeCalled() {
        Set<String> out = new java.util.HashSet<>();
        for (String id : Flags.NATIVE_CALLED.get("").split(",")) if (!id.isBlank()) out.add(id.trim().toLowerCase(java.util.Locale.ROOT));
        return out;
    }

    public static void onInterModEnqueue(net.minecraftforge.fml.event.lifecycle.InterModEnqueueEvent event) {
        if (DEFERRED.isEmpty()) return;
        event.enqueueWork(LegacyLifecycle::runDeferred);
    }

    private static void runDeferred() {
        List<LegacyModRecord> mods = new ArrayList<>(DEFERRED);
        DEFERRED.clear();
        deferredRunning = true;
        dev.modding.legacyconnector.core.SafeLog.repairAfter("registry handlers before legacy mod loading");
        try {
            phase(mods, "postInit", m -> LegacyMods.platform(m.version).postInit(m));
            phase(mods, "loadComplete", m -> LegacyMods.platform(m.version).loadComplete(m));
        } finally {
            deferredRunning = false;
            dev.modding.legacyconnector.core.SafeLog.repairAfter("registry handlers before leaving registration");
        }
        LOG.info("Ran the postInit and loadComplete of {} after the native mods' common setup", mods);
    }

    public static void onLoadComplete(FMLLoadCompleteEvent event) {
        int real = FAILED.size() - CLIENT_ONLY.size();
        if (real > 0) {
            LOG.error("=== {} ===", failureSummary());
            FAILED.forEach((m, t) -> { if (!CLIENT_ONLY.contains(m)) LOG.error("  {}{}: {}", m.legacyId, partly(t) ? " [partly loaded]" : "", t.getMessage()); });
        }
    }

    private static final java.util.Set<LegacyModRecord> CLIENT_ONLY = new java.util.HashSet<>();

    /** True if the failure is the dist cleaner refusing a client class on a dedicated server. */
    static boolean touchedClientOnServer(Throwable t) {
        for (int i = 0; t != null && i < 12; i++, t = t.getCause()) {
            String m = t.getMessage();
            if (m != null && m.contains("for invalid dist DEDICATED_SERVER")) return true;
        }
        return false;
    }

    /** Where a client-only skip came from: the throwable that names the client class and the first frames under it (a shim class there is a layer bug). */
    static String clientTouchSite(Throwable t) {
        for (int i = 0; t != null && i < 12; i++, t = t.getCause()) {
            String m = t.getMessage();
            if (m == null || !m.contains("for invalid dist DEDICATED_SERVER")) continue;
            StringBuilder sb = new StringBuilder(m);
            int shown = 0;
            for (StackTraceElement e : t.getStackTrace()) {
                String c = e.getClassName();
                if (c.startsWith("java.") || c.startsWith("jdk.") || c.startsWith("sun.") || c.startsWith("cpw.") || c.startsWith("net.minecraftforge.")
                        || c.startsWith("org.spongepowered.")) continue; // class loading frames
                sb.append(shown == 0 ? " at " : " < ").append(c).append('.').append(e.getMethodName());
                if (++shown == 4) break;
            }
            return sb.toString();
        }
        return "?";
    }

    public static boolean isClientOnlySkip(LegacyModRecord mod) {
        return CLIENT_ONLY.contains(mod);
    }

    interface Phase {
        void run(LegacyModRecord mod) throws Exception;
    }

    private static void phase(List<LegacyModRecord> mods, String name, Phase phase) {
        long phaseStart = System.nanoTime();
        StringBuilder perMod = new StringBuilder();
        var snapshot = new ArrayList<>(mods);
        if (!name.equals("construction") && LegacyMods.hasFamily("1.7.10"))
            legacyconnector.v1_7_10.cpw.mods.fml.common.Loader.mcc$orderPhase(snapshot);
        for (LegacyModRecord mod : snapshot) {
            dev.modding.legacyconnector.core.perf.WindowPulse.pulse();
            progressStep(name, mod);
            if (FAILED.containsKey(mod)) continue;
            long modStart = System.nanoTime();
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            dev.modding.legacyconnector.core.SafeLog.repairAfter("the code before ", mod.legacyId);
            try {
                if (mod.mainClass != null) thread.setContextClassLoader(mod.mainClass.getClassLoader());
                phase.run(mod);
            } catch (Throwable t) {
                // the failure must be logged: a mod that broke log4j's state on this thread would make that log call throw out of the phase
                dev.modding.legacyconnector.core.SafeLog.repairAfter(mod.legacyId + " (" + name + ")");
                ModApiMismatch.Clash clash = LATE_PHASES.contains(name) ? ModApiMismatch.find(mod, t, LegacyMods.all()) : null;
                if (clash != null) {
                    // Integration code called the API of ANOTHER legacy mod in a shape that mod's loaded version does not have: the mod's own (a 1.6.4
                    // mod registering Thaumcraft 3 aspects against the Thaumcraft 4 of a 1.7.10 pack), or that of a plugin this mod calls (an add-on for
                    // the mod's previous version, run from the mod's init). Neither may cost this mod its postInit and loadComplete.
                    LOG.warn("{}: its {} stopped in the code of {}, which needs {}: {}; {} stays loaded, the rest of that step is skipped", mod.legacyId, name,
                            clash.user() == mod ? "its integration with another mod" : clash.user().legacyId, clash.missing(), clash.sentence(), mod.legacyId, t);
                    continue;
                }
                LegacyModException wrapped = new LegacyModException(mod, name, t);
                if (Flags.FAIL_FAST.on()) throw wrapped;
                if (touchedClientOnServer(t)) {
                    // A mod that needs the game client on a dedicated server (no side annotation to tell us beforehand): FML would have dropped it there.
                    LOG.info("Skipping the client-only legacy mod {} on a dedicated server (it touched client classes during {}: {})", mod.legacyId, name,
                            clientTouchSite(t));
                    CLIENT_ONLY.add(mod);
                    FAILED.put(mod, wrapped);
                    dev.modding.legacyconnector.core.event.ReflectiveEventBus.unregisterOwnerToken(mod.platformData);
                    continue;
                }
                LOG.error("{}", wrapped.getMessage(), t);
                FAILED.put(mod, wrapped);
                // a mod that stopped after preInit keeps its registered content and its event handlers (they serve that content: Lexica opening,
                // tile updates); only its remaining phases are skipped. One that stopped earlier is half constructed and is switched off.
                if (!LATE_PHASES.contains(name)) dev.modding.legacyconnector.core.event.ReflectiveEventBus.unregisterOwnerToken(mod.platformData);
                dev.modding.legacyconnector.api.internal.AddonHost.modFailed(mod, name);
            } finally {
                dev.modding.legacyconnector.core.SafeLog.repairAfter(name, mod.legacyId);
                thread.setContextClassLoader(previous);
                dev.modding.legacyconnector.core.perf.WindowPulse.pulse();
                long ms = (System.nanoTime() - modStart) / 1_000_000;
                if (ms >= 50) perMod.append(' ').append(mod.legacyId).append('=').append(ms);
            }
        }
        LOG.info("[LegacyConnector/Perf] phase {} took {} ms:{}", name, (System.nanoTime() - phaseStart) / 1_000_000, perMod.length() == 0 ? " (no mod over 50 ms)" : perMod);
    }
}
