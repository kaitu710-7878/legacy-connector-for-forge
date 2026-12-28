package dev.modding.legacyconnector.v1_12_2.client;

/**
 * Whether RenderWorldLastEvent is being posted on the render thread, and whether a mod's handlers draw it moved down by the dimension floor.
 * Kept apart from {@link ClientEvents1122} so the event bus (and tests) can ask without loading a class that names client types.
 */
public final class RenderShift1122 {
    /** Retained for diagnostic reads; use {@link #inWorldLast()} so off-render threads never trigger render matrix shifts. */
    public static volatile boolean worldLast;
    private static final ThreadLocal<Boolean> WORLD_LAST_THREAD = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static void setWorldLast(boolean active) {
        worldLast = active;
        if (active) {
            WORLD_LAST_THREAD.set(Boolean.TRUE);
        } else {
            WORLD_LAST_THREAD.remove();
        }
    }

    public static boolean inWorldLast() {
        return worldLast && Boolean.TRUE.equals(WORLD_LAST_THREAD.get());
    }

    /**
     * Mods whose world-last drawing uses positions their own shifted deep-layer generation pass recorded (legacy y, floor at 0). The
     * layer cannot tell those from world positions (both are plain numbers), and almost every mod draws world positions there (entities,
     * tile entities, particles, the camera), so none by default; a compatibility patch may name one.
     */
    public static volatile java.util.function.Predicate<String> generationSpaceDrawing = modId -> false;

    private RenderShift1122() {}

    /** Whether a handler of {@code modId} draws world-last moved down by the dimension floor ({@code shiftedGenerator}: it has a shifted pass). */
    public static boolean shiftsWorldLast(String modId, boolean shiftedGenerator) {
        return shiftedGenerator && modId != null && generationSpaceDrawing.test(modId);
    }
}
