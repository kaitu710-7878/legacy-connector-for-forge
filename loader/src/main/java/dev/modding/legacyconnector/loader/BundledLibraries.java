package dev.modding.legacyconnector.loader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The libraries Minecraft 1.7.10 / 1.12.2 shipped that legacy mods use directly (Scala 2.11, trove, vecmath, typesafe config, akka,
 * javax.activation, commons-codec where the game lacks it). They are NOT jar-in-jar entries of the runtime: a jar-in-jar library always enters the game module layer, and
 * a modern mod bundling the same packages (ScalableCatsForce ships Scala 2.13) then breaks the whole launch with a
 * {@code ResolutionException: Modules X and Y export package ... to module Z}. Instead their files are plain resources of the loader
 * jar ({@code META-INF/legacyconnector/libs/<library>/}, see {@link EmbeddedJar}); this class hands each library group to FML only when
 * <ol>
 *   <li>a legacy jar that will be loaded references it (or the runtime needs it), and</li>
 *   <li>no other jar of the mods folder (nor a jar nested in one) already contains a package of it.</li>
 * </ol>
 * A clash with a compatible library (another trove, activation, config) simply means the pack's copy serves the legacy mods. A clash
 * with Scala is different: legacy mods are compiled for Scala 2.11, whose binary interface differs from 2.12/2.13, so the mods that
 * use Scala cannot run next to another Scala and are skipped with a clear message (relocating Scala into a private namespace would
 * need the pickled signatures, the reflection universe and string class names rewritten as well).
 */
final class BundledLibraries {
    private static final Logger LOG = LoggerFactory.getLogger("Legacy Connector");
    static final String RESOURCE_DIR = "/META-INF/legacyconnector/libs/";
    static final String INDEX = RESOURCE_DIR + "index.txt";
    /** Development / testing: a folder with the same layout (index.txt + jars) instead of the embedded resources. */

    /** A set of library jars that belong together. */
    /** Marks, in a jar's usage, a group whose packages the jar carries itself. */
    static final String OWN = "own:";

    record Group(String id, String description, List<String> filePrefixes, List<String> usage, boolean always, boolean compatibleWithOthers) {}

    private static final List<Group> GROUPS = List.of(
            // Scala 2.10 is what Forge 1.6.4 / 1.5.2 mods (bdew's Gendustry and BD Lib) were compiled for; it is not binary compatible with 2.11 (trait
            // implementation classes differ), so a jar of those versions that uses Scala gets this group instead of "scala" (see usage mapping below).
            // Listed first: the "scala" prefixes would match its files. No class pattern: it is only ever assigned, never scanned for.
            new Group("scala210", "Scala 2.10", List.of("scala-library-2.10", "scala-reflect-2.10"), List.of("scala210-is-assigned-not-scanned/"), false, false),
            new Group("scala", "Scala 2.11 (+ akka)", List.of("scala-", "akka-actor"), List.of("scala/", "akka/"), false, false),
            new Group("config", "typesafe config", List.of("config-"), List.of("com/typesafe/config/"), false, true),
            new Group("trove", "trove4j", List.of("trove4j-"), List.of("gnu/trove/"), false, true),
            new Group("jvmdg", "JVM Downgrader API", List.of("jvmdowngrader-java-api-"), List.of("xyz/wagyourtail/jvmdg/"), false, true),
            // The 1.12.2 shim itself is written against vecmath.
            new Group("vecmath", "vecmath", List.of("vecmath-"), List.of("javax/vecmath/"), true, true),
            // Forge 1.20.1 does not bundle MixinExtras; provide it automatically unless another mod already ships it.
            new Group("mixinextras", "MixinExtras", List.of("mixinextras-"), List.of("com/llamalad7/mixinextras/"), true, true),
            new Group("activation", "javax.activation", List.of("jakarta.activation-"), List.of("javax/activation/"), false, true),
            // Part of Java up to 10: GT New Horizons' core mod, Enhanced Loot Bags and Too Much Loot read their XML configs with it. The patterns leave out
            // javax.xml.bind.DatatypeConverter and HexBinaryAdapter, which LegacyRemapper replaces.
            new Group("jaxb", "JAXB (javax.xml.bind, part of Java 8)", List.of("jakarta.xml.bind-api-", "jaxb-impl-"),
                    List.of("javax/xml/bind/JAXB", "javax/xml/bind/annotation/Xml", "com/sun/xml/bind/"), false, true),
            new Group("lzma", "lzma (LZMA.LzmaInputStream, a Forge 1.7.10 library)", List.of("lzma-"), List.of("LZMA/"), false, true),
            new Group("argo", "argo JSON parser (a Minecraft 1.6.4 launcher library)", List.of("argo-"), List.of("argo/"), false, true),
            // The 1.7.10 / 1.12.2 dedicated servers had commons-codec as well as the clients; the 1.21.1 client still does, its dedicated
            // server does not: a legacy mod's Base64 / DigestUtils failed with NoClassDefFoundError only there. Loaded where the game lacks it.
            new Group("codec", "commons-codec", List.of("commons-codec-"), List.of("org/apache/commons/codec/"), false, true),
            // Minecraft 1.12.2 to 1.16.5 shipped netty-all, whose HTTP codec mods use (CC: Tweaked's HTTP API and websockets); 1.21.1 ships netty's
            // modules without netty-codec-http. The game's own version; a pack or host that ships the codec serves the legacy mods instead.
            new Group("nettyhttp", "netty HTTP codec (part of the netty-all that Minecraft 1.12.2 to 1.16.5 shipped)", List.of("netty-codec-http-"),
                    List.of("io/netty/handler/codec/http/"), false, true));

