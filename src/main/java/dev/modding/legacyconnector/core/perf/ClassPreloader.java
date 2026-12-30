package dev.modding.legacyconnector.core.perf;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;
import java.lang.module.ResolvedModule;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import dev.modding.legacyconnector.core.flags.Flags;
import org.slf4j.LoggerFactory;

/**
 * Loads (without initializing) the classes of the translated legacy jars and of the legacy API shim on every spare core, ahead of the
 * mods' own code. The game layer's class loader defines thousands of legacy classes one at a time while the legacy lifecycle runs
 * (a third of the lifecycle thread's time was in {@code ClassLoader.defineClass1}, which a sampling profiler does not see); defined
 * here first, the lifecycle finds them loaded. {@code Class.forName(name, false, loader)} runs no static initializer, so what the mods
 * do and in which order does not change; only the parsing, transforming and defining moves off the critical path.
 *
 * <p>Started from the first mixin application ({@code LegacyMixinPlugin}): a class loaded before Mixin's DEFAULT phase would miss its
 * mixins, and a mixin is only applied in that phase. The classes are listed at once, but loading waits for the end of the vanilla
 * bootstrap: Mixin's transformer is one lock that every class load takes, and the bootstrap (thousands of vanilla classes, many with
 * mixins) took twice as long with the preload's threads queued on it. Mixin classes themselves are never loaded (the packages of every
 * mixin config in a jar are skipped). {@code -Dlegacyconnector.perf.classPreload=false} turns it off.
 */
public final class ClassPreloader {
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    /** Marker resource of a translated jar whose classes are left to the mod (loader ClassDefiners1201). */
    static final String NO_PRELOAD = "META-INF/legacyconnector/no-preload";
    private static final Pattern MIXIN_PACKAGE = Pattern.compile("\"package\"\\s*:\\s*\"([^\"]+)\"");

    private ClassPreloader() {}

    /** Starts the preload once, in the background; {@code anchor} is a class of the game layer (its loader defines the legacy classes). */
    public static void start(Class<?> anchor) {
        if (!STARTED.compareAndSet(false, true)) return;
        if ("false".equals(Flags.CLASS_PRELOAD.get())) return;
        ClassLoader loader = anchor.getClassLoader();
        ModuleLayer layer = anchor.getModule().getLayer();
        if (loader == null || layer == null) return;
        Thread starter = new Thread(() -> run(loader, layer, anchor.getModule().getName()), "Legacy Connector class preload");
        starter.setDaemon(true);
        starter.setPriority(Thread.NORM_PRIORITY - 1);
        starter.start();
    }

