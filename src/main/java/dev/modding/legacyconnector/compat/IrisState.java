package dev.modding.legacyconnector.compat;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Iris's state, read reflectively so Legacy Connector does not depend on Iris: whether a shader pack renders right now
 * ({@code IrisApi.getInstance().isShaderPackInUse()}), whether the shadow pass is being drawn ({@code isRenderingShadowPass()}),
 * and the class Iris's batched entity rendering sorts a render type into ({@code BlendingStateHolder}). Everything answers
 * "no Iris" when Iris is not installed or its API cannot be reached.
 */
public final class IrisState {
    private static volatile boolean resolved;
    private static MethodHandle inUse, shadowPass, currentPack;
    /** {@code Iris.getPipelineManager()}, {@code getPipelineNullable()}, {@code ShaderRenderingPipeline.shouldOverrideShaders()}; null when unreachable. */
    private static MethodHandle pipelineManager, pipelineNullable, overridesShaders;
    private static Class<?> shaderPipeline;
    private static ThreadLocal<Boolean> skipExtension;
    private static Class<?> blendingHolder;
    private static MethodHandle getTransparency, setTransparency, transparencyValueOf;
    private static volatile boolean groupsResolved;
    private static Class<?> groupable, wrapper;
    private static MethodHandle maybeStartGroup, endGroup, original;
    /** {@code render.irisCompat}: the adaptations of legacy rendering to a shader pack (see docs/wiki/Rendering.md). */
    private static final boolean COMPAT = dev.modding.legacyconnector.core.LegacyConfig.renderIrisCompat();

    private IrisState() {}