    /** What was decided, for the log and the report. */
    record Result(Map<LegacyJar, String> unsupported, List<String> notes, List<Path> extended, Map<String, String> relocatedPackages) {
        static final Result NONE = new Result(Map.of(), List.of());

        /** {@code extended}: packages of a library a mod adds classes to, as jars to be merged with the mods' ({@link SplitPackageResolver}). */
        Result(Map<LegacyJar, String> unsupported, List<String> notes) {
            this(unsupported, notes, List.of(), Map.of());
        }

        Result(Map<LegacyJar, String> unsupported, List<String> notes, List<Path> extended) {
            this(unsupported, notes, extended, Map.of());
        }
    }

    /** Private namespace relocations used when a modern mod (e.g. ScalableCatsForce / Scala 2.13) already owns {@code scala.*}. */
    static final Map<String, String> SCALA211_RELOCATIONS = Map.of(
            "scala/", "legacyconnector/scala211/scala/",
            "akka/", "legacyconnector/scala211/akka/");

    static final Map<String, String> SCALA210_RELOCATIONS = Map.of(
            "scala/", "legacyconnector/scala210/scala/");

    private static final String USAGE_CACHE_TAG = "|own4";

    private BundledLibraries() {}

    private static List<String> index() throws IOException {
        String dir = LoaderFlags.LIBS_DIR.get();
        byte[] data;
        if (dir != null) {
            Path p = Path.of(dir).resolve("index.txt");
            if (!Files.exists(p)) return List.of();
            data = Files.readAllBytes(p);
        } else {
            try (InputStream in = BundledLibraries.class.getResourceAsStream(INDEX)) {
                if (in == null) return List.of(); // development: the libraries are on the class path
                data = in.readAllBytes();
            }
        }
        List<String> out = new ArrayList<>();
        for (String line : new String(data, StandardCharsets.UTF_8).split("\\R")) if (!line.isBlank()) out.add(line.trim());
        return out;
    }

    private static byte[] read(String file) throws IOException {
        String dir = LoaderFlags.LIBS_DIR.get();
        if (dir != null) return Files.readAllBytes(Path.of(dir).resolve(file));
        EmbeddedJar library = EmbeddedJar.find(RESOURCE_DIR + file.substring(0, file.length() - ".jar".length()));
        if (library == null) throw new IOException("missing embedded library " + file);
        return library.bytes();
    }

    /** The group with that id (tests). */
    static Group group(String id) {
        for (Group g : GROUPS) if (g.id.equals(id)) return g;
        throw new IllegalArgumentException(id);
    }

    private static Group groupOf(String file) {
        for (Group g : GROUPS) for (String p : g.filePrefixes) if (file.startsWith(p)) return g;
        return null;
    }

