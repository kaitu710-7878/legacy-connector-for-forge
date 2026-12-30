package dev.modding.legacyconnector.core;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logging on paths that must not throw (world generation's failure handlers), and repair of a thread whose log4j state broke.
 * <p>
 * log4j counts nested log calls per thread ({@code AbstractLogger}'s recursion depth). A {@code StackOverflowError} that hits a log call
 * before the counter goes up still runs the {@code finally} that takes it down; when mod code catches that error (legacy generators catch
 * {@code Throwable}), the thread keeps a depth of -1 and every later log call on it throws "Recursion depth became negative". On a C2ME
 * worker that made the layer's own failure message throw out of a feature: the chunk's upgrade failed, its future never completed and
 * the server waited for its spawn area forever. {@link #repair()} puts the counter back to 0 (once per thread it is found broken, logged).
 * <p>
 * Mod loading runs every mod's callbacks on one thread, so a mod that breaks the counter there made every later log call of every later mod
 * throw, the layer's own ones included, and a registry event then failed as a whole. {@link #repairAfter(String)} at the per-mod boundaries
 * repairs the thread and names the code that ran just before.
 */
public final class SafeLog {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/Logging");
    private static final ThreadLocal<int[]> DEPTH = depthHolder();

    private SafeLog() {}

    /** {@code logger.error(format, args)} that never throws; a broken thread is repaired and the call retried. */
    public static void error(Logger logger, String format, Object... args) {
        try {
            logger.error(format, args);
        } catch (Throwable first) {
            if (repair()) {
                try {
                    logger.error(format, args);
                } catch (Throwable ignored) {
                    // nothing more to do: the caller's failure path must go on
                }
            }
        }
    }

    /** {@code logger.warn(format, args)} that never throws; a broken thread is repaired and the call retried. */
    public static void warn(Logger logger, String format, Object... args) {
        try {
            logger.warn(format, args);
        } catch (Throwable first) {
            if (repair()) {
                try {
                    logger.warn(format, args);
                } catch (Throwable ignored) {
                    // as above
                }
            }
        }
    }

    /** Puts this thread's log4j recursion depth back to 0 when it went negative; true if it did. Cheap: one thread-local read. */
    public static boolean repair() {
        return repairAfter(null);
    }

    /**
     * Zero-allocation fast path for per-event / per-callback boundaries: only formats {@code prefix + detail}
     * when the current thread's log4j recursion depth actually became negative.
     */
    public static boolean repairAfter(String prefix, String detail) {
        ThreadLocal<int[]> holder = DEPTH;
        if (holder == null) return false;
        try {
            Object value = holder.get();
            if (!(value instanceof int[] depth) || depth.length == 0 || depth[0] >= 0) return false;
        } catch (RuntimeException e) {
            return false;
        }
        return repairAfter(prefix == null ? detail : (detail == null ? prefix : prefix + detail));
    }

    /**
     * {@link #repair()}, with the code that ran on this thread just before named in the warning ({@code "Artifice (preInit)"}): the code that
     * caught a {@code StackOverflowError} inside a log call, or that swallowed one, is the one to report. Null names nothing.
     */
    public static boolean repairAfter(String ranBefore) {
        ThreadLocal<int[]> holder = DEPTH;
        if (holder == null) return false;
        int was;
        try {
            Object value = holder.get();
            if (!(value instanceof int[] depth) || depth.length == 0 || depth[0] >= 0) return false;
            was = depth[0];
            depth[0] = 0;
        } catch (RuntimeException e) {
            return false;
        }
        try {
            if (ranBefore == null) {
                LOG.warn("log4j's recursion depth on thread {} was {} (a StackOverflowError inside a log call was caught by mod code, so every "
                        + "later log call on this thread threw); reset to 0", Thread.currentThread().getName(), was);
            } else {
                LOG.warn("log4j's recursion depth on thread {} was {} after {} (it caught a StackOverflowError inside a log call, so every later "
                        + "log call on this thread threw, other mods' and the layer's included); reset to 0", Thread.currentThread().getName(), was,
                        ranBefore);
            }
        } catch (Throwable ignored) {
            // the warning is a courtesy
        }
        return true;
    }

    /** This thread's depth counter, for tests; null when log4j is absent or changed its internals. */
    static int[] depthForTest() {
        return DEPTH == null ? null : DEPTH.get();
    }

    /**
     * log4j's private static thread-local of the recursion depth ({@code AbstractLogger.recursionDepthHolder}), read through
     * {@code Unsafe} because log4j's module does not open its package. Null when log4j is absent or changed its internals.
     */
    @SuppressWarnings({"unchecked", "removal", "deprecation"})
    private static ThreadLocal<int[]> depthHolder() {
        try {
            Class<?> logger = Class.forName("org.apache.logging.log4j.spi.AbstractLogger");
            Field holder = null;
            for (Field f : logger.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == ThreadLocal.class) {
                    holder = f;
                    if (f.getName().toLowerCase(java.util.Locale.ROOT).contains("recursion")) break;
                }
            }
            if (holder == null) return null;
            Field theUnsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) theUnsafe.get(null);
            Object value = unsafe.getObject(unsafe.staticFieldBase(holder), unsafe.staticFieldOffset(holder));
            return value instanceof ThreadLocal<?> t ? (ThreadLocal<int[]>) t : null;
        } catch (Throwable t) {
            return null;
        }
    }
}
