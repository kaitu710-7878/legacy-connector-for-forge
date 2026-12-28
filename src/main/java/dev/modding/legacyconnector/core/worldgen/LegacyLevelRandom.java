package dev.modding.legacyconnector.core.worldgen;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A server level's random as legacy features saw it. Up to 1.18.2 {@code Level.random} was a {@code java.util.Random}, safe to draw from any thread,
 * and legacy features drew from it while chunks generated off the server thread, often through vanilla code they ran there: Productive Bees creates
 * the bee of a solitary nest with the real level, and vanilla's bee goals draw from {@code level.random} in their constructors. Since 1.19 the level's
 * random belongs to the server thread (C2ME checks it and throws; without C2ME the draws race). While a hosted legacy mod's feature places on a
 * generation thread ({@link LegacyFeatureGuard#inLegacyFeature}), draws from the level's random go to a random of that thread; every other draw,
 * vanilla's and every modern mod's included, goes to the level's own random unchanged, so C2ME still reports their off-thread draws.
 */
public final class LegacyLevelRandom implements RandomSource {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/LevelRandom");
    private static final ThreadLocal<RandomSource> THREAD_RANDOM =
            ThreadLocal.withInitial(() -> RandomSource.create(java.util.concurrent.ThreadLocalRandom.current().nextLong()));

    final RandomSource level;
    /** whether the calling thread is the level's own (the server thread) */
    private final java.util.function.BooleanSupplier onOwnThread;

    LegacyLevelRandom(RandomSource level, java.util.function.BooleanSupplier onOwnThread) {
        this.level = level;
        this.onOwnThread = onOwnThread;
    }

    private static volatile boolean installed;

    /** Wraps the random of every server level as it loads (before other load listeners map it; {@code Random1182} keys the wrapper). */
    public static void install() {
        if (installed) return;
        installed = true;
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(net.minecraftforge.eventbus.api.EventPriority.HIGHEST,
                (net.minecraftforge.event.level.LevelEvent.Load e) -> {
                    if (e.getLevel() instanceof ServerLevel level) wrap(level);
                });
    }

    private static volatile java.lang.reflect.Field randomField;

    static void wrap(ServerLevel level) {
        if (level.random instanceof LegacyLevelRandom) return;
        try {
            java.lang.reflect.Field f = randomField;
            if (f == null) {
                f = dev.modding.legacyconnector.core.util.SrgReflect.field(net.minecraft.world.level.Level.class, "random");
                dev.modding.legacyconnector.compat.jdk.ReflectionCompat.setAccessible(f, true);
                randomField = f;
            }
            MinecraftServer server = level.getServer();
            f.set(level, new LegacyLevelRandom(level.random, server::isSameThread));
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warn("Could not give level {} a random legacy features can draw from off the server thread ({}): such draws stay on the level's random",
                    level.dimension().location(), e.toString());
        }
    }

    /** The random a draw goes to on this thread. */
    RandomSource current() {
        if (onOwnThread.getAsBoolean()) return level;
        if (LegacyFeatureGuard.inLegacyFeature() || dev.modding.legacyconnector.core.LegacyOffThread.allowOffThreadRandom()) {
            return THREAD_RANDOM.get();
        }
        return level;
    }

    @Override
    public RandomSource fork() {
        return current().fork();
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        return current().forkPositional();
    }

    @Override
    public void setSeed(long seed) {
        current().setSeed(seed);
    }

    @Override
    public int nextInt() {
        return current().nextInt();
    }

    @Override
    public int nextInt(int bound) {
        return current().nextInt(bound);
    }

    @Override
    public int nextIntBetweenInclusive(int min, int max) {
        return current().nextIntBetweenInclusive(min, max);
    }

    @Override
    public int nextInt(int origin, int bound) {
        return current().nextInt(origin, bound);
    }

    @Override
    public long nextLong() {
        return current().nextLong();
    }

    @Override
    public boolean nextBoolean() {
        return current().nextBoolean();
    }

    @Override
    public float nextFloat() {
        return current().nextFloat();
    }

    @Override
    public double nextDouble() {
        return current().nextDouble();
    }

    @Override
    public double nextGaussian() {
        return current().nextGaussian();
    }

    @Override
    public double triangle(double center, double spread) {
        return current().triangle(center, spread);
    }

    @Override
    public void consumeCount(int count) {
        current().consumeCount(count);
    }
}
