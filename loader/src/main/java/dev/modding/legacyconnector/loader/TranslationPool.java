package dev.modding.legacyconnector.loader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import dev.modding.legacyconnector.loader.shim.ClassInfo;
import dev.modding.legacyconnector.loader.transform.LegacyJarTransformer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Translates the jars that are not cached on several threads (the jars are independent once the classes of all legacy jars have been
 * scanned). The results are handed out in the order the caller asks for them. A jar whose parallel translation fails is translated again
 * on the calling thread, so a thread-safety problem costs time, never a mod. While the caller waits, it keeps the early loading window
 * alive (FML's window only handles events when the main thread ticks it).
 */
public final class TranslationPool implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector");
    private static final AtomicInteger THREAD_IDS = new AtomicInteger();

    private final LegacyJarTransformer transformer;
    private final ExecutorService executor;
    private final Map<LegacyJar, Future<LegacyJarTransformer.Result>> futures = new IdentityHashMap<>();

    /** @param threads how many jars to translate at once; 1 or less translates on the calling thread only */
    public TranslationPool(LegacyJarTransformer transformer, int threads) {
        this.transformer = transformer;
        this.executor = threads <= 1 ? null : Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "legacyconnector-translate-" + THREAD_IDS.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    public static int defaultThreads(int jars) {
        int configured = LoaderFlags.TRANSLATION_THREADS.getInt(0);
        // automatic: the cores but two, one thread per 768 MB of heap (each holds a jar's classes while it translates), at most 10
        long heapThreads = Runtime.getRuntime().maxMemory() / (768L << 20);
        int threads = configured > 0 ? configured
                : (int) Math.max(1, Math.min(Math.min(10, heapThreads), Runtime.getRuntime().availableProcessors() - 2));
        return Math.max(1, Math.min(threads, jars));
    }

    /** Starts translating the jar in the background; {@link #take} returns the result. */
    public void submit(LegacyJar jar, Path out, Map<String, ClassInfo> peers) {
        submit(jar, out, peers, null);
    }

    /** As {@link #submit(LegacyJar, Path, Map)}, recording what the translation asks about the mod set into {@code deps} (may be null). */
    void submit(LegacyJar jar, Path out, Map<String, ClassInfo> peers, dev.modding.legacyconnector.loader.transform.TranslationDeps deps) {
        if (executor == null) return;
        futures.put(jar, executor.submit(() -> run(jar, out, peers, deps)));
    }

    private LegacyJarTransformer.Result run(LegacyJar jar, Path out, Map<String, ClassInfo> peers,
            dev.modding.legacyconnector.loader.transform.TranslationDeps deps) throws IOException {
        if (deps == null) return transformer.transform(jar, out, peers);
        try {
            return deps.during(() -> transformer.transform(jar, out, deps.peers(peers)));
        } catch (IOException | RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    /** The translation of the jar: waits for the background one, or translates now if there is none or it failed. */
    public LegacyJarTransformer.Result take(LegacyJar jar, Path out, Map<String, ClassInfo> peers) throws IOException {
        return take(jar, out, peers, null);
    }

    LegacyJarTransformer.Result take(LegacyJar jar, Path out, Map<String, ClassInfo> peers,
            dev.modding.legacyconnector.loader.transform.TranslationDeps deps) throws IOException {
        Future<LegacyJarTransformer.Result> future = futures.remove(jar);
        if (future != null) {
            try {
                while (true) {
                    try {
                        return future.get(40, TimeUnit.MILLISECONDS);
                    } catch (TimeoutException waiting) {
                        heartbeat();
                    }
                }
            } catch (ExecutionException failed) {
                LOG.warn("Legacy Connector: translating {} on a worker thread failed ({}); translating it again on the loading thread", jar.fileName(),
                        String.valueOf(failed.getCause()));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        return run(jar, out, peers, deps);
    }

    private static final long HEARTBEAT_INTERVAL_NS = 40_000_000L;
    private static volatile long nextHeartbeatNs;

    /**
     * Lets the early loading window handle its events and repaint. Throttled to ~25 Hz so loops can call it freely.
     * It must run on the main thread (GLFW), which is where jars are located; anywhere else, or without a window, it does nothing.
     */
    public static void heartbeat() {
        long now = System.nanoTime();
        if (now < nextHeartbeatNs) return;
        if (!"main".equals(Thread.currentThread().getName())) return;
        nextHeartbeatNs = now + HEARTBEAT_INTERVAL_NS;
        try {
            net.minecraftforge.fml.loading.ImmediateWindowHandler.renderTick();
        } catch (Throwable ignored) {
            // cosmetic: no window, or a provider that does not support ticking
        }
    }

    List<LegacyJar> pending() {
        return List.copyOf(futures.keySet());
    }

    @Override
    public void close() {
        if (executor != null) executor.shutdownNow();
    }
}
