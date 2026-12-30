package dev.modding.legacyconnector.core.perf;

import dev.modding.legacyconnector.core.LegacyLifecycle;
import dev.modding.legacyconnector.v1_12_2.client.EarlyPackProgress;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.ImmediateWindowHandler;

/**
 * Throttled window event pump for long synchronous work on the client main/render thread
 * (legacy mod lifecycle phases and initial generated resource pack construction) so Windows DWM
 * does not mark the game window "Not Responding" during multi-second startup loads.
 */
public final class WindowPulse {
    private static final long INTERVAL_NS = 50_000_000L;
    private static volatile long nextPulseNs;
    private static final ThreadLocal<Boolean> PULSING = new ThreadLocal<>();

    private WindowPulse() {}

    /**
     * Whether {@link ImmediateWindowHandler#renderTick()} is allowed in the current lifecycle phase.
     * Calling it after Forge's early display hands off to Minecraft (for example during world load
     * when {@code Minecraft.getOverlay() == null}) clears the framebuffer to Mojang red and emits
     * OpenGL errors on an active game context.
     */
    static boolean canTickEarlyWindow(boolean earlyPackActive, boolean registrationOpen) {
        return !earlyPackActive && registrationOpen;
    }

    public static void pulse() {
        long now = System.nanoTime();
        if (now < nextPulseNs) return;
        if (!FMLEnvironment.dist.isClient()) {
            nextPulseNs = now + 60_000_000_000L;
            return;
        }
        String threadName = Thread.currentThread().getName();
        if (!"Render thread".equals(threadName) && !"main".equals(threadName)) return;
        if (Boolean.TRUE.equals(PULSING.get())) return;
        nextPulseNs = now + INTERVAL_NS;
        PULSING.set(Boolean.TRUE);
        try {
            Client.pulse();
        } catch (Throwable ignored) {
            // Window polling is strictly best-effort and must never affect loading.
        } finally {
            PULSING.remove();
        }
    }

    private static final class Client {
        static void pulse() {
            boolean earlyPack = EarlyPackProgress.pulseIfActive();
            if (canTickEarlyWindow(earlyPack, LegacyLifecycle.isRegistrationOpen())) {
                ImmediateWindowHandler.renderTick();
            }
        }
    }
}
