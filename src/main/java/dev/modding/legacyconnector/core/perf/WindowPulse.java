package dev.modding.legacyconnector.core.perf;

import dev.modding.legacyconnector.v1_12_2.client.EarlyPackProgress;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.ImmediateWindowHandler;

/**
 * Throttled window event pump for long synchronous work on the client main/render thread
 * (legacy mod lifecycle phases and generated resource pack construction) so Windows DWM
 * does not mark the game window "Not Responding" during multi-second loads.
 */
public final class WindowPulse {
    private static final long INTERVAL_NS = 50_000_000L;
    private static volatile long nextPulseNs;
    private static final ThreadLocal<Boolean> PULSING = new ThreadLocal<>();

    private WindowPulse() {}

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
            if (EarlyPackProgress.pulseIfActive()) return;
            // During RegisterEvent (before Minecraft.<init> finishes ClientModLoader.begin),
            // ModWorkManager normally calls ImmediateWindowHandler.renderTick() between tasks.
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc == null || mc.getOverlay() == null) {
                ImmediateWindowHandler.renderTick();
            }
        }
    }
}
