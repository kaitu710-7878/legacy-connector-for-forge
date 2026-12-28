package dev.modding.legacyconnector.core;

import dev.modding.legacyconnector.core.event.ReflectiveEventBus;
import dev.modding.legacyconnector.core.worldgen.LegacyFeatureGuard;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * Coordinates off-thread execution of legacy 1.7.10 and 1.12.2 mod code when modern multithreading mods
 * (HE: HariEntity {@code harimt} / {@code async}, FastChunkGen {@code fastchunkgen}, C2ME {@code c2me},
 * DimThread {@code dimthread}) tick entities, run natural spawning or explosions, or generate chunks
 * across parallel worker threads.
 *
 * <p>On normal main-thread ticks ({@code ServerLevel.getServer().isSameThread()} or client levels),
 * {@link #runEntity} executes directly with zero lock or allocation overhead. When an entity is ticked
 * off the main server thread, execution acquires the owning legacy mod's {@link LegacyModLocks} lock
 * (so entities of different mods and all native 1.20.1 entities still run in parallel while static state
 * inside a single legacy mod never races) and routes {@code level.random} draws to thread-local randoms
 * ({@link dev.modding.legacyconnector.core.worldgen.LegacyLevelRandom}).</p>
 */
public final class LegacyOffThread {
    public static final boolean ASYNC_MODS = isAnyLoaded("harimt", "async", "fastchunkgen", "c2me", "dimthread");

    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private LegacyOffThread() {}

    private static boolean isAnyLoaded(String... ids) {
        try {
            var list = net.minecraftforge.fml.ModList.get();
            if (list == null) return false;
            for (String id : ids) {
                if (list.isLoaded(id)) return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Outside FML (unit tests)
        }
        return false;
    }

    public static void enter() {
        DEPTH.get()[0]++;
    }

    public static void exit() {
        int[] d = DEPTH.get();
        if (d[0] > 0) d[0]--;
    }

    /** True while the calling thread is inside an explicit off-thread legacy callback scope. */
    public static boolean active() {
        return DEPTH.get()[0] > 0;
    }

    /**
     * Whether {@link dev.modding.legacyconnector.core.worldgen.LegacyLevelRandom} should route off-thread
     * {@code ServerLevel.random} draws to a per-thread {@code RandomSource} instead of vanilla's
     * {@code ThreadingDetector}-guarded {@code LegacyRandomSource}.
     */
    public static boolean allowOffThreadRandom() {
        return active() || ASYNC_MODS;
    }

    /** True when {@code level} is a {@link ServerLevel} and the current thread is not its main server thread. */
    public static boolean offServerThread(Level level) {
        return level instanceof ServerLevel sl && !sl.getServer().isSameThread();
    }

    /**
     * True when an async multithreading mod is installed and an event is being posted on a background server
     * worker thread (neither the main {@link MinecraftServer} thread nor the client Render thread).
     */
    public static boolean shouldLockOffThreadPost() {
        if (active()) return true;
        if (!ASYNC_MODS) return false;
        try {
            MinecraftServer server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
            if (server == null || server.isSameThread()) return false;
            String name = Thread.currentThread().getName();
            if ("Render thread".equals(name)) return false;
            return true;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /**
     * Runs a legacy entity callback. Zero overhead on the main server thread and client thread; serializes per
     * legacy mod and enables thread-local randoms and mod-locked event dispatch when ticked on a worker thread.
     */
    public static void runEntity(Level level, Object legacy, Runnable body) {
        if (!offServerThread(level)) {
            body.run();
            return;
        }
        ReentrantLock lock = legacy != null ? LegacyModLocks.of(legacy) : null;
        boolean locked = false;
        if (lock != null) {
            try {
                locked = lock.tryLock(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        enter();
        LegacyFeatureGuard.enter();
        try {
            ReflectiveEventBus.withModLocks(body);
        } finally {
            LegacyFeatureGuard.exit();
            exit();
            if (locked) lock.unlock();
        }
    }
}