    /**
     * Decides and registers the libraries.
     *
     * @param legacy the legacy jars that will be translated (skipped ones excluded)
     * @param scanDirs the folders whose jars may already provide a library
     */
    static Result provide(Consumer<Path> registerPath, Path cacheDir, List<LegacyJar> legacy, List<Path> scanDirs, byte[] loaderDigest, Set<Path> keep) {
        try {
            List<String> files = index();
            if (files.isEmpty()) return Result.NONE;

            Map<Group, List<String>> byGroup = new LinkedHashMap<>();
            for (String f : files) {
                Group g = groupOf(f);
                if (g == null) {
                    LOG.warn("Legacy Connector: bundled library {} belongs to no group; ignored", f);
                    continue;
                }
                byGroup.computeIfAbsent(g, k -> new ArrayList<>()).add(f);
            }

            // Which groups does each legacy jar reference?
            Map<LegacyJar, Set<String>> usage = new LinkedHashMap<>();
            Map<String, Map<String, String>> ownCopies = new LinkedHashMap<>(); // group id -> package a legacy jar carries itself -> that jar
            Map<String, Path> carrierPaths = new LinkedHashMap<>();
            Properties cache = loadUsageCache(cacheDir);
            boolean cacheChanged = false;
            // the jars not in the usage cache are scanned in parallel first (each reads its own jar)
            Map<LegacyJar, String> keys = new java.util.HashMap<>();
            for (LegacyJar jar : legacy) {
                Path p = jar.existing();
                keys.put(jar, p.toAbsolutePath() + "|" + safeSize(p) + "|" + safeMtime(p) + "|g" + GROUPS.size() + USAGE_CACHE_TAG);
            }
            Map<LegacyJar, Set<String>> scanned = new java.util.concurrent.ConcurrentHashMap<>();
            legacy.parallelStream().filter(jar -> cache.getProperty(keys.get(jar)) == null).forEach(jar -> scanned.put(jar, scanUsage(jar.existing())));
            for (LegacyJar jar : legacy) {
                String key = keys.get(jar);
                String cached = cache.getProperty(key);
                Set<String> used;
                if (cached != null) {
                    used = new TreeSet<>();
                    for (String s : cached.split(",")) if (!s.isBlank()) used.add(s);
                } else {
                    used = scanned.getOrDefault(jar, Set.of());
                    cache.setProperty(key, String.join(",", used));
                    cacheChanged = true;
                }
                // 1.6.4 / 1.5.2 jars link against Scala 2.10
                used = new TreeSet<>(used);
                if (jar.version.numericIds() && used.remove("scala")) used.add("scala210");
                // a 1.20.1 Scala mod (modLoader kotori_scala) gets its Scala from the pack's language provider (Scalable Cats Force, Scala 2.13/3 on both
                // versions), never from these 1.7.10/1.12.2 libraries: it neither needs nor conflicts with them
                if (jar.version == LegacyVersion.V1_20_1) {
                    used.remove("scala");
                    used.remove("scala210");
                }
                // a jar that carries a library's packages itself (a mod that shades a few netty classes) provides them: the layer's copy beside it
                // would put one package in two modules, which stops the game at module resolution
                for (var it = used.iterator(); it.hasNext(); ) {
                    String u = it.next();
                    if (!u.startsWith(OWN)) continue;
                    it.remove();
                    int colon = u.indexOf(':', OWN.length());
                    if (colon < 0) continue;
                    ownCopies.computeIfAbsent(u.substring(OWN.length(), colon), k -> new LinkedHashMap<>())
                            .putIfAbsent(u.substring(colon + 1), jar.existing().getFileName().toString());
                    carrierPaths.putIfAbsent(jar.existing().getFileName().toString(), jar.existing());
                }
                usage.put(jar, used);
            }
            if (cacheChanged) saveUsageCache(cacheDir, cache, legacy);

            Set<String> needed = new TreeSet<>();
            for (Group g : byGroup.keySet()) if (g.always) needed.add(g.id);
            usage.values().forEach(needed::addAll);
            if (needed.isEmpty()) {
                LOG.info("Legacy Connector: no legacy mod uses the bundled libraries; none are loaded");
                return new Result(Map.of(), List.of("No legacy mod uses the bundled libraries (Scala, trove, ...); none were loaded."));
            }

            // What the rest of the pack already provides.
            Set<Path> legacyPaths = new HashSet<>();
            for (LegacyJar j : legacy) {
                legacyPaths.add(j.path.toAbsolutePath().normalize());
                legacyPaths.add(j.existing().toAbsolutePath().normalize());
            }
            Map<String, String> providers = scanProviders(scanDirs, legacyPaths);

            Map<LegacyJar, String> unsupported = new LinkedHashMap<>();
            List<String> notes = new ArrayList<>();
            Path libDir = cacheDir.resolve("libs-" + java.util.HexFormat.of().formatHex(loaderDigest.length > 8 ? java.util.Arrays.copyOf(loaderDigest, 8) : loaderDigest));
            Set<String> provided = new HashSet<>();
            List<Path> extended = new ArrayList<>();
            Map<String, String> relocatedPackages = new LinkedHashMap<>();
            if (needed.contains("jaxb")) needed.add("activation"); // JAXB's own classes use javax.activation
            for (Group g : byGroup.keySet()) {
                // akka reads typesafe config: it comes along with Scala
                if (g.id.equals("config") && provided.contains("scala")) needed.add("config");
                if (!needed.contains(g.id)) {
                    notes.add(g.description + ": not loaded (no legacy mod uses it)");
                    continue;
                }
                if (g.id.equals("scala210") && needed.contains("scala")) {
                    String reason = "needs Scala 2.10, but other legacy mods of this pack need Scala 2.11: two Scala versions cannot share the game";
                    notes.add(g.description + ": NOT loaded, " + reason + "; the " + "1.6.4 / 1.5.2 mods that need it are skipped");
                    LOG.warn("Legacy Connector: {} conflicts with Scala 2.11 needed by other legacy mods; skipped: {}", g.description,
                            usage.entrySet().stream().filter(e -> e.getValue().contains(g.id)).map(e -> e.getKey().fileName()).toList());
                    for (var e : usage.entrySet()) if (e.getValue().contains(g.id)) unsupported.put(e.getKey(), reason);
                    continue;
                }
                // packages a legacy jar carries itself stay that jar's: the layer's copy leaves them out (one package in two modules stops the game at
                // module resolution) and serves the rest
                Map<String, String> carried = g.compatibleWithOthers ? ownCopies.getOrDefault(g.id, Map.of()) : Map.of();
                if (!carried.isEmpty()) {
                    Set<String> all = new TreeSet<>();
                    for (String f : byGroup.get(g)) all.addAll(packages(read(f)));
                    String who = String.join(", ", new TreeSet<>(carried.values()));
                    if (carried.keySet().containsAll(all)) {
                        notes.add(g.description + ": not loaded, " + who + " carries all of its packages");
                        LOG.info("Legacy Connector: {} is carried by {}; Legacy Connector's copy is not loaded", g.description, who);
                        continue;
                    }
                    // the rest of the bundled copy links into the carrier's classes, which may be another version of the library: both are logged
                    String bundled = byGroup.get(g).stream().map(f -> libraryVersion(f)).distinct().collect(java.util.stream.Collectors.joining(", "));
                    String theirs = new TreeSet<>(carried.values()).stream().map(c -> c + " " + carriedVersion(carrierPaths.get(c), g))
                            .collect(java.util.stream.Collectors.joining(", "));
                    notes.add(g.description + ": " + carried.size() + " of its packages are carried by " + who + "; Legacy Connector's copy (" + bundled
                            + ") leaves them out; carried copy: " + theirs);
                    LOG.info("Legacy Connector: {} packages {} are carried by {}; the bundled copy ({}) leaves them out and links into the carried copy ({})",
                            g.description, carried.keySet(), who, bundled, theirs);
                }
                // packages of all files of the group, and who else provides them (the game itself first: its libraries are in its layers)
                Map<String, Set<String>> clash = new LinkedHashMap<>(); // provider -> packages
                Set<String> host = g.compatibleWithOthers ? SplitPackageResolver.hostPackages() : Set.of();
                for (String f : byGroup.get(g)) {
                    for (String pkg : packages(read(f))) {
                        if (carried.containsKey(pkg)) continue;
                        String other = host.contains(pkg) ? "the game" : providers.get(pkg);
                        if (other != null) clash.computeIfAbsent(other, k -> new TreeSet<>()).add(pkg.replace('/', '.'));
                    }
                }
                if (clash.isEmpty()) {
                    Files.createDirectories(libDir);
                    deleteStaleLibDirs(cacheDir, libDir);
                    for (String f : byGroup.get(g)) {
                        // a copy without the carried packages gets a name of its own (what it leaves out decides its contents)
                        Path target = libDir.resolve(carried.isEmpty() ? f
                                : f.substring(0, f.length() - 4) + "-without-" + Integer.toHexString(new TreeSet<>(carried.keySet()).hashCode()) + ".jar");
                        if (!Files.exists(target)) writeLibrary(read(f), target, carried.keySet(), g.id.equals("jaxb"));
                        keep.add(target);
                        registerPath.accept(target);
                        Set<String> added = new TreeSet<>();
                        for (var c : carried.entrySet()) if (onlyAdds(read(f), carrierPaths.get(c.getValue()), c.getKey())) added.add(c.getKey());
                        if (added.isEmpty()) continue;
                        Path rest = libDir.resolve(f.substring(0, f.length() - 4) + "-extended-" + Integer.toHexString(added.hashCode()) + ".jar");
                        if (!Files.exists(rest)) writePackages(read(f), rest, added);
                        keep.add(rest);
                        extended.add(rest);
                        LOG.info("Legacy Connector: {} only add classes of their own to {} packages {}; the library's classes are merged with them",
                                new TreeSet<>(carried.values()), g.description, added);
                    }
                    provided.add(g.id);
                    notes.add(g.description + ": loaded from Legacy Connector (" + String.join(", ", byGroup.get(g)) + ")");
                    continue;
                }
                String who = String.join(", ", clash.keySet());
                if (g.compatibleWithOthers) {
                    notes.add(g.description + ": not loaded, " + who + " already provides it and serves the legacy mods");
                    LOG.info("Legacy Connector: {} is provided by {}; Legacy Connector's copy is not loaded", g.description, who);
                    continue;
                }
                // Scala: usable directly if the other copy is the same Scala version family; otherwise relocate the bundled
                // Scala 2.11 (+ akka) / 2.10 jars into a private namespace so legacy Scala mods coexist with ScalableCatsForce (Scala 2.13/3).
                String version = null;
                for (String provider : clash.keySet()) version = providerScalaVersion(provider, scanDirs);
                String wanted = g.id.equals("scala210") ? "2.10" : "2.11";
                if (version != null && version.startsWith(wanted)) {
                    notes.add(g.description + ": not loaded, " + who + " provides Scala " + version + " which serves the legacy mods");
                    continue;
                }
                Map<String, String> reloc = g.id.equals("scala210") ? SCALA210_RELOCATIONS : SCALA211_RELOCATIONS;
                String suffix = g.id.equals("scala210") ? "scala210" : "scala211";
                try {
                    Files.createDirectories(libDir);
                    deleteStaleLibDirs(cacheDir, libDir);
                    List<Path> relocatedTargets = new ArrayList<>();
                    for (String f : byGroup.get(g)) {
                        Path target = libDir.resolve(f.substring(0, f.length() - 4) + "-reloc-" + suffix + ".jar");
                        if (!Files.exists(target)) writeRelocatedLibrary(read(f), target, reloc, suffix);
                        relocatedTargets.add(target);
                    }
                    for (Path target : relocatedTargets) {
                        keep.add(target);
                        registerPath.accept(target);
                    }
                    provided.add(g.id);
                    relocatedPackages.putAll(reloc);
                    notes.add(g.description + ": relocated into private namespace legacyconnector." + suffix
                            + " to coexist with " + (version == null ? "another Scala" : "Scala " + version) + " (" + who + ")");
                    LOG.info("Legacy Connector: {} relocated into legacyconnector.{} to coexist with {} ({})",
                            g.description, suffix, version == null ? "another Scala" : "Scala " + version, who);
                    continue;
                } catch (IOException | RuntimeException ex) {
                    LOG.warn("Legacy Connector: failed to relocate {} for coexistence with {}; falling back to skipping legacy Scala mods",
                            g.description, who, ex);
                }
                String reason = "needs Scala " + wanted + " (or akka), but this pack already contains " + (version == null ? "another Scala" : "Scala " + version)
                        + " (" + who + "): two Scala versions cannot share the game, and Scala 2.11 code does not run on it";
                notes.add(g.description + ": NOT loaded because of a conflict with " + who + " (" + clash.values().stream().mapToInt(Set::size).sum()
                        + " shared packages); the legacy mods that need it are skipped");
                LOG.warn("Legacy Connector: {} conflicts with {}; legacy Scala mods cannot be loaded in this pack: {}", g.description, who,
                        usage.entrySet().stream().filter(e -> e.getValue().contains(g.id)).map(e -> e.getKey().fileName()).toList());
                for (var e : usage.entrySet()) if (e.getValue().contains(g.id)) unsupported.put(e.getKey(), reason);
            }
            return new Result(unsupported, notes, extended, relocatedPackages);
        } catch (IOException | RuntimeException e) {
            LOG.error("Legacy Connector: could not set up the bundled libraries", e);
            return Result.NONE;
        }
    }

