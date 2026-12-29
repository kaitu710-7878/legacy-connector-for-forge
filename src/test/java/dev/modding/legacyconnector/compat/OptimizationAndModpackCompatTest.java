package dev.modding.legacyconnector.compat;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.modding.legacyconnector.core.FarChunkSets;
import dev.modding.legacyconnector.core.LegacyOffThread;
import dev.modding.legacyconnector.v1_12_2.client.RenderShift1122;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Regression tests for ATM9 & optimization mod compatibility:
 * Embeddium/Oculus/Chloride mixin conflict prevention, HariEntity/FastChunkGen multithreaded random
 * and active-container isolation, thread-confined RenderWorldLast state, and concurrent FarChunkSets reads.
 */
class OptimizationAndModpackCompatTest {

    @Test
    void legacyLevelRandomIsolatesOffThreadWorkersFromMainThreadRandom() throws Exception {
        Thread mainServerThread = Thread.currentThread();
        // RandomSource.create(seed) returns vanilla's LegacyRandomSource with ThreadingDetector enabled!
        RandomSource mainRandom = RandomSource.create(12345L);
        Class<?> wrapperCls = Class.forName("dev.modding.legacyconnector.core.worldgen.LegacyLevelRandom");
        Constructor<?> ctor = wrapperCls.getDeclaredConstructor(RandomSource.class, BooleanSupplier.class);
        ctor.setAccessible(true);
        RandomSource wrapped = (RandomSource) ctor.newInstance(mainRandom, (BooleanSupplier) () -> Thread.currentThread() == mainServerThread);

        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 6; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    LegacyOffThread.enter();
                    try {
                        for (int i = 0; i < 2000; i++) {
                            wrapped.nextInt(100);
                            wrapped.nextDouble();
                        }
                    } finally {
                        LegacyOffThread.exit();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (int i = 0; i < 2000; i++) {
                wrapped.nextInt(100);
                wrapped.nextFloat();
            }
            for (Future<?> f : futures) {
                assertDoesNotThrow(() -> f.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void farChunkSetsConcurrentReadsAndWritesStayConsistent() throws Exception {
        FarChunkSets<String> sets = new FarChunkSets<>(new FarChunkSets.Game<>() {
            @Override public boolean inView(String player, long pos) { return false; }
            @Override public boolean gone(String player) { return false; }
            @Override public void hold(String player, long pos) {}
            @Override public void free(String player, long pos) {}
            @Override public void tell(String player, long pos, boolean keep) {}
            @Override public void send(String player, long pos) {}
            @Override public void forget(String player, long pos) {}
        });

        assertFalse(sets.hasWatched());
        assertNull(sets.appendWatchers(42L, List.of("main")));

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> readers = new ArrayList<>();
            for (int r = 0; r < 4; r++) {
                readers.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < 1500; i++) {
                        List<String> out = sets.appendWatchers(i % 16, List.of("base"));
                        if (out != null) assertTrue(out.contains("base"));
                        sets.watched();
                    }
                    return null;
                }));
            }
            start.countDown();
            var watchMethod = FarChunkSets.class.getDeclaredMethod("watch", Object.class, long.class);
            var unwatchMethod = FarChunkSets.class.getDeclaredMethod("unwatch", Object.class, long.class);
            watchMethod.setAccessible(true);
            unwatchMethod.setAccessible(true);
            for (int i = 0; i < 500; i++) {
                String p = "p" + (i % 4);
                long chunk = i % 16;
                watchMethod.invoke(sets, p, chunk);
                if (i % 2 == 1) unwatchMethod.invoke(sets, p, chunk);
            }
            for (Future<?> f : readers) {
                assertDoesNotThrow(() -> f.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void loadControllerOffThreadActiveContainerDoesNotClobberMainThread() throws Exception {
        var main1122 = new legacyconnector.v1_12_2.net.minecraftforge.fml.common.DummyModContainer();
        var worker1122 = new legacyconnector.v1_12_2.net.minecraftforge.fml.common.DummyModContainer();
        legacyconnector.v1_12_2.net.minecraftforge.fml.common.LoadController.mcc$setActive(main1122);
        try {
            ExecutorService single = Executors.newSingleThreadExecutor();
            try {
                single.submit(() -> {
                    LegacyOffThread.enter();
                    try {
                        legacyconnector.v1_12_2.net.minecraftforge.fml.common.LoadController.mcc$setActive(worker1122);
                        assertSame(worker1122, legacyconnector.v1_12_2.net.minecraftforge.fml.common.LoadController.mcc$active());
                    } finally {
                        legacyconnector.v1_12_2.net.minecraftforge.fml.common.LoadController.mcc$setActive(null);
                        LegacyOffThread.exit();
                    }
                }).get(5, TimeUnit.SECONDS);
            } finally {
                single.shutdownNow();
            }
            assertSame(main1122, legacyconnector.v1_12_2.net.minecraftforge.fml.common.LoadController.mcc$active());
        } finally {
            legacyconnector.v1_12_2.net.minecraftforge.fml.common.LoadController.mcc$setActive(null);
        }
    }

    @Test
    void renderShift1122WorldLastIsConfinedToRenderThread() throws Exception {
        RenderShift1122.setWorldLast(true);
        try {
            assertTrue(RenderShift1122.inWorldLast());
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                boolean offThreadSeesWorldLast = worker.submit(RenderShift1122::inWorldLast).get(5, TimeUnit.SECONDS);
                assertFalse(offThreadSeesWorldLast, "Background server/HariEntity worker must never see client RenderWorldLast state");
            } finally {
                worker.shutdownNow();
            }
        } finally {
            RenderShift1122.setWorldLast(false);
        }
        assertFalse(RenderShift1122.inWorldLast());
    }

    @Test
    void mainMixinConfigHasNoDuplicatesNoOverwritesAndNoRedirects() throws Exception {
        for (String configName : List.of("legacyconnector.mixins.json", "legacyconnector.compat.mixins.json")) {
            JsonObject root;
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(configName)) {
                assertNotNull(in, "Missing mixin config " + configName);
                root = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
            String pkg = root.get("package").getAsString().replace('.', '/') + "/";
            boolean mainConfig = "legacyconnector.mixins.json".equals(configName);
            for (String section : List.of("mixins", "client", "server", "legacyconnector_guarded")) {
                if (!root.has(section)) continue;
                JsonArray arr = root.getAsJsonArray(section);
                Set<String> seen = new HashSet<>();
                for (JsonElement el : arr) {
                    String entry = el.getAsString();
                    assertTrue(seen.add(entry), "Duplicate mixin entry '" + entry + "' in " + configName + "#" + section);
                    String classRes = pkg + entry.replace('.', '/') + ".class";
                    try (InputStream classIn = getClass().getClassLoader().getResourceAsStream(classRes)) {
                        assertNotNull(classIn, "Compiled mixin class missing: " + classRes);
                        ClassNode node = new ClassNode();
                        new ClassReader(classIn.readAllBytes()).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                        int mixinPriority = 1000;
                        List<AnnotationNode> classAnns = new ArrayList<>();
                        if (node.visibleAnnotations != null) classAnns.addAll(node.visibleAnnotations);
                        if (node.invisibleAnnotations != null) classAnns.addAll(node.invisibleAnnotations);
                        for (AnnotationNode ann : classAnns) {
                            if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(ann.desc) && ann.values != null) {
                                for (int i = 0; i + 1 < ann.values.size(); i += 2) {
                                    if ("priority".equals(ann.values.get(i)) && ann.values.get(i + 1) instanceof Integer p) {
                                        mixinPriority = p;
                                    }
                                }
                            }
                        }
                        for (MethodNode m : node.methods) {
                            List<AnnotationNode> anns = new ArrayList<>();
                            if (m.visibleAnnotations != null) anns.addAll(m.visibleAnnotations);
                            if (m.invisibleAnnotations != null) anns.addAll(m.invisibleAnnotations);
                            for (AnnotationNode ann : anns) {
                                assertNotNull(ann.desc);
                                assertFalse("Lorg/spongepowered/asm/mixin/Overwrite;".equals(ann.desc),
                                        "Non-composable @Overwrite forbidden in " + entry + "." + m.name);
                                if (mainConfig) {
                                    assertFalse("Lorg/spongepowered/asm/mixin/injection/Redirect;".equals(ann.desc),
                                            "Non-composable @Redirect forbidden in main config mixin " + entry + "." + m.name);
                                }
                                if ("Lorg/spongepowered/asm/mixin/injection/ModifyConstant;".equals(ann.desc)) {
                                    assertFalse(true,
                                            "Exclusive @ModifyConstant forbidden in " + entry + "." + m.name
                                                    + " (conflicts with native modpack @ModifyConstant mixins such as Anvil Never Too Expensive, I'm Fast, TooFast, Nolijium; use @ModifyExpressionValue(at = @At(value = \"CONSTANT\", ...)) instead)");
                                }
                            }
                        }
                    }
                }
            }
            if ("legacyconnector.compat.mixins.json".equals(configName)) {
                List<String> clientNames = new ArrayList<>();
                for (JsonElement el : root.getAsJsonArray("client")) clientNames.add(el.getAsString());
                assertTrue(clientNames.contains("EmbeddiumMeshingHeldFluidMixin"));
                assertTrue(clientNames.contains("EmbeddiumSliceHeldFluidMixin"));
            }
        }
        // Guard against stale META-INF/services entries (e.g. deleted Forestry CE plugin) that crash ServiceLoader on startup.
        assertNull(getClass().getClassLoader().getResource("META-INF/services/forestry.api.plugin.IForestryPlugin"),
                "Stale META-INF/services/forestry.api.plugin.IForestryPlugin must not exist without LegacyForestryPlugin");

        // Guard against widening private vanilla methods overwritten by Canary / Lithium / Radium via PRIVATE @Overwrite.
        try (InputStream atIn = getClass().getClassLoader().getResourceAsStream("META-INF/accesstransformer.cfg")) {
            assertNotNull(atIn, "Missing META-INF/accesstransformer.cfg");
            String atText = new String(atIn.readAllBytes(), StandardCharsets.UTF_8);
            assertFalse(atText.contains("m_157582_"),
                    "PersistentEntitySectionManager.m_157582_ (processPendingLoads) must not be widened in accesstransformer.cfg (breaks Canary PRIVATE @Overwrite)");
            assertFalse(atText.contains("m_156406_"),
                    "LevelChunk.m_156406_ (updateBlockEntityTicker) must not be widened in accesstransformer.cfg");
        }
    }
}
