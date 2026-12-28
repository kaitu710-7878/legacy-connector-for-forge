package legacyconnector.v1_12_2.net.minecraft.client.renderer;

/** 1.12.2 Tessellator: the shared buffer builder, drawn into the active render context on {@link #draw()}. */
public class Tessellator {
    private final BufferBuilder buffer;
    private final WorldVertexBufferUploader vboUploader = new WorldVertexBufferUploader();
    private static final Tessellator INSTANCE = new Tessellator(2097152);
    /**
     * Off-render-thread Tessellator (Embeddium / Sodium parallel chunk-meshing workers, background model baking):
     * isolates each worker thread from the render thread's shared BufferBuilder so concurrent chunk builds never collide.
     */
    private static final ThreadLocal<Tessellator> WORKER = ThreadLocal.withInitial(() -> new Tessellator(262144));

    private static boolean onMainOrUninitRenderThread() {
        try {
            return com.mojang.blaze3d.systems.RenderSystem.isOnRenderThreadOrInit();
        } catch (RuntimeException | LinkageError e) {
            return true;
        }
    }

    public static Tessellator getInstance() {
        return onMainOrUninitRenderThread() ? INSTANCE : WORKER.get();
    }

    public Tessellator(int bufferSize) {
        buffer = new BufferBuilder(bufferSize);
    }

    public void draw() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("BB.draw", buffer);
        buffer.finishDrawing();
        vboUploader.draw(buffer);
    }

    public BufferBuilder getBuffer() {
        return buffer;
    }

    /** Leaves a draw a failed legacy renderer began and never ended (see the render context setup). */
    public static void mcc$reset() {
        Tessellator current = getInstance();
        if (current.buffer.isDrawing) current.buffer.mcc$abort();
    }
}
