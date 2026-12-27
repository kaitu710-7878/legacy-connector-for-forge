package dev.modding.legacyconnector.core.pack;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeneratedPackBuildingTest {

    @Test
    void buildingFlagIsPerThreadAndSupportsNesting() throws Exception {
        assertFalse(GeneratedPack.building());

        CountDownLatch insideOuter = new CountDownLatch(1);
        CountDownLatch allowExit = new CountDownLatch(1);
        AtomicBoolean observedOnOtherThread = new AtomicBoolean(true);

        Thread worker = new Thread(() -> GeneratedPack.whileBuilding(() -> {
            assertTrue(GeneratedPack.building());
            GeneratedPack.whileBuilding(() -> assertTrue(GeneratedPack.building()));
            assertTrue(GeneratedPack.building());
            insideOuter.countDown();
            try {
                allowExit.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }), "test-pack-builder");

        worker.start();
        assertTrue(insideOuter.await(5, TimeUnit.SECONDS));
        observedOnOtherThread.set(GeneratedPack.building());
        allowExit.countDown();
        worker.join(5000);

        assertFalse(observedOnOtherThread.get(), "A pack build on another thread must not suppress texture binds on the render thread");
        assertFalse(GeneratedPack.building());
    }

    @Test
    void buildingFlagResetsWhenActionThrows() {
        assertFalse(GeneratedPack.building());
        assertThrows(IllegalStateException.class, () -> GeneratedPack.whileBuilding(() -> {
            assertTrue(GeneratedPack.building());
            throw new IllegalStateException("boom");
        }));
        assertFalse(GeneratedPack.building());
    }
}
