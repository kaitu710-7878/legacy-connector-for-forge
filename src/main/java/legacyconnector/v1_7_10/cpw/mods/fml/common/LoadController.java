package legacyconnector.v1_7_10.cpw.mods.fml.common;

/** FML's mod load controller; coremod containers receive one when they register their event bus. */
public class LoadController {
    /** FML's lifecycle bus (one for the game); the lifecycle posts its events to it too (see Loader's coremod buses). */
    private static final com.google.common.eventbus.EventBus MASTER = new com.google.common.eventbus.EventBus("FMLMainChannel");
    private final com.google.common.eventbus.EventBus masterChannel = MASTER;
    /**
     * FML's field for the mod whose code runs (registrations are attributed to it). One for the game, so it is static here; mods that read it and
     * put another mod's container into it by reflection (to register an entry under that mod) find it as in FML.
     */
    private static volatile ModContainer activeContainer;
    private static final ThreadLocal<ModContainer> OFF_THREAD_ACTIVE = new ThreadLocal<>();

    public static ModContainer mcc$active() {
        if (dev.modding.legacyconnector.core.LegacyOffThread.active()) {
            ModContainer local = OFF_THREAD_ACTIVE.get();
            if (local != null) return local;
        }
        return activeContainer;
    }

    public static void mcc$setActive(ModContainer container) {
        if (dev.modding.legacyconnector.core.LegacyOffThread.active()) {
            if (container != null) OFF_THREAD_ACTIVE.set(container);
            else OFF_THREAD_ACTIVE.remove();
            return;
        }
        activeContainer = container;
    }

    public static com.google.common.eventbus.EventBus mcc$master() {
        return MASTER;
    }

    /**
     * FML's list of the mods it sends lifecycle events to, null until a mod replaces it. GregTech puts a list with itself at the end here in
     * preInit, so that its init runs after its addons' (BartWorks registers the fluids GregTech's bee recipes use).
     */
    private java.util.List<ModContainer> activeModList;

    public LoadController() {
    }

    public java.util.List<ModContainer> getActiveModList() {
        if (activeModList == null) activeModList = Loader.instance().getModList();
        return activeModList;
    }

    /**
     * Phantom: FML's per-mod lifecycle channels (mod id -> the Guava bus each mod's own state events were posted to). Libraries
     * subscribe to every channel by reflection to hear each mod's preInit (WeaponMod's bundled MCLib); see {@link #mcc$get$eventChannels}.
     */
    @Deprecated
    private com.google.common.collect.ImmutableMap<String, com.google.common.eventbus.EventBus> eventChannels;
    private static final java.util.Map<String, com.google.common.eventbus.EventBus> CHANNELS = new java.util.concurrent.ConcurrentHashMap<>();

    /** One channel per legacy mod known at the time of the read, made on demand (no subscriber: nothing is posted). */
    public static com.google.common.collect.ImmutableMap<String, com.google.common.eventbus.EventBus> mcc$get$eventChannels(LoadController controller) {
        com.google.common.collect.ImmutableMap.Builder<String, com.google.common.eventbus.EventBus> out = com.google.common.collect.ImmutableMap.builder();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (var mod : dev.modding.legacyconnector.core.LegacyMods.ordered()) {
            if (!dev.modding.legacyconnector.core.LegacyMods.family(mod.version).equals("1.7.10") || !seen.add(mod.legacyId)) continue;
            out.put(mod.legacyId, mcc$channel(mod.legacyId));
        }
        return out.build();
    }

    /** The lifecycle channel of a mod (its container's {@code eventBus}). */
    public static com.google.common.eventbus.EventBus mcc$channel(String modId) {
        return CHANNELS.computeIfAbsent(modId, com.google.common.eventbus.EventBus::new);
    }

    /** After the mod's own handlers ran (FML registered its container first on the channel): the others subscribed to the channel hear the event. */
    public static void mcc$postToChannel(String modId, Object event) {
        com.google.common.eventbus.EventBus bus = modId == null ? null : CHANNELS.get(modId);
        if (bus != null) bus.post(event);
    }

    /** A mod reports an error while loading: logged against the mod (the layer decides itself whether the pack still starts). */
    public void errorOccurred(ModContainer mod, Throwable error) {
        String id = mod == null ? "unknown" : mod.getModId();
        org.apache.logging.log4j.LogManager.getLogger("LegacyConnector").error("Mod {} reported a loading error", id, error);
    }
}