    public static Boolean shaderPackInUse() {
        if (!resolved) resolve();
        if (inUse == null) return null;
        try {
            return (boolean) inUse.invoke();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Iris is installed and its API answers. */
    public static boolean installed() {
        if (!resolved) resolve();
        return inUse != null;
    }

    /**
     * A shader pack renders, or (before the world's pipeline exists: mod loading, the title screen) Iris has loaded one ({@code Iris.getCurrentPack()},
     * present only while shaders are on and a pack is chosen). Null without Iris.
     */
    public static Boolean shadersOn() {
        Boolean now = shaderPackInUse();
        if (now == null) return null;
        if (now) return true;
        if (currentPack == null) return false;
        try {
            return ((java.util.Optional<?>) currentPack.invoke()).isPresent();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Runs {@code make} (constructing a {@code BufferBuilder}) so that Iris keeps the vertex format it is given: with a shader pack, Iris widens every
     * {@code BLOCK} / {@code NEW_ENTITY} builder made during level rendering to its own terrain / entity format ({@code ImmediateState.skipExtension}
     * off). A legacy mod's own builder (its {@code new BufferBuilder(capacity)}) is read back byte by byte in the format the mod asked for, so it must
     * keep that format. Plain {@code make.get()} without Iris.
     */
    public static <T> T unextended(java.util.function.Supplier<T> make) {
        if (!resolved) resolve();
        ThreadLocal<Boolean> skip = skipExtension;
        if (skip == null) return make.get();
        Boolean before = skip.get();
        skip.set(Boolean.TRUE);
        try {
            return make.get();
        } finally {
            skip.set(before);
        }
    }

    /** A shader pack is in use and legacy rendering adapts to it ({@code render.irisCompat}). */
    public static boolean compatPack() {
        if (!COMPAT) return false;
        Boolean b = shaderPackInUse();
        return b != null && b;
    }

    /**
     * A shader pack is in use, Iris replaces the core shaders right now and legacy rendering adapts to it ({@code render.irisCompat}): Iris's
     * {@code ShaderRenderingPipeline.shouldOverrideShaders()}, true while it renders the level into its own targets. Outside that (a screen, the HUD)
     * Iris draws with the game's core shaders, and any other program draws as without a pack. When that answer cannot be read, {@link #compatPack}.
     */
    public static boolean overridingShaders() {
        if (!compatPack()) return false;
        MethodHandle manager = pipelineManager, nullable = pipelineNullable, overrides = overridesShaders;
        if (manager == null || nullable == null || overrides == null) return true;
        try {
            Object pipeline = nullable.invoke(manager.invoke());
            return shaderPipeline.isInstance(pipeline) && (boolean) overrides.invoke(pipeline);
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * Iris draws its shadow map right now (entities and block entities, legacy renderers included, are drawn a second time
     * from the sun) and legacy rendering adapts to it ({@code render.irisCompat}). Only meaningful on the render thread.
     */
    public static boolean compatShadowPass() {
        return COMPAT && shadowPass();
    }

    /** Iris draws its shadow map right now. */
    public static boolean shadowPass() {
        if (!resolved) resolve();
        if (shadowPass == null) return false;
        try {
            return (boolean) shadowPass.invoke();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Puts a render type into one of the classes Iris's batched entity rendering draws in order (OPAQUE, OPAQUE_DECAL,
     * GENERAL_TRANSPARENT, DECAL, WATER_MASK, LINES): Iris classifies by the vanilla state shards it knows, so a type with a
     * state shard of its own fell into the general class. No-op without Iris.
     */
    public static void setBatchingClass(Object renderType, String transparencyType) {
        if (!resolved) resolve();
        if (setTransparency == null || !blendingHolder.isInstance(renderType)) return;
        try {
            setTransparency.invoke(renderType, transparencyValueOf.invoke(transparencyType));
        } catch (Throwable t) {
            // older or newer Iris without this class: its own classification stays
        }
    }

    /** Gives a render type that wraps another the class Iris's batched rendering gave the wrapped one. */
    public static void copyBatchingClass(Object from, Object to) {
        if (!resolved) resolve();
        if (getTransparency == null || !blendingHolder.isInstance(from) || !blendingHolder.isInstance(to)) return;
        try {
            setTransparency.invoke(to, getTransparency.invoke(from));
        } catch (Throwable t) {
            // keep Iris's own classification
        }
    }

    /** Put an opaque render type in Iris's blended class to retain request order. */
    public static void liftToBlended(Object renderType) {
        if (!resolved) resolve();
        if (getTransparency == null || !blendingHolder.isInstance(renderType)) return;
        try {
            Object now = getTransparency.invoke(renderType);
            if (now instanceof Enum<?> e && e.name().startsWith("OPAQUE")) setBatchingClass(renderType, "GENERAL_TRANSPARENT");
        } catch (Throwable t) {
            // keep Iris's own classification
        }
    }

    /** Whether this buffer source is Iris's ordered batching source. */
    public static boolean batches(Object source) {
        if (!groupsResolved) resolveGroups();
        return groupable != null && groupable.isInstance(source);
    }

    /** Starts an Iris batch group, where render types retain request order. */
    public static boolean startGroup(Object source) {
        try {
            return batches(source) && (boolean) maybeStartGroup.invoke(source);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void endGroup(Object source) {
        try {
            if (batches(source)) endGroup.invoke(source);
        } catch (Throwable t) {
            // group already ended
        }
    }

    private static Class<?> firstClass(String... names) throws ClassNotFoundException {
        ClassNotFoundException last = null;
        for (String name : names) {
            try {
                return Class.forName(name);
            } catch (ClassNotFoundException e) {
                last = e;
            }
        }
        throw last != null ? last : new ClassNotFoundException();
    }

    private static synchronized void resolveGroups() {
        if (groupsResolved) return;
        try {
            Class<?> c = firstClass(
                    "net.irisshaders.batchedentityrendering.impl.Groupable",
                    "net.coderbot.batchedentityrendering.impl.Groupable");
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            maybeStartGroup = lookup.findVirtual(c, "maybeStartGroup", MethodType.methodType(boolean.class));
            endGroup = lookup.findVirtual(c, "endGroup", MethodType.methodType(void.class));
            groupable = c;
        } catch (Throwable t) {
            groupable = null;
        }
        try {
            Class<?> c = firstClass(
                    "net.irisshaders.iris.layer.BufferSourceWrapper",
                    "net.coderbot.iris.layer.BufferSourceWrapper");
            original = MethodHandles.publicLookup().findVirtual(c, "getOriginal",
                    MethodType.methodType(net.minecraft.client.renderer.MultiBufferSource.class));
            wrapper = c;
        } catch (Throwable t) {
            wrapper = null;
        }
        groupsResolved = true;
    }

    public static net.minecraft.client.renderer.MultiBufferSource unwrapped(net.minecraft.client.renderer.MultiBufferSource buffers) {
        if (!groupsResolved) resolveGroups();
        try {
            for (int i = 0; i < 4 && wrapper != null && wrapper.isInstance(buffers); i++)
                buffers = (net.minecraft.client.renderer.MultiBufferSource) original.invoke(buffers);
        } catch (Throwable t) {
            // keep the current source
        }
        return buffers;
    }

    private static synchronized void resolve() {
        if (resolved) return;
        try {
            Class<?> api = firstClass("net.irisshaders.iris.api.v0.IrisApi", "net.coderbot.iris.api.v0.IrisApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            inUse = lookup.findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class)).bindTo(instance);
            try {
                shadowPass = lookup.findVirtual(api, "isRenderingShadowPass", MethodType.methodType(boolean.class)).bindTo(instance);
            } catch (ReflectiveOperationException e) {
                shadowPass = null;
            }
            Class<?> irisMain = null;
            try {
                irisMain = firstClass("net.irisshaders.iris.Iris", "net.coderbot.iris.Iris");
                currentPack = lookup.findStatic(irisMain, "getCurrentPack", MethodType.methodType(java.util.Optional.class));
            } catch (Throwable e) {
                currentPack = null;
            }
            try {
                if (irisMain == null) irisMain = firstClass("net.irisshaders.iris.Iris", "net.coderbot.iris.Iris");
                Class<?> managerClass = firstClass(
                        "net.irisshaders.iris.pipeline.PipelineManager",
                        "net.coderbot.iris.pipeline.PipelineManager");
                Class<?> worldPipeline = firstClass(
                        "net.irisshaders.iris.pipeline.WorldRenderingPipeline",
                        "net.coderbot.iris.pipeline.WorldRenderingPipeline");
                Class<?> pipeline = firstClass(
                        "net.irisshaders.iris.pipeline.ShaderRenderingPipeline",
                        "net.coderbot.iris.pipeline.ShaderRenderingPipeline",
                        "net.coderbot.iris.pipeline.newshader.NewWorldRenderingPipeline",
                        worldPipeline.getName());
                MethodHandle manager = lookup.findStatic(irisMain, "getPipelineManager", MethodType.methodType(managerClass))
                        .asType(MethodType.methodType(Object.class));
                MethodHandle nullable = lookup.findVirtual(managerClass, "getPipelineNullable",
                        MethodType.methodType(worldPipeline))
                        .asType(MethodType.methodType(Object.class, Object.class));
                MethodHandle overrides = lookup.findVirtual(pipeline, "shouldOverrideShaders", MethodType.methodType(boolean.class))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                shaderPipeline = pipeline;
                pipelineManager = manager;
                pipelineNullable = nullable;
                overridesShaders = overrides;
            } catch (Throwable e) {
                pipelineManager = null; // another Iris/Oculus: overridingShaders() answers as compatPack()
            }
        } catch (Throwable t) {
            inUse = null; // no Iris / Oculus
            shadowPass = null;
        }
        try {
            Class<?> immediate = firstClass(
                    "net.irisshaders.iris.vertices.ImmediateState",
                    "net.coderbot.iris.vertices.ImmediateState");
            @SuppressWarnings("unchecked")
            ThreadLocal<Boolean> skip = (ThreadLocal<Boolean>) immediate.getField("skipExtension").get(null);
            skipExtension = skip;
        } catch (Throwable t) {
            skipExtension = null; // no Iris/Oculus, or it no longer widens formats this way
        }
        try {
            Class<?> holder = firstClass(
                    "net.irisshaders.batchedentityrendering.impl.BlendingStateHolder",
                    "net.coderbot.batchedentityrendering.impl.BlendingStateHolder");
            Class<?> type = firstClass(
                    "net.irisshaders.batchedentityrendering.impl.TransparencyType",
                    "net.coderbot.batchedentityrendering.impl.TransparencyType");
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle get = lookup.findVirtual(holder, "getTransparencyType", MethodType.methodType(type))
                    .asType(MethodType.methodType(Object.class, Object.class));
            MethodHandle set = lookup.findVirtual(holder, "setTransparencyType", MethodType.methodType(void.class, type))
                    .asType(MethodType.methodType(void.class, Object.class, Object.class));
            MethodHandle valueOf = lookup.findStatic(type, "valueOf", MethodType.methodType(type, String.class))
                    .asType(MethodType.methodType(Object.class, String.class));
            blendingHolder = holder;
            getTransparency = get;
            setTransparency = set;
            transparencyValueOf = valueOf;
        } catch (Throwable t) {
            setTransparency = null; // no Iris/Oculus, or its batching changed
            getTransparency = null;
        }
        resolved = true;
    }
}
