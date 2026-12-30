package dev.modding.legacyconnector.core.pack;

import dev.modding.legacyconnector.core.SafeLog;
import dev.modding.legacyconnector.core.event.ReflectiveEventBus;
import dev.modding.legacyconnector.core.perf.LegacySlot;
import dev.modding.legacyconnector.core.perf.LegacyStateSlot;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class PackSpillPerfTest {

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface Sub {}

    static class TestEvent {
        boolean canceled;
    }

    private static final ReflectiveEventBus.Adapter TEST_ADAPTER = new ReflectiveEventBus.Adapter() {
        @Override
        public Class<Sub> subscribeAnnotation() {
            return Sub.class;
        }

        @Override
        public Class<?> eventBaseClass() {
            return TestEvent.class;
        }

        @Override
        public int priority(java.lang.annotation.Annotation subscribe) {
            return 0;
        }

        @Override
        public boolean receiveCanceled(java.lang.annotation.Annotation subscribe) {
            return false;
        }

        @Override
        public boolean isCanceled(Object event) {
            return ((TestEvent) event).canceled;
        }
    };

    @Test
    void spillAllEagerlyReleasesHeapArraysWithoutPriorReadsAndRestoresExactBytes(@TempDir Path tempDir) throws Exception {
        PackSpill spill = new PackSpill("perf_test_pack", tempDir);
        Map<String, Supplier<byte[]>> files = new LinkedHashMap<>();

        byte[] largeA = new byte[8192];
        byte[] largeB = new byte[90_000]; // larger than 64 KB batch buffer to exercise direct write path too
        Arrays.fill(largeA, (byte) 0x5A);
        for (int i = 0; i < largeB.length; i++) largeB[i] = (byte) (i * 31 + 7);
        byte[] expectedA = largeA.clone();
        byte[] expectedB = largeB.clone();
        byte[] small = "tiny".getBytes(StandardCharsets.UTF_8);

        WeakReference<byte[]> refA = putEphemeral(files, "assets/test/models/block/a.json", largeA);
        WeakReference<byte[]> refB = putEphemeral(files, "assets/test/textures/block/b.png", largeB);
        largeA = null;
        largeB = null;

        files.put("assets/test/models/block/small.json", () -> small);
        AtomicInteger dynamicReads = new AtomicInteger();
        files.put("assets/minecraft/atlases/blocks.json", (PackSpill.Uncached) () ->
                ("dynamic-" + dynamicReads.incrementAndGet()).getBytes(StandardCharsets.UTF_8));

        // Spill eagerly without reading any model first (simulates ModernFix dynamic_resources).
        spill.spillAll(files);

        for (int i = 0; i < 10 && (refA.get() != null || refB.get() != null); i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertNull(refA.get(), "Spilled 8 KB entry should release its heap byte[] before first get()");
        assertNull(refB.get(), "Spilled 90 KB entry should release its heap byte[] before first get()");

        // Subsequent on-demand reads must return the exact bytes from the scratch file.
        assertArrayEquals(expectedA, files.get("assets/test/models/block/a.json").get());
        assertArrayEquals(expectedB, files.get("assets/test/textures/block/b.png").get());
        assertArrayEquals(small, files.get("assets/test/models/block/small.json").get());
        assertEquals("dynamic-1", new String(files.get("assets/minecraft/atlases/blocks.json").get(), StandardCharsets.UTF_8));
        assertEquals("dynamic-2", new String(files.get("assets/minecraft/atlases/blocks.json").get(), StandardCharsets.UTF_8));
    }

    private static WeakReference<byte[]> putEphemeral(Map<String, Supplier<byte[]>> files, String key, byte[] payload) {
        WeakReference<byte[]> ref = new WeakReference<>(payload);
        files.put(key, () -> payload);
        return ref;
    }

    @Test
    void safeLogTwoPartFastPathDoesNotTriggerOnHealthyThreadAndReflectiveBusDispatchesCleanly() {
        assertFalse(SafeLog.repairAfter("legacy event handler ", "HealthyHandler"));

        ReflectiveEventBus bus = new ReflectiveEventBus("perf-test", TEST_ADAPTER);
        AtomicInteger calls = new AtomicInteger();
        Object subscriber = new Object() {
            @Sub
            public void onEvent(TestEvent e) {
                if (calls.incrementAndGet() == 2) e.canceled = true;
            }
        };
        bus.register(subscriber);
        assertTrue(bus.hasListeners(TestEvent.class));
        assertFalse(bus.post(new TestEvent()));
        assertTrue(bus.post(new TestEvent()));
        assertEquals(2, calls.get());
    }

    @Test
    void legacySlotInterfacesSupport1122FastPathDefaults() {
        LegacySlot defaultSlot = new LegacySlot() {
            private Object s1710;
            @Override public Object legacyconnector$slot1710() { return s1710; }
            @Override public void legacyconnector$setSlot1710(Object value) { this.s1710 = value; }
        };
        assertNull(defaultSlot.legacyconnector$slot1122());
        defaultSlot.legacyconnector$setSlot1122("noop");
        assertNull(defaultSlot.legacyconnector$slot1122());

        LegacyStateSlot stateSlot = new LegacyStateSlot() {
            private int m1710;
            private Object s1122;
            @Override public int legacyconnector$meta1710() { return m1710; }
            @Override public void legacyconnector$setMeta1710(int metaPlusOne) { this.m1710 = metaPlusOne; }
            @Override public Object legacyconnector$state1122() { return s1122; }
            @Override public void legacyconnector$setState1122(Object value) { this.s1122 = value; }
        };
        stateSlot.legacyconnector$setState1122("cached_state");
        assertEquals("cached_state", stateSlot.legacyconnector$state1122());
    }
}
