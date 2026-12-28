package dev.modding.legacyconnector.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.culling.Frustum;

/**
 * PACK COMPAT (Sodium 0.8, checked against 0.8.15; mod id "sodium"; not legacy code): a second world view
 * ({@link dev.modding.legacyconnector.client.SecondWorldView#renderWorld}) under Sodium. Sodium draws terrain and block entities from its own
 * render lists ({@code RenderSectionManager.renderLists}), which it builds in {@code LevelRenderer.setupRender}; the second view skips that call
 * so the main view's state stays put, and Sodium would draw the main camera's sections from the second camera. {@link #begin} builds Sodium's
 * lists for the second camera (its own section search over the second view's frustum, {@code update} + {@code finalizeRenderLists}) and submits
 * the rebuilds that view needs ({@code updateChunks}); the returned action marks Sodium's graph dirty, so the next main frame searches again
 * from the main camera and replaces this view's lists (putting the old fields back left the main view blank in a client run with the
 * performance mods). Sodium is reached reflectively (Legacy Connector does not depend on it). Without Sodium, or when its members are not where
 * 0.8 has them, {@link #begin} returns null and nothing changes.
 */
public final class SodiumSecondView {
    private static final String[] PACKAGES = {
            "me.jellysquid.mods.sodium",
            "net.caffeinemc.mods.sodium"
    };
    private static final String[] MOD_IDS = {"embeddium", "sodium", "rubidium", "xenon"};

    private static volatile boolean resolved;
    private static Method instanceNullable, createViewport, update, finalizeLists, updateChunks, markGraphDirty, needsUpdate, sectionAt;
    private static boolean updateTakesFrame, updateChunksTakesBool;
    private static int syntheticFrame = 1_000_000;
    private static Field manager;
    private static boolean failureLogged;
    /** Sodium/Embeddium's chunk tracker of a level and its call for a chunk that arrived; {@code HAS_BLOCK_DATA} is its flag for the blocks (2 is the light). */
    private static Method trackerOf, chunkAdded;
    private static volatile boolean trackerResolved;
    private static final int HAS_BLOCK_DATA = 1;

    private SodiumSecondView() {}

    private static void invokeUpdate(Object rsm, Camera camera, Object viewport) throws ReflectiveOperationException {
        if (updateTakesFrame) {
            update.invoke(rsm, camera, viewport, ++syntheticFrame, false);
        } else {
            update.invoke(rsm, camera, viewport, false);
        }
    }

    private static void invokeUpdateChunks(Object rsm) throws ReflectiveOperationException {
        if (updateChunks == null) return;
        if (updateChunksTakesBool) {
            updateChunks.invoke(rsm, false);
        } else {
            updateChunks.invoke(rsm);
        }
    }

    /**
     * Sodium/Embeddium's render lists for {@code camera} seen through {@code frustum}, for the frame drawn next. Returns the action that restores the
     * main view's lists, or null when Sodium/Embeddium is not installed or could not be prepared (then the frame draws the main lists).
     */
    public static Runnable begin(Camera camera, Frustum frustum) {
        if (!resolved) resolve();
        if (instanceNullable == null || camera == null || frustum == null) return null;
        try {
            Object renderer = instanceNullable.invoke(null);
            if (renderer == null) return null;
            Object rsm = manager.get(renderer);
            if (rsm == null) return null;
            Method viewportOf = createViewport != null ? createViewport : frustum.getClass().getMethod("sodium$createViewport");
            Object viewport = viewportOf.invoke(frustum);
            // after the view: the main view's next frame searches the graph again from its own camera (setupTerrain updates while the graph is
            // dirty), so none of this view's lists, collectors or visit stamps outlive it
            Runnable restore = () -> {
                try {
                    markGraphDirty.invoke(rsm);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    logOnce(e);
                }
            };
            try {
                markGraphDirty.invoke(rsm);
                invokeUpdate(rsm, camera, viewport);
                invokeUpdateChunks(rsm);
                if (finalizeLists != null) finalizeLists.invoke(rsm, viewport);
            } catch (ReflectiveOperationException | RuntimeException e) {
                restore.run();
                throw e;
            }
            return restore;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logOnce(e);
            return null;
        }
    }

    /**
     * The shadow pass of a shader pack inside a second view: Iris/Oculus sets the level renderer up again with the shadow map's own frustum, and keeps a
     * second set of Sodium/Embeddium's lists for it that only that setup fills. The view skips the setup, so its shadow map would be drawn from the sections
     * the main view's shadow pass had chosen. Builds the lists for this pass; nothing outside a shadow pass.
     */
    public static void shadowPass(Camera camera, Frustum frustum) {
        if (instanceNullable == null || camera == null || frustum == null || needsUpdate == null || !IrisState.shadowPass()) return;
        try {
            Object renderer = instanceNullable.invoke(null);
            Object rsm = renderer == null ? null : manager.get(renderer);
            if (rsm == null) return;
            Method viewportOf = createViewport != null ? createViewport : frustum.getClass().getMethod("sodium$createViewport");
            Object viewport = viewportOf.invoke(frustum);
            markGraphDirty.invoke(rsm);
            needsUpdate.invoke(rsm); // Iris/Oculus hears here that its shadow lists are out of date
            invokeUpdate(rsm, camera, viewport);
            if (finalizeLists != null) finalizeLists.invoke(rsm, viewport);
        } catch (ReflectiveOperationException | RuntimeException e) {
            logOnce(e);
        }
    }