    /** Library folders of older loader builds. */
    private static void deleteStaleLibDirs(Path cacheDir, Path current) {
        try (var dirs = Files.list(cacheDir)) {
            for (Path d : dirs.filter(f -> Files.isDirectory(f) && f.getFileName().toString().startsWith("libs-") && !f.equals(current)).toList()) {
                // only the library jars this loader wrote there (flat folder), then the folder if it is empty
                try (var files = Files.list(d)) {
                    for (Path f : files.filter(f -> Files.isRegularFile(f) && f.getFileName().toString().matches(".+\\.jar(\\.tmp)?")).toList()) {
                        Files.deleteIfExists(f);
                    }
                }
                try {
                    Files.deleteIfExists(d);
                } catch (java.nio.file.DirectoryNotEmptyException ignored) {
                    // something else lives there: left alone
                }
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: could not remove old library folders", e);
        }
    }

    /** The jar of this group is written with the marker FML needs to put it into the game layer; signatures are dropped. */
    private static void writeLibrary(byte[] jar, Path target) throws IOException {
        writeLibrary(jar, target, Set.of());
    }

    /** The bundled library's version (its manifest's Implementation-Version), or "version unknown". */
    private static String libraryVersion(String file) {
        try (java.util.jar.JarInputStream in = new java.util.jar.JarInputStream(new ByteArrayInputStream(read(file)))) {
            Manifest m = in.getManifest();
            String v = m == null ? null : m.getMainAttributes().getValue(Attributes.Name.IMPLEMENTATION_VERSION);
            return file + (v == null ? " (version unknown)" : " " + v);
        } catch (IOException | RuntimeException e) {
            return file + " (version unknown)";
        }
    }

    /**
     * The version of the library a legacy jar carries: a Maven pom.properties or netty's io.netty.versions.properties under META-INF, when the
     * jar kept one; shaded copies are often minimised and keep neither.
     */
    static String carriedVersion(Path jar, Group g) {
        if (jar == null) return "(version unknown)";
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                boolean pom = n.startsWith("META-INF/maven/") && n.endsWith("/pom.properties")
                        && g.filePrefixes.stream().anyMatch(prefix -> n.contains("/" + prefix.substring(0, prefix.length() - 1) + "/"));
                if (!pom && !n.equals("META-INF/io.netty.versions.properties")) continue;
                Properties props = new Properties();
                try (InputStream in = zip.getInputStream(e)) {
                    props.load(in);
                }
                for (String k : props.stringPropertyNames()) {
                    // pom.properties: "version"; io.netty.versions.properties: "<artifact>.version" (netty-codec-http.version)
                    boolean artifact = g.filePrefixes.stream().anyMatch(prefix -> k.equals(prefix.substring(0, prefix.length() - 1) + ".version"));
                    if (pom && k.equals("version") || artifact) {
                        return "version " + props.getProperty(k);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // unreadable: reported as unknown
        }
        return "(version unknown: no version file in the jar)";
    }

    /**
     * True when {@code carrier} has classes in the library's package {@code pkg}, but none of the library's: it carries no copy, it adds its own
     * (OpenComputers puts one class into {@code com/typesafe/config/impl} for package-private access). Leaving the package to it left the game
     * without the library's hundred classes.
     */
    static boolean onlyAdds(byte[] library, Path carrier, String pkg) throws IOException {
        if (carrier == null) return false;
        Set<String> theirs = new HashSet<>();
        try (ZipFile zip = new ZipFile(carrier.toFile())) {
            zip.stream().map(ZipEntry::getName).filter(n -> inPackage(n, pkg)).forEach(theirs::add);
        }
        boolean has = false;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(library))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (!inPackage(e.getName(), pkg)) continue;
                if (theirs.contains(e.getName())) return false;
                has = true;
            }
        }
        return has && !theirs.isEmpty();
    }

    private static boolean inPackage(String entry, String pkg) {
        return entry.endsWith(".class") && entry.lastIndexOf('/') == pkg.length() && entry.startsWith(pkg);
    }

    /** Writes the classes of {@code packages} only. */
    static void writePackages(byte[] jar, Path target, Set<String> packages) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        m.getMainAttributes().putValue("FMLModType", "GAMELIBRARY");
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar)); JarOutputStream out = new JarOutputStream(Files.newOutputStream(tmp), m)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                String n = e.getName();
                if (packages.stream().noneMatch(p -> inPackage(n, p))) continue;
                ZipEntry z = new ZipEntry(n);
                z.setTime(0);
                out.putNextEntry(z);
                out.write(in.readAllBytes());
                out.closeEntry();
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Writes the library, leaving out the classes of {@code without} (packages, internal names). */
    static void writeLibrary(byte[] jar, Path target, Set<String> without) throws IOException {
        writeLibrary(jar, target, without, false);
    }

    /**
     * @param automatic leaves the module descriptors out, so that the library is an automatic module: JAXB's name the module of their
     *     javax.activation, and a pack whose activation comes from a jar with another module name would not start
     */
    static void writeLibrary(byte[] jar, Path target, Set<String> without, boolean automatic) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar)); OutputStream os = Files.newOutputStream(tmp)) {
            Manifest m = new Manifest();
            Map<String, byte[]> entries = new LinkedHashMap<>();
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String n = e.getName();
                if (n.equals("META-INF/MANIFEST.MF")) {
                    m = new Manifest(new ByteArrayInputStream(in.readAllBytes()));
                    continue;
                }
                if (n.startsWith("META-INF/") && (n.endsWith(".SF") || n.endsWith(".RSA") || n.endsWith(".DSA") || n.endsWith(".EC"))) continue;
                if (automatic && n.endsWith("module-info.class")) continue;
                int slash = n.lastIndexOf('/');
                if (slash > 0 && n.endsWith(".class") && without.contains(n.substring(0, slash))) continue;
                entries.put(n, in.readAllBytes());
            }
            if (m.getMainAttributes().getValue(Attributes.Name.MANIFEST_VERSION) == null) m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
            m.getMainAttributes().putValue("FMLModType", "GAMELIBRARY");
            m.getEntries().clear();
            try (JarOutputStream jos = new JarOutputStream(os, m)) {
                for (var en : entries.entrySet()) {
                    ZipEntry z = new ZipEntry(en.getKey());
                    z.setTime(0);
                    jos.putNextEntry(z);
                    jos.write(en.getValue());
                    jos.closeEntry();
                }
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * Rewrites a bundled library jar (e.g. Scala 2.11 / akka) into a private namespace ({@code relocations}, slash-terminated prefixes)
     * so it can share the JPMS game module layer with another version of the same library (e.g. ScalableCatsForce's Scala 2.13).
     */
    static void writeRelocatedLibrary(byte[] jar, Path target, Map<String, String> relocations, String moduleSuffix) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        org.objectweb.asm.commons.Remapper remapper = new org.objectweb.asm.commons.Remapper() {
            @Override
            public String map(String internalName) {
                for (var e : relocations.entrySet()) {
                    if (internalName.startsWith(e.getKey())) {
                        return e.getValue() + internalName.substring(e.getKey().length());
                    }
                }
                return internalName;
            }

            @Override
            public Object mapValue(Object value) {
                if (value instanceof String s) return remapLibraryString(s, relocations);
                return super.mapValue(value);
            }
        };
        java.util.function.UnaryOperator<String> remapPkg = pkg -> {
            String exact = relocations.get(pkg + "/");
            if (exact != null) return exact.endsWith("/") ? exact.substring(0, exact.length() - 1) : exact;
            return remapper.map(pkg);
        };

        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar)); OutputStream os = Files.newOutputStream(tmp)) {
            Manifest m = new Manifest();
            Map<String, byte[]> entries = new LinkedHashMap<>();
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String n = e.getName();
                if (n.equals("META-INF/MANIFEST.MF")) {
                    m = new Manifest(new ByteArrayInputStream(in.readAllBytes()));
                    continue;
                }
                if (n.startsWith("META-INF/") && (n.endsWith(".SF") || n.endsWith(".RSA") || n.endsWith(".DSA") || n.endsWith(".EC"))) continue;
                if (n.endsWith("module-info.class")) continue;
                byte[] data = in.readAllBytes();
                if (n.endsWith(".class") && !n.startsWith("META-INF/")) {
                    org.objectweb.asm.ClassReader cr = new org.objectweb.asm.ClassReader(data);
                    org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
                    cr.accept(new org.objectweb.asm.commons.ClassRemapper(node, remapper), 0);
                    dev.modding.legacyconnector.loader.transform.ScalaSigRelocator.apply(node, remapper::map, remapPkg);
                    org.objectweb.asm.ClassWriter cw = new org.objectweb.asm.ClassWriter(0);
                    node.accept(cw);
                    entries.put(node.name + ".class", cw.toByteArray());
                } else if (n.startsWith("META-INF/services/")) {
                    String serviceName = n.substring("META-INF/services/".length());
                    String mappedService = remapDottedPrefix(serviceName, relocations);
                    String text = new String(data, StandardCharsets.UTF_8);
                    StringBuilder out = new StringBuilder(text.length());
                    for (String line : text.split("\n", -1)) {
                        String trimmed = line.trim();
                        if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                            out.append(remapDottedPrefix(trimmed, relocations));
                        } else {
                            out.append(line);
                        }
                        out.append('\n');
                    }
                    entries.put("META-INF/services/" + mappedService, out.toString().getBytes(StandardCharsets.UTF_8));
                } else if (n.equals("reference.conf") || n.endsWith("/reference.conf")) {
                    String text = new String(data, StandardCharsets.UTF_8);
                    entries.put(n, remapQuotedClassNames(text, relocations).getBytes(StandardCharsets.UTF_8));
                } else {
                    String mappedEntry = n;
                    for (var rel : relocations.entrySet()) {
                        if (n.startsWith(rel.getKey())) {
                            mappedEntry = rel.getValue() + n.substring(rel.getKey().length());
                            break;
                        }
                    }
                    entries.put(mappedEntry, data);
                }
            }
            if (m.getMainAttributes().getValue(Attributes.Name.MANIFEST_VERSION) == null) m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
            m.getMainAttributes().putValue("FMLModType", "GAMELIBRARY");
            String autoMod = m.getMainAttributes().getValue("Automatic-Module-Name");
            if (autoMod != null && !autoMod.isBlank()) {
                m.getMainAttributes().putValue("Automatic-Module-Name", autoMod + "." + moduleSuffix);
            }
            m.getEntries().clear();
            try (JarOutputStream jos = new JarOutputStream(os, m)) {
                for (var en : entries.entrySet()) {
                    ZipEntry z = new ZipEntry(en.getKey());
                    z.setTime(0);
                    jos.putNextEntry(z);
                    jos.write(en.getValue());
                    jos.closeEntry();
                }
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static String remapLibraryString(String s, Map<String, String> relocations) {
        if (s.length() < 5 || s.length() > 512) return s;
        if (s.startsWith("[") && s.endsWith(";")) {
            int dims = 0;
            while (dims < s.length() && s.charAt(dims) == '[') dims++;
            if (dims < s.length() - 2 && s.charAt(dims) == 'L') {
                String inner = s.substring(dims + 1, s.length() - 1);
                String mapped = remapLibraryString(inner, relocations);
                return mapped.equals(inner) ? s : s.substring(0, dims + 1) + mapped + ";";
            }
        }
        if (s.startsWith("L") && s.endsWith(";")) {
            String inner = s.substring(1, s.length() - 1);
            String mapped = remapLibraryString(inner, relocations);
            return mapped.equals(inner) ? s : "L" + mapped + ";";
        }
        for (var e : relocations.entrySet()) {
            String slashFrom = e.getKey();
            String slashTo = e.getValue();
            if (s.startsWith(slashFrom) && isClassLikePath(s)) {
                return slashTo + s.substring(slashFrom.length());
            }
            String dotFrom = slashFrom.replace('/', '.');
            String dotTo = slashTo.replace('/', '.');
            if (s.startsWith(dotFrom) && isClassLikePath(s)) {
                return dotTo + s.substring(dotFrom.length());
            }
        }
        return s;
    }

    private static boolean isClassLikePath(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(Character.isJavaIdentifierPart(c) || c == '.' || c == '/' || c == '$')) return false;
        }
        return true;
    }

    private static String remapDottedPrefix(String s, Map<String, String> relocations) {
        for (var e : relocations.entrySet()) {
            String dotFrom = e.getKey().replace('/', '.');
            if (s.startsWith(dotFrom)) return e.getValue().replace('/', '.') + s.substring(dotFrom.length());
        }
        return s;
    }

    private static final java.util.regex.Pattern QUOTED_CLASS = java.util.regex.Pattern.compile("\"([a-z][a-z0-9_.]*\\.[A-Z][A-Za-z0-9_$]*)\"");

    private static String remapQuotedClassNames(String text, Map<String, String> relocations) {
        java.util.regex.Matcher m = QUOTED_CLASS.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        while (m.find()) {
            String cls = m.group(1);
            String mapped = remapDottedPrefix(cls, relocations);
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement("\"" + mapped + "\""));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static Set<String> packages(byte[] jar) throws IOException {
        Set<String> out = new TreeSet<>();
        packages(jar, out, 0);
        return out;
    }

    /** Packages of a jar and of the jars nested in it in turn (ModernFix nests MixinExtras two deep: jarjar wrapper -> META-INF/jars/): a wrapped library is a second exporter the same way a top-level one is. */
    private static void packages(byte[] jar, Set<String> out, int depth) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                String n = e.getName();
                if (isNestedLibraryJar(n) && depth < 4) {
                    packages(in.readAllBytes(), out, depth + 1);
                    continue;
                }
                addPackage(out, n);
            }
        }
    }

    private static void addPackage(Set<String> out, String entry) {
        if (!entry.endsWith(".class") || entry.startsWith("META-INF/")) return;
        int slash = entry.lastIndexOf('/');
        if (slash > 0) out.add(entry.substring(0, slash));
    }

    /**
     * A jar-in-jar library of a modern mod: NeoForge's {@code META-INF/jarjar/} but also the other folders under {@code META-INF/} that a jar's
     * {@code jarjar/metadata.json} may name (C2ME nests Caffeine in {@code META-INF/jars/}).
     */
    static boolean isNestedLibraryJar(String entryName) {
        return entryName.startsWith("META-INF/") && entryName.endsWith(".jar") && entryName.indexOf('/', "META-INF/".length()) > 0;
    }

    /** package (slash form) to the name of a jar that contains classes of it; nested jar-in-jar libraries are looked into too. */
    static Map<String, String> scanProviders(List<Path> dirs, Set<Path> excluded) {
        Map<String, String> out = new HashMap<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) continue;
            try (var files = Files.list(dir)) {
                for (Path p : files.filter(f -> f.getFileName().toString().toLowerCase().endsWith(".jar")).sorted().toList()) {
                    String name = p.getFileName().toString();
                    if (name.toLowerCase().startsWith("legacyconnector") || excluded.contains(p.toAbsolutePath().normalize())) continue;
                    try (ZipFile zip = new ZipFile(p.toFile())) {
                        Set<String> pk = new HashSet<>();
                        Enumeration<? extends ZipEntry> en = zip.entries();
                        while (en.hasMoreElements()) {
                            ZipEntry e = en.nextElement();
                            String n = e.getName();
                            if (isNestedLibraryJar(n)) {
                                try (InputStream in = zip.getInputStream(e)) {
                                    for (String s : packages(in.readAllBytes())) out.putIfAbsent(s, name + " (nested " + n.substring(n.lastIndexOf('/') + 1) + ")");
                                }
                            } else {
                                addPackage(pk, n);
                            }
                        }
                        for (String s : pk) out.putIfAbsent(s, name);
                    } catch (IOException | RuntimeException e) {
                        LOG.debug("Legacy Connector: could not scan {} for libraries", p, e);
                    }
                }
            } catch (IOException e) {
                LOG.debug("Legacy Connector: could not list {}", dir, e);
            }
        }
        return out;
    }

    /** The Scala version of the jar named {@code provider} (from its library.properties), or null. */
    private static String providerScalaVersion(String provider, List<Path> dirs) {
        String file = provider.contains(" (") ? provider.substring(0, provider.indexOf(" (")) : provider;
        for (Path dir : dirs) {
            Path p = dir.resolve(file);
            if (!Files.isRegularFile(p)) continue;
            try (ZipFile zip = new ZipFile(p.toFile())) {
                ZipEntry e = zip.getEntry("library.properties");
                if (e == null) return null;
                Properties props = new Properties();
                try (InputStream in = zip.getInputStream(e)) {
                    props.load(in);
                }
                return props.getProperty("version.number");
            } catch (IOException | RuntimeException ex) {
                return null;
            }
        }
        return null;
    }

    // ---- which libraries does a legacy jar reference? ----

    static Set<String> scanUsage(Path jar) {
        Set<String> out = new TreeSet<>();
        List<Group> open = new ArrayList<>(GROUPS);
        List<Group> own = new ArrayList<>();
        for (Group g : GROUPS) if (g.compatibleWithOthers) own.add(g);
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements() && !(open.isEmpty() && own.isEmpty())) {   // own: every entry name is looked at
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!n.endsWith(".class") || n.startsWith("META-INF/")) continue;
                // the translation drops a jar's copy of a platform library (UniMixins' MixinExtras): that copy provides nothing, and
                // counting it would leave the game without the library on Forge 1.20.1, which does not ship MixinExtras
                boolean dropped = dev.modding.legacyconnector.loader.transform.LegacyJarTransformer.isPlatformLibrary(n);
                for (Group g : own) {
                    if (dropped) break;
                    int slash = n.lastIndexOf('/');
                    if (slash > 0 && g.usage.stream().anyMatch(n::startsWith)) out.add(OWN + g.id + ":" + n.substring(0, slash));
                }
                if (open.isEmpty()) continue;
                byte[] data;
                try (InputStream in = zip.getInputStream(e)) {
                    data = in.readAllBytes();
                }
                scanClassUsage(data, open, out);
            }
        } catch (IOException | RuntimeException e) {
            // unreadable: assume it may use everything rather than break it
            for (Group g : GROUPS) out.add(g.id);
        }
        return out;
    }

    /**
     * Inspects a class file's constant-pool type references (CONSTANT_Class / CONSTANT_NameAndType / CONSTANT_MethodType)
     * so arbitrary string literals or unrelated package substrings (e.g. {@code .../zakka/...}) and JDK-relocated imports
     * (e.g. {@code scala/actors/threadpool/Arrays}) never trigger false-positive library requirements.
     * Falls back to raw ASCII scanning for non-class test fixtures.
     */
    private static void scanClassUsage(byte[] data, List<Group> open, Set<String> out) {
        if (open.isEmpty()) return;
        if (data.length >= 4 && (data[0] & 0xFF) == 0xCA && (data[1] & 0xFF) == 0xFE
                && (data[2] & 0xFF) == 0xBA && (data[3] & 0xFF) == 0xBE) {
            try {
                org.objectweb.asm.ClassReader cr = new org.objectweb.asm.ClassReader(data);
                char[] buf = new char[cr.getMaxStringLength()];
                int count = cr.getItemCount();
                for (int i = 1; i < count && !open.isEmpty(); i++) {
                    int offset = cr.getItem(i);
                    if (offset == 0) continue;
                    int tag = cr.readByte(offset - 1);
                    if (tag == 7) { // CONSTANT_Class
                        String raw = cr.readUTF8(offset, buf);
                        if (raw != null) checkTypeOrDescriptor(raw, open, out);
                    } else if (tag == 12) { // CONSTANT_NameAndType
                        String desc = cr.readUTF8(offset + 2, buf);
                        if (desc != null) checkDescriptor(desc, open, out);
                    } else if (tag == 16) { // CONSTANT_MethodType
                        String desc = cr.readUTF8(offset, buf);
                        if (desc != null) checkDescriptor(desc, open, out);
                    }
                }
                return;
            } catch (RuntimeException ignored) {
                // malformed class file: fall back to raw byte scan below
            }
        }
        for (var it = open.iterator(); it.hasNext(); ) {
            Group g = it.next();
            for (String pattern : g.usage) {
                if (contains(data, pattern.getBytes(StandardCharsets.US_ASCII))) {
                    out.add(g.id);
                    it.remove();
                    break;
                }
            }
        }
    }

    private static void checkTypeOrDescriptor(String raw, List<Group> open, Set<String> out) {
        if (raw.isEmpty()) return;
        if (raw.charAt(0) == '[') {
            checkDescriptor(raw, open, out);
        } else {
            checkInternalType(raw, open, out);
        }
    }

    private static void checkDescriptor(String desc, List<Group> open, Set<String> out) {
        int len = desc.length();
        for (int i = 0; i < len && !open.isEmpty(); i++) {
            if (desc.charAt(i) == 'L') {
                int end = desc.indexOf(';', i + 1);
                if (end < 0) break;
                checkInternalType(desc.substring(i + 1, end), open, out);
                i = end;
            }
        }
    }

    private static void checkInternalType(String internalName, List<Group> open, Set<String> out) {
        if (dev.modding.legacyconnector.loader.transform.LegacyRemapper.isJdkRelocated(internalName)) return;
        for (var it = open.iterator(); it.hasNext(); ) {
            Group g = it.next();
            for (String pattern : g.usage) {
                if (internalName.startsWith(pattern)) {
                    out.add(g.id);
                    it.remove();
                    break;
                }
            }
        }
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        int last = hay.length - needle.length;
        byte first = needle[0];
        outer:
        for (int i = 0; i <= last; i++) {
            if (hay[i] != first) continue;
            for (int j = 1; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return true;
        }
        return false;
    }

    private static long safeSize(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return -1;
        }
    }

    private static long safeMtime(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return -1;
        }
    }

    private static Properties loadUsageCache(Path cacheDir) {
        Properties p = new Properties();
        Path f = cacheDir.resolve("library-usage.properties");
        if (Files.exists(f)) {
            try (InputStream in = Files.newInputStream(f)) {
                p.load(in);
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: could not read the library usage cache", e);
            }
        }
        return p;
    }

    private static void saveUsageCache(Path cacheDir, Properties all, List<LegacyJar> current) {
        // only entries of the current jars, so the file does not grow
        Properties out = new Properties();
        for (LegacyJar jar : current) {
            Path p = jar.existing();
            String key = p.toAbsolutePath() + "|" + safeSize(p) + "|" + safeMtime(p) + "|g" + GROUPS.size() + USAGE_CACHE_TAG;
            String v = all.getProperty(key);
            if (v != null) out.setProperty(key, v);
        }
        try (OutputStream os = Files.newOutputStream(cacheDir.resolve("library-usage.properties"))) {
            out.store(os, "which bundled libraries each legacy jar references");
        } catch (IOException e) {
            LOG.debug("Legacy Connector: could not write the library usage cache", e);
        }
    }
}