    private static void run(ClassLoader loader, ModuleLayer layer, String ownModule) {
        long t0 = System.nanoTime();
        List<String> names = new ArrayList<>();
        boolean server = dedicatedServer();
        String presentMods = System.getProperty("legacyconnector.presentLegacyMods", "");
        boolean has1710 = presentMods.isEmpty() || presentMods.contains("1.7.10:");
        boolean has1122 = presentMods.isEmpty() || presentMods.contains("1.12.2:");
        // each listed class's super class, interfaces and @OnlyIn side, read from its bytes (no class is loaded for it)
        java.util.Map<String, String[]> headers = new java.util.HashMap<>();
        int modules = 0;
        try {
            for (ResolvedModule module : layer.configuration().modules()) {
                boolean own = module.name().equals(ownModule);
                if (!own && !translated(module.reference().location().orElse(null))) continue;
                modules++;
                collect(module, own, has1710, has1122, names, headers);
            }
        } catch (RuntimeException e) {
            LoggerFactory.getLogger("LegacyConnector/Perf").debug("class preload: could not list the legacy modules", e);
            return;
        }
        // a dedicated server refuses client classes (RuntimeDistCleaner: one ERROR line and a transform each, 6538 in an ATM8 run): the preload is only
        // a warm-up, so classes of client packages, and classes whose super classes or interfaces reach a client type (a block entity renderer, a
        // screen outside a client package), are left to load when the mod asks for them
        // on a client the dist cleaner refuses a class marked @OnlyIn(Dist.DEDICATED_SERVER) the same way (one ERROR line each, e.g. a library's
        // server event handler): such classes, and classes whose parents reach one, are left out there
        int before = names.size();
        if (server) {
            names.removeIf(ClassPreloader::clientPackage);
            ClientTypes client = new ClientTypes(headers).readingParentsFrom(loader);
            names.removeIf(n -> client.reaches(n.replace('.', '/')));
        } else {
            ClientTypes serverOnly = ClientTypes.serverOnly(headers);
            names.removeIf(n -> serverOnly.reaches(n.replace('.', '/')));
        }
        // Skip classes whose direct superclass/interfaces come from an absent optional dependency (e.g. unloaded AE2/Forestry integration),
        // preventing Forge EventSubclassTransformer ClassNotFoundException spam and avoiding useless classloading pressure.
        java.util.Map<String, Boolean> parentPresent = new java.util.HashMap<>();
        java.util.Map<String, String[]> headerSnapshot = headers;
        names.removeIf(n -> hasMissingHierarchyParent(n.replace('.', '/'), headerSnapshot, loader, parentPresent));
        int otherSideSkipped = before - names.size();
        String[] queue = names.toArray(new String[0]);
        // Release temporary class-header graphs immediately so they do not stay live across bootstrap and class defining.
        headers.clear();
        headers = null;
        parentPresent.clear();
        names.clear();
        names = null;
        long listed = System.nanoTime();
        awaitBootstrap(loader);
        long waited = System.nanoTime();
        // Cap preload workers so they do not starve the main thread or thrash Mixin's single global transformer lock.
        int threads = Math.min(6, Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
        AtomicInteger next = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread worker = new Thread(() -> {
                for (int at; (at = next.getAndIncrement()) < queue.length; ) {
                    try {
                        Class.forName(queue[at], false, loader);
                    } catch (Throwable e) {
                        // a class of an absent optional dependency, or of the other side: the mod never loads it either
                        failed.incrementAndGet();
                    }
                }
            }, "Legacy Connector class preload " + i);
            worker.setDaemon(true);
            worker.setPriority(Thread.NORM_PRIORITY - 1);
            worker.start();
            workers.add(worker);
        }
        for (Thread worker : workers) {
            try {
                worker.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        LoggerFactory.getLogger("LegacyConnector/Perf").info(
                "[LegacyConnector/Perf] class preload: {} classes of {} modules in {} ms on {} threads ({} ms listing them, {} ms waiting for the vanilla bootstrap; {} not loadable; {} classes of the other side left out)",
                queue.length, modules, (System.nanoTime() - waited) / 1_000_000, threads, (listed - t0) / 1_000_000, (waited - listed) / 1_000_000, failed.get(), otherSideSkipped);
    }

    /**
     * Waits (at most a minute) until the vanilla bootstrap has finished: {@code Bootstrap.bootstrapDuration} is set at its end
     * ({@code isBootstrapped} is set when it starts).
     */
    private static void awaitBootstrap(ClassLoader loader) {
        java.util.concurrent.atomic.AtomicLong duration;
        try {
            java.lang.reflect.Field f = dev.modding.legacyconnector.core.util.SrgReflect.field(Class.forName("net.minecraft.server.Bootstrap", false, loader), "bootstrapDuration");
            f.setAccessible(true);
            duration = (java.util.concurrent.atomic.AtomicLong) f.get(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return; // another mapping: start at once
        }
        long until = System.nanoTime() + 60_000_000_000L;
        try {
            while (duration.get() < 0 && System.nanoTime() < until) Thread.sleep(25);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean dedicatedServer() {
        try {
            return net.minecraftforge.fml.loading.FMLEnvironment.dist.isDedicatedServer();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** A class of a {@code client} package ({@code com.mod.client.ClientProxy}, {@code net.minecraft.client.*} stand-ins). */
    static boolean clientPackage(String name) {
        return name.contains(".client.");
    }

    /** A type a dedicated server does not have (internal name): a class of a client package, or of the client renderer. */
    static boolean clientType(String internalName) {
        return internalName.equals(CLIENT_ONLY) || internalName.contains("/client/") || internalName.startsWith("com/mojang/blaze3d/");
    }

    /**
     * Whether a listed class's super classes or interfaces reach a client type. The headers are the listed classes' own; a type outside them
     * (vanilla, a library) is judged by its name alone.
     */
    static final class ClientTypes {
        private final java.util.Map<String, String[]> headers;
        private final java.util.function.Predicate<String> otherSide;
        private final java.util.Map<String, Boolean> known = new java.util.HashMap<>();
        /** Where the header of a parent outside the listed classes is read from (its class file as a resource, no class loaded), or null. */
        private ClassLoader resources;

        ClientTypes(java.util.Map<String, String[]> headers) {
            this(headers, ClassPreloader::clientType);
        }

        private ClientTypes(java.util.Map<String, String[]> headers, java.util.function.Predicate<String> otherSide) {
            this.headers = headers;
            this.otherSide = otherSide;
        }

        /** The same walk on a client: a type is of the other side only when its class is marked {@code @OnlyIn(Dist.DEDICATED_SERVER)}. */
        static ClientTypes serverOnly(java.util.Map<String, String[]> headers) {
            return new ClientTypes(headers, SERVER_ONLY::equals);
        }

        /**
         * Parents outside the listed classes (a library that is not translated, a native mod's class) are read from {@code loader}'s class files too: a
         * mod screen whose super class is such a library's screen base reaches {@code Screen} only through it, and was preloaded on a dedicated server
         * (44 "invalid dist" ERROR lines in an ATM 9 server run). Reading the bytes loads no class.
         */
        ClientTypes readingParentsFrom(ClassLoader loader) {
            this.resources = loader;
            return this;
        }

        boolean reaches(String internalName) {
            return reaches(internalName, 0);
        }

        private String[] headerOf(String type) {
            String[] header = headers.get(type);
            if (header != null || resources == null || type.startsWith("java/") || type.startsWith("<")) return header;
            try (java.io.InputStream in = resources.getResourceAsStream(type + ".class")) {
                header = in == null ? null : header(in.readAllBytes());
            } catch (java.io.IOException | RuntimeException e) {
                header = null;
            }
            headers.put(type, header == null ? new String[0] : header);
            return header;
        }

        private boolean reaches(String type, int depth) {
            if (type == null) return false;
            if (otherSide.test(type)) return true;
            Boolean done = known.get(type);
            if (done != null) return done;
            String[] header = headerOf(type);
            if (header == null || depth > 64) return false;
            known.put(type, false); // a cycle answers no
            boolean client = false;
            for (String parent : header) {
                if (reaches(parent, depth + 1)) {
                    client = true;
                    break;
                }
            }
            known.put(type, client);
            return client;
        }
    }

    /** The parent recorded for a class marked {@code @OnlyIn(Dist.CLIENT)} (the dist cleaner refuses it on a server as it refuses client types). */
    static final String CLIENT_ONLY = "<client-only>";

    /** The parent recorded for a class marked {@code @OnlyIn(Dist.DEDICATED_SERVER)} (the dist cleaner refuses it on a client). */
    static final String SERVER_ONLY = "<server-only>";

    /**
     * The super class and interfaces of a class file, or null when the bytes are not a class; a class marked {@code @OnlyIn(Dist.CLIENT)} gets
     * {@link #CLIENT_ONLY} as a parent, one marked {@code @OnlyIn(Dist.DEDICATED_SERVER)} {@link #SERVER_ONLY}.
     */
    static String[] header(byte[] bytes) {
        try {
            org.objectweb.asm.ClassReader reader = new org.objectweb.asm.ClassReader(bytes);
            String[] interfaces = reader.getInterfaces();
            String[] onlyIn = new String[1];
            reader.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                    if (!desc.equals("Lnet/neoforged/api/distmarker/OnlyIn;") && !desc.equals("Lnet/minecraftforge/api/distmarker/OnlyIn;")) return null;
                    return new org.objectweb.asm.AnnotationVisitor(org.objectweb.asm.Opcodes.ASM9) {
                        @Override
                        public void visitEnum(String name, String enumDesc, String value) {
                            if ("value".equals(name) && "CLIENT".equals(value)) onlyIn[0] = CLIENT_ONLY;
                            if ("value".equals(name) && "DEDICATED_SERVER".equals(value)) onlyIn[0] = SERVER_ONLY;
                        }
                    };
                }
            }, org.objectweb.asm.ClassReader.SKIP_CODE | org.objectweb.asm.ClassReader.SKIP_DEBUG | org.objectweb.asm.ClassReader.SKIP_FRAMES);
            String[] out = new String[interfaces.length + (onlyIn[0] != null ? 2 : 1)];
            out[0] = reader.getSuperName();
            System.arraycopy(interfaces, 0, out, 1, interfaces.length);
            if (onlyIn[0] != null) out[out.length - 1] = onlyIn[0];
            return out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A translated legacy jar ({@code .legacyconnector/cache/<name>.jar}, the synthesized API included). */
    private static boolean translated(URI location) {
        if (location == null) return false;
        String s = location.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        int jar = s.lastIndexOf(".jar");
        return jar > 0 && s.substring(0, jar).contains("/.legacyconnector/cache/");
    }

    private static boolean hasMissingHierarchyParent(String internalName, java.util.Map<String, String[]> headers, ClassLoader loader,
            java.util.Map<String, Boolean> cache) {
        String[] h = headers.get(internalName);
        if (h == null) return false;
        for (String parent : h) {
            if (parent == null || parent.startsWith("<") || parent.startsWith("java/") || parent.startsWith("javax/")
                    || parent.startsWith("jdk/") || parent.startsWith("sun/") || parent.startsWith("net/minecraft/")
                    || parent.startsWith("net/minecraftforge/") || parent.startsWith("com/mojang/")
                    || parent.startsWith("com/google/") || parent.startsWith("org/apache/") || parent.startsWith("org/slf4j/")
                    || parent.startsWith("it/unimi/") || parent.startsWith("io/netty/") || parent.startsWith("org/lwjgl/")
                    || parent.startsWith("org/joml/") || parent.startsWith("org/objectweb/asm/")) continue;
            if (headers.containsKey(parent)) {
                if (hasMissingHierarchyParent(parent, headers, loader, cache)) return true;
                continue;
            }
            Boolean ok = cache.computeIfAbsent(parent, p -> loader.getResource(p + ".class") != null);
            if (!ok) return true;
        }
        return false;
    }

    /**
     * The module's classes. The game layer's module readers ({@code securemodules}) do not list their contents, so the jar or folder
     * behind the module's {@code union:} location is read directly (its central directory; a development build's class folders).
     */
    private static void collect(ResolvedModule module, boolean own, List<String> out, java.util.Map<String, String[]> headers) {
        collect(module, own, true, true, out, headers);
    }

    private static void collect(ResolvedModule module, boolean own, boolean has1710, boolean has1122, List<String> out, java.util.Map<String, String[]> headers) {
        List<Path> roots = roots(module.reference().location().orElse(null));
        if (roots.isEmpty()) return;
        List<String> entries = new ArrayList<>();
        java.util.Map<String, Path> files = new java.util.HashMap<>();
        for (Path root : roots) {
            try {
                if (Files.isDirectory(root)) {
                    try (Stream<Path> walk = Files.walk(root)) {
                        walk.filter(Files::isRegularFile).forEach(f -> {
                            String entry = root.relativize(f).toString().replace('\\', '/');
                            entries.add(entry);
                            files.put(entry, f);
                        });
                    }
                } else if (Files.isRegularFile(root)) {
                    try (ZipFile zip = new ZipFile(root.toFile())) {
                        // a mod that defines classes of its own jar itself (a trait compiler) must find them not loaded yet (loader ClassDefiners1201)
                        if (!own && zip.getEntry(NO_PRELOAD) != null) continue;
                        Set<String> mixinPackages = own ? Set.of() : mixinPackages(zip);
                        var it = zip.entries();
                        while (it.hasMoreElements()) {
                            var zipEntry = it.nextElement();
                            String entry = zipEntry.getName();
                            String name = className(entry, own, has1710, has1122);
                            if (name != null && !inAny(name, mixinPackages)) {
                                out.add(name);
                                if (headers != null) {
                                    try (InputStream in = zip.getInputStream(zipEntry)) {
                                        String[] h = header(in.readAllBytes());
                                        if (h != null) headers.put(entry.substring(0, entry.length() - 6), h);
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (IOException | RuntimeException e) {
                LoggerFactory.getLogger("LegacyConnector/Perf").debug("class preload: could not list {}", root, e);
            }
        }
        if (!entries.isEmpty()) {
            Set<String> mixinPackages = own ? Set.of() : mixinPackages(entries, files);
            for (String entry : entries) {
                String name = className(entry, own, has1710, has1122);
                if (name != null && !inAny(name, mixinPackages)) {
                    out.add(name);
                    if (headers != null) {
                        try {
                            String[] h = header(Files.readAllBytes(files.get(entry)));
                            if (h != null) headers.put(entry.substring(0, entry.length() - 6), h);
                        } catch (IOException | RuntimeException e) {
                            // not readable: judged by its name alone
                        }
                    }
                }
            }
        }
    }

    private static boolean inAny(String name, Set<String> packages) {
        for (String p : packages) if (name.startsWith(p)) return true;
        return false;
    }

    /** The class an entry holds, or null when it is not one to preload. */
    private static String className(String entry, boolean own) {
        return className(entry, own, true, true);
    }

    private static String className(String entry, boolean own, boolean has1710, boolean has1122) {
        if (!entry.endsWith(".class") || entry.startsWith("META-INF/") || entry.endsWith("module-info.class") || entry.endsWith("package-info.class")) return null;
        if (own) {
            // Only preload core Minecraft/Forge/FML shims of active legacy families; third-party mod compat shims load lazily on demand.
            if (entry.startsWith("legacyconnector/v1_7_10/")) {
                if (!has1710 || !isCoreShimEntry(entry, "legacyconnector/v1_7_10/")) return null;
            } else if (entry.startsWith("legacyconnector/v1_12_2/")) {
                if (!has1122 || !isCoreShimEntry(entry, "legacyconnector/v1_12_2/")) return null;
            } else {
                return null;
            }
        }
        return entry.substring(0, entry.length() - 6).replace('/', '.');
    }

    private static boolean isCoreShimEntry(String entry, String prefix) {
        return entry.startsWith(prefix + "net/minecraft/")
                || entry.startsWith(prefix + "net/minecraftforge/")
                || entry.startsWith(prefix + "cpw/mods/fml/");
    }

    /** The jar or folders of a module location: {@code union:/C:/path/x.jar%23316!/} (one or more {@code %23}-joined paths), or {@code file:}. */
    private static List<Path> roots(URI location) {
        if (location == null) return List.of();
        try {
            if ("file".equals(location.getScheme())) return List.of(Path.of(location));
            String s = location.getRawSchemeSpecificPart();
            int bang = s.indexOf("!/");
            if (bang >= 0) s = s.substring(0, bang);
            List<Path> roots = new ArrayList<>();
            for (String part : s.split("%23|#")) {
                if (part.isEmpty() || part.chars().allMatch(Character::isDigit)) continue;
                String decoded = java.net.URLDecoder.decode(part.replace("+", "%2B"), StandardCharsets.UTF_8);
                if (decoded.matches("/[A-Za-z]:/.*")) decoded = decoded.substring(1);
                roots.add(Path.of(decoded));
            }
            return roots;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static boolean isMixinConfigName(String entry) {
        return entry.endsWith(".json") && (!entry.contains("/") || entry.toLowerCase(Locale.ROOT).contains("mixin"));
    }

    /** The packages of the jar's mixin configs (top-level JSON files that name a package): mixin classes must never be loaded. */
    private static Set<String> mixinPackages(ZipFile zip) throws IOException {
        Set<String> packages = new HashSet<>();
        var it = zip.entries();
        while (it.hasMoreElements()) {
            var entry = it.nextElement();
            if (!isMixinConfigName(entry.getName())) continue;
            try (InputStream in = zip.getInputStream(entry)) {
                addMixinPackage(new String(in.readNBytes(256 * 1024), StandardCharsets.UTF_8), packages);
            }
        }
        return packages;
    }

    private static Set<String> mixinPackages(List<String> entries, java.util.Map<String, Path> files) {
        Set<String> packages = new HashSet<>();
        for (String entry : entries) {
            if (!isMixinConfigName(entry)) continue;
            try (InputStream in = Files.newInputStream(files.get(entry))) {
                addMixinPackage(new String(in.readNBytes(256 * 1024), StandardCharsets.UTF_8), packages);
            } catch (IOException | RuntimeException e) {
                // not readable: no package from it
            }
        }
        return packages;
    }

    private static void addMixinPackage(String text, Set<String> packages) {
        if (!text.contains("\"mixins\"") && !text.contains("\"client\"") && !text.contains("\"server\"")) return;
        Matcher m = MIXIN_PACKAGE.matcher(text);
        if (m.find()) packages.add(m.group(1) + ".");
    }
}