    /**
     * Sodium has the section with the block origin {@code (x, y, z)}, so it draws it in a second view too. The game's own section grid does not
     * answer that under Sodium: Sodium replaces the setup that moves the grid along with the player.
     */
    public static boolean holds(int x, int y, int z) {
        if (!renders() || sectionAt == null) return false;
        try {
            Object renderer = instanceNullable.invoke(null);
            Object rsm = renderer == null ? null : manager.get(renderer);
            return rsm != null && sectionAt.invoke(rsm, x >> 4, y >> 4, z >> 4) != null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logOnce(e);
            return false;
        }
    }

    /** Sodium/Embeddium draws the terrain, from section lists of its own. */
    public static boolean renders() {
        if (!resolved) resolve();
        return instanceNullable != null;
    }

    private static boolean anySodiumModLoaded() {
        try {
            var list = net.minecraftforge.fml.ModList.get();
            if (list == null) return false;
            for (String id : MOD_IDS) {
                if (list.isLoaded(id)) return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
        }
        return false;
    }

    private static Class<?> findSodiumClass(ClassLoader loader, String suffix) throws ClassNotFoundException {
        ClassNotFoundException last = null;
        for (String pkg : PACKAGES) {
            try {
                return Class.forName(pkg + suffix, false, loader);
            } catch (ClassNotFoundException e) {
                last = e;
            }
        }
        throw last != null ? last : new ClassNotFoundException(suffix);
    }

    private static synchronized void resolve() {
        if (resolved) return;
        try {
            if (!anySodiumModLoaded()) return;
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            Class<?> renderer = findSodiumClass(loader, ".client.render.SodiumWorldRenderer");
            Class<?> rsm = findSodiumClass(loader, ".client.render.chunk.RenderSectionManager");
            Class<?> viewport = findSodiumClass(loader, ".client.render.viewport.Viewport");
            Method inst = renderer.getMethod("instanceNullable");
            Field mgr = renderer.getDeclaredField("renderSectionManager");
            mgr.setAccessible(true);
            Method upd;
            boolean takesFrame = false;
            try {
                upd = rsm.getMethod("update", Camera.class, viewport, boolean.class);
            } catch (NoSuchMethodException e) {
                upd = rsm.getMethod("update", Camera.class, viewport, int.class, boolean.class);
                takesFrame = true;
            }
            Method fin = optional(rsm, "finalizeRenderLists", viewport);
            Method chunks;
            boolean chunksBool = false;
            try {
                chunks = rsm.getMethod("updateChunks", boolean.class);
                chunksBool = true;
            } catch (NoSuchMethodException e) {
                chunks = optional(rsm, "updateChunks");
            }
            Method dirty = rsm.getMethod("markGraphDirty");
            try {
                createViewport = Frustum.class.getMethod("sodium$createViewport");
            } catch (NoSuchMethodException e) {
                createViewport = null; // looked up on the frustum's class at the call
            }
            manager = mgr;
            update = upd;
            updateTakesFrame = takesFrame;
            finalizeLists = fin;
            updateChunks = chunks;
            updateChunksTakesBool = chunksBool;
            markGraphDirty = dirty;
            needsUpdate = optional(rsm, "needsUpdate");
            sectionAt = optional(rsm, "getRenderSection", int.class, int.class, int.class);
            instanceNullable = inst;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            instanceNullable = null;
            logOnce(e);
        } finally {
            resolved = true;
        }
    }

    /**
     * A chunk the client took in outside its own range: Sodium/Embeddium hears of a chunk inside the game's packet method, which does not run for it, and
     * builds sections only for chunks it heard of. It learns of the chunk's light and its unload where it always does.
     */
    public static void chunkTaken(net.minecraft.client.multiplayer.ClientLevel level, int x, int z) {
        if (!trackerResolved) {
            synchronized (SodiumSecondView.class) {
                if (!trackerResolved) {
                    try {
                        if (anySodiumModLoaded()) {
                            ClassLoader loader = Thread.currentThread().getContextClassLoader();
                            Class<?> holder = findSodiumClass(loader, ".client.render.chunk.map.ChunkTrackerHolder");
                            Method get = holder.getMethod("get", net.minecraft.client.multiplayer.ClientLevel.class);
                            chunkAdded = get.getReturnType().getMethod("onChunkStatusAdded", int.class, int.class, int.class);
                            trackerOf = get;
                        }
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                        trackerOf = null; // no Sodium/Embeddium, or one that keeps its chunks another way
                    } finally {
                        trackerResolved = true;
                    }
                }
            }
        }
        if (trackerOf == null) return;
        try {
            chunkAdded.invoke(trackerOf.invoke(null, level), x, z, HAS_BLOCK_DATA);
        } catch (ReflectiveOperationException | RuntimeException e) {
            logOnce(e);
        }
    }

    /** A method only one part of this class needs: without it that part does nothing ({@link #shadowPass}, {@link #holds}), the rest works on. */
    private static Method optional(Class<?> owner, String name, Class<?>... args) {
        try {
            Method m = owner.getDeclaredMethod(name, args);
            m.setAccessible(true);
            return m;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/SecondView").info("Sodium has no {}.{}: a legacy second world view goes without it", owner.getSimpleName(), name);
            return null;
        }
    }

    private static void logOnce(Throwable e) {
        if (failureLogged) return;
        failureLogged = true;
        org.slf4j.LoggerFactory.getLogger("LegacyConnector/SecondView").warn(
                "Sodium's render lists could not be built for a legacy second world view; it draws the main view's sections", e);
    }
}
