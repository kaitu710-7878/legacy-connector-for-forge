package dev.modding.legacyconnector.compat;

/**
 * Shared detection of client/world optimization mods that aggressively cull entities or block entities
 * using bounding-box section intersection, distance limits, or occlusion queries (Embeddium, Rubidium,
 * Xenon, Sodium, Chloride / Embeddium++, EntityCulling, Collections Of Optimizations).
 *
 * <p>Legacy 1.7.10 and 1.12.2 mod entities frequently render models much larger than their collision
 * hitbox (e.g. bosses, parasites, trains, missiles); setting vanilla {@code Entity.noCulling = true}
 * when any of these mods is installed uses their supported opt-out path.</p>
 */
public final class CullingMods {
    public static final boolean ACTIVE = isAnyLoaded(
            "embeddium",
            "sodium",
            "rubidium",
            "xenon",
            "chloride",
            "embeddiumplusplus",
            "entityculling",
            "collections_of_optimizations");

    private CullingMods() {}

    private static boolean isAnyLoaded(String... ids) {
        try {
            var list = net.minecraftforge.fml.ModList.get();
            if (list == null) return false;
            for (String id : ids) {
                if (list.isLoaded(id)) return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // ModList not initialized (e.g. unit tests)
        }
        return false;
    }
}
