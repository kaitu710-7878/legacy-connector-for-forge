package dev.modding.legacyconnector.loader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.moddiscovery.AbstractJarFileDependencyLocator;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.ModFileFactory;
import dev.modding.legacyconnector.loader.shim.ClassInfo;
import dev.modding.legacyconnector.loader.shim.ShimIndex;
import dev.modding.legacyconnector.loader.synth.SynthDemand;
import dev.modding.legacyconnector.loader.synth.SynthJarBuilder;
import dev.modding.legacyconnector.loader.transform.LegacyJarTransformer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Entry point of the loader half, discovered by Forge 1.20.1 FML as an {@code IDependencyLocator} service
 * ({@link AbstractJarFileDependencyLocator}).
 *
 * <p>Scans {@code mods/}, {@code mods/1.7.10/}, {@code mods/1.7.2/}, {@code mods/1.12.2/}, and {@code mods/1.11.2/}
 * for legacy Forge jars, translates them into cached Forge 1.20.1 jars, and returns them as Forge {@link IModFile}s.
 * The original jars are never modified.</p>
 */
public final class LegacyModLocator extends AbstractJarFileDependencyLocator {
    private static final Logger LOG = LoggerFactory.getLogger("Legacy Connector");
    /** Nested runtime (shim) mod inside the distributed loader jar. Absent in development. */
    static final String EMBEDDED_RUNTIME = "/META-INF/legacyconnector/runtime";
    /** More mod archives than one mod's distribution bundle carries (the mod, its core, a library or two). */
    private static final int MAX_BUNDLE_ARCHIVES = 4;

    @Override
    public String name() {
        return "legacyconnector";
    }

    @Override
    public void initArguments(Map<String, ?> arguments) {
        // No custom launch arguments required.
    }

    /**
     * Called early from {@link NativeCrossCallsCoreMod#initialize} before {@code ModsFolderLocator} scans top-level
     * {@code mods/}. Moves legacy 1.7.10 / 1.12.2 jars out of {@code mods/} into {@code mods/<version>/} when
     * {@code legacy.autoSortMods} is enabled so Forge's mods-folder scanner never opens them or hits bundled Mixin services.
     */
    static void earlyAutoSortMods() {
        try {
            Path modsDir = FMLPaths.MODSDIR.get();
            if (modsDir == null || !Files.isDirectory(modsDir) || !autoSortMods(modsDir)) return;
            try (Stream<Path> files = Files.list(modsDir)) {
                List<Path> candidates = files.filter(f -> Files.isRegularFile(f) && isModArchive(f))
                        .filter(f -> !f.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("legacyconnector"))
                        .sorted(Comparator.comparing(f -> f.getFileName().toString().toLowerCase(Locale.ROOT)))
                        .toList();
                for (Path p : candidates) {
                    try {
                        LegacyJar jar = LegacyJarInspector.inspect(p);
                        if (jar != null && jar.version != null) {
                            moveIntoVersionFolder(p, modsDir, jar.sourceVersion != null ? jar.sourceVersion : jar.version);
                        }
                    } catch (IOException | RuntimeException e) {
                        LOG.debug("Legacy Connector: early auto-sort skipped {}: {}", p.getFileName(), e.toString());
                    }
                }
            }
        } catch (Throwable t) {
            LOG.debug("Legacy Connector: early auto-sort unavailable ({})", t.toString());
        }
    }

    /**
     * 1.12 jars may carry libraries and coremods as nested jars named by the {@code ContainedDeps} manifest attribute (stored under
     * {@code META-INF/libraries/}); Forge unpacked them next to the mods. They are extracted and handled as legacy jars of their own. The entry is
     * looked up under the name the manifest gives (Immersive Engineering's has a folder in it) and stored under its plain file name.
     */
    private static void addContainedDeps(Path jarPath, Path nestedDir, List<LegacyJar> legacy, Set<String> seenNames) {
        try (ZipFile zip = new ZipFile(jarPath.toFile())) {
            var entry = zip.getEntry("META-INF/MANIFEST.MF");
            if (entry == null) return;
            String deps;
            try (var in = zip.getInputStream(entry)) {
                deps = new Manifest(in).getMainAttributes().getValue("ContainedDeps");
            }
            if (deps == null || deps.isBlank()) return;
            ArchiveBudget budget = new ArchiveBudget();
            for (String dep : deps.trim().split("\\s+")) {
                String name = ArchivePaths.plainArchiveName(dep);
                Path target = ArchivePaths.child(nestedDir, name);
                if (target == null) {
                    LOG.warn("Legacy Connector: {} names a contained library \"{}\", which is not a usable file name; it is not unpacked", jarPath.getFileName(), ArchivePaths.shown(dep));
                    continue;
                }
                var nested = zip.getEntry("META-INF/libraries/" + dep);
                if (nested == null) nested = zip.getEntry(dep);
                if (nested == null || !seenNames.add(dep.toLowerCase(Locale.ROOT))) continue;
                Files.createDirectories(nestedDir);
                try (var in = zip.getInputStream(nested)) {
                    Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                }
                LegacyJar jar = LegacyJarInspector.inspect(target);
                if (jar != null) legacy.add(jar);
            }
        } catch (ArchiveBudget.LimitException e) {
            LOG.warn("Legacy Connector: the contained libraries of {} are not unpacked any further: {}", jarPath.getFileName(), e.getMessage());
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: could not read the contained dependencies of {}", jarPath, e);
        }
    }

    static int modpackArchiveSize(Path archive) {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            int inner = 0;
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String n = e.getName();
                if (e.isDirectory() || n.startsWith("__MACOSX/") || n.startsWith("META-INF/")) continue;
                String lower = n.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".class")) return 0;
                if (lower.endsWith(".jar") || lower.endsWith(".zip")) inner++;
            }
            return inner > MAX_BUNDLE_ARCHIVES ? inner : 0;
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    public static List<Path> bundledMods(Path archive, Path nestedDir) {
        List<Path> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            List<ZipEntry> inner = new ArrayList<>();
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String n = e.getName();
                if (e.isDirectory() || n.startsWith("__MACOSX/")) continue;
                String lower = n.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".class")) return List.of();
                if (n.startsWith("META-INF/")) continue;
                if (lower.endsWith(".jar") || lower.endsWith(".zip")) inner.add(e);
            }
            String base = archive.getFileName().toString().replaceAll("(?i)[.](zip|jar)$", "");
            ArchiveBudget budget = new ArchiveBudget();
            for (ZipEntry e : inner) {
                Path target = innerArchive(archive, base, e.getName(), nestedDir);
                if (target == null) continue;
                Files.createDirectories(nestedDir);
                try (InputStream in = zip.getInputStream(e)) {
                    budget.copyTo(in, target);
                } catch (ArchiveBudget.LimitException limit) {
                    LOG.warn("Legacy Connector: the mods inside {} are not unpacked any further: {}", archive.getFileName(), limit.getMessage());
                    break;
                }
                try {
                    if (LegacyJarInspector.inspect(target) != null) out.add(target);
                    else Files.deleteIfExists(target);
                } catch (IOException | RuntimeException ex) {
                    Files.deleteIfExists(target);
                }
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: could not look for bundled mods in {}", archive, e);
            return List.of();
        }
        return out;
    }

    /** Where an archive entry is unpacked under the nested-archive cache. */
    private static Path innerArchive(Path archive, String base, String entryName, Path nestedDir) {
        String name = ArchivePaths.plainArchiveName(entryName);
        Path target = name == null ? null : ArchivePaths.child(nestedDir, base + "-" + name);
        if (target == null) {
            LOG.warn("Legacy Connector: {} holds an archive \"{}\", which is not a usable file name; it is not unpacked",
                    archive.getFileName(), ArchivePaths.shown(entryName));
        }
        return target;
    }

    private static Path packagedMod(Path archive, Path nestedDir) {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String n = e.getName();
                if (e.isDirectory() || !n.matches("(?i)[^/]*mods?[ _-]?folder[^/]*/[^/]+[.](zip|jar)")) continue;
                Path target = innerArchive(archive, archive.getFileName().toString().replaceAll("[.](zip|jar)$", ""), n, nestedDir);
                if (target == null) continue;
                Files.createDirectories(nestedDir);
                try (var in = zip.getInputStream(e)) {
                    Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return target;
            }
        } catch (ArchiveBudget.LimitException e) {
            LOG.warn("Legacy Connector: the mod inside {} is not unpacked: {}", archive.getFileName(), e.getMessage());
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: could not look for a packaged mod in {}", archive, e);
        }
        return null;
    }

    private static boolean nativeModArchive(Path archive) {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            return zip.getEntry("META-INF/mods.toml") != null
                    || zip.getEntry("META-INF/neoforge.mods.toml") != null
                    || zip.getEntry("fabric.mod.json") != null;
        } catch (IOException e) {
            return false;
        }
    }

    private void addDiscovered(Path path, List<IModFile> discovered, Set<Path> submittedPaths) {
        if (path == null || !Files.isRegularFile(path)) return;
        Path norm = path.toAbsolutePath().normalize();
        if (!submittedPaths.add(norm)) return;
        var res = createMod(path);
        if (res.file() != null) {
            discovered.add(res.file());
            SingleArchiveResources.record(res.file(), path);
        } else if (res.ex() != null) {
            LOG.error("Legacy Connector: Forge rejected generated mod file {}: {}", path.getFileName(), res.ex().getMessage(), res.ex());
        }
    }

    private void submitSplitPackages(
            SplitPackageResolver.Outcome split,
            List<Path> inputs,
            Map<Path, Path> overlayOriginals,
            List<IModFile> discovered,
            Set<Path> submittedPaths,
            Set<Path> keep) {
        if (split.sharedLibrary() != null) {
            LOG.info("Legacy Connector: {} packages shared by multiple mod jars were merged into {}",
                    split.sharedPackages().size(), split.sharedLibrary().getFileName());
            // a library several jars ship in different versions is served whole from one copy: which one, and why
            for (String l : split.libraries()) LOG.info("Legacy Connector: shared library {}", l);
            if (keep != null) keep.add(split.sharedLibrary());
            addDiscovered(split.sharedLibrary(), discovered, submittedPaths);
        }
        Map<Path, Path> served = new LinkedHashMap<>();
        for (int i = 0; i < split.jars().size(); i++) {
            Path path = split.jars().get(i);
            if (keep != null) keep.add(path);
            Path original = i < inputs.size() ? overlayOriginals.get(inputs.get(i)) : null;
            if (original != null && OverlayJars.isOverlay(path)) {
                try {
                    Path norm = path.toAbsolutePath().normalize();
                    if (!submittedPaths.add(norm)) continue;
                    IModFile file = ModFileFactory.FACTORY.build(OverlayJars.contents(path, original), this, this::manifestParser);
                    discovered.add(file);
                    SingleArchiveResources.record(file, path);
                    served.put(path, original);
                    continue;
                } catch (IOException | RuntimeException e) {
                    LOG.error("Legacy Connector: {} cannot be read together with {}; loading the translated classes alone", path.getFileName(), original, e);
                }
            }
            addDiscovered(path, discovered, submittedPaths);
        }
        LoaderFlags.OVERLAY_ORIGINALS.set(OverlayJars.describe(served));
        if (!served.isEmpty()) LOG.info("Legacy Connector: {} translated mod(s) read their unchanged files from the installed jars (class-only cache)", served.size());
    }

    /** Whether {@code original} can serve a class-only translation's files: a regular .jar or .zip file outside the layer's own folder. */
    static boolean overlayable(Path original, Path layerDir) {
        if (original == null || !Files.isRegularFile(original)) return false;
        String name = original.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".jar") && !name.endsWith(".zip")) return false;
        return !original.toAbsolutePath().normalize().startsWith(layerDir);
    }

    private static boolean overlayUsable(Path translated, Path original, boolean classOnly) {
        if (!OverlayJars.isOverlay(translated)) return true;
        if (!classOnly) return false;
        if (OverlayJars.matches(translated, original)) return true;
        LOG.info("Legacy Connector: {} is translated again: files it reads from {} changed", translated.getFileName(), original.getFileName());
        return false;
    }

    static Path[] unwrapRootFolder(Path archive, Path nestedDir) {
        return unwrapRootFolder(archive, nestedDir, new ArchiveBudget());
    }

    static Path[] unwrapRootFolder(Path archive, Path nestedDir, ArchiveBudget budget) {
        String lower = archive.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".zip") && !lower.endsWith(".jar")) return null;
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            String root = null;
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                String n = entries.nextElement().getName();
                if (n.startsWith("__MACOSX/") || n.endsWith(".DS_Store")
                        || n.equals("META-INF/") || n.equalsIgnoreCase("META-INF/MANIFEST.MF")) continue;
                int slash = n.indexOf('/');
                if (slash <= 0) return null;
                String top = n.substring(0, slash + 1);
                if (root == null) root = top;
                else if (!root.equals(top)) return null;
            }
            if (root == null || root.equalsIgnoreCase("META-INF/") || root.equals("assets/") || root.equals("mods/") || root.equals("net/") || root.equals("cpw/")) return null;
            if (zip.getEntry(root + "assets/") == null && zip.getEntry(root + "mcmod.info") == null && zip.getEntry(root + "pack.mcmeta") == null) return null;
            Files.createDirectories(nestedDir);
            String base = archive.getFileName().toString().replaceAll("(?i)[.](zip|jar)$", "");
            Path target = nestedDir.resolve(base + "-unwrapped.jar");
            Path dir = nestedDir.resolve(base + "-dir").normalize();
            Path stampFile = nestedDir.resolve(base + "-unwrapped.stamp");
            String stamp = Files.size(archive) + ":" + Files.getLastModifiedTime(archive).toMillis();
            if (Files.isRegularFile(target) && Files.isDirectory(dir) && Files.isRegularFile(stampFile)
                    && stamp.equals(Files.readString(stampFile).trim())) {
                return new Path[] {target, dir};
            }
            Files.createDirectories(dir);
            Set<String> written = new java.util.HashSet<>();
            Path tmp = Files.createTempFile(nestedDir, "unwrap-", ".tmp");
            try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(tmp))) {
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    String n = e.getName();
                    if (n.startsWith("__MACOSX/") || n.endsWith(".DS_Store") || n.equals(root) || e.isDirectory()) continue;
                    boolean inside = n.startsWith(root);
                    String rel = inside ? n.substring(root.length()) : n;
                    if (!inside && zip.getEntry(root + n) != null || !written.add(rel)) continue; // the folder's own file wins
                    Path dest = ArchivePaths.inside(dir, rel);
                    if (dest == null) {
                        LOG.warn("Legacy Connector: {} holds a file \"{}\", which is not a usable name; it is left out", archive.getFileName(), ArchivePaths.shown(n));
                        continue;
                    }
                    Files.createDirectories(dest.getParent());
                    out.putNextEntry(new ZipEntry(rel));
                    Files.deleteIfExists(dest); // written anew, never through a link that is there
                    try (var in = zip.getInputStream(e); OutputStream file = Files.newOutputStream(dest)) {
                        budget.copy(in, out, file);
                    }
                    out.closeEntry();
                }
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(tmp);
                throw e;
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(stampFile, stamp);
            return new Path[] {target, dir};
        } catch (ArchiveBudget.LimitException e) {
            LOG.warn("Legacy Connector: {} is not unpacked: {}", archive.getFileName(), e.getMessage());
            return null;
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: could not unwrap the root folder of {}", archive, e);
            return null;
        }
    }

    /** The jar holds CodeChickenLib's {@code CCRenderState} (its own package or a repackaged copy): static scratch state shared by every renderer built on it. */
    private static boolean sharesStaticRenderState(Path jar) {
        if (jar == null || !Files.isRegularFile(jar)) return false;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.endsWith("/lib/render/CCRenderState.class")) return true;
            }
        } catch (IOException | RuntimeException e) {
            // an unreadable jar is reported elsewhere
        }
        return false;
    }

    @Override
    public List<IModFile> scanMods(Iterable<IModFile> loadedMods) {
        List<IModFile> discovered = new ArrayList<>();
        Set<Path> locatedPaths = new HashSet<>();
        Set<Path> submittedPaths = new HashSet<>();
        List<Path> nativeModArchives = new ArrayList<>();
        Set<String> loadedModIds = new HashSet<>();
        for (IModFile modFile : loadedMods) {
            Path fp = modFile.getFilePath();
            if (fp != null) {
                Path norm = fp.toAbsolutePath().normalize();
                locatedPaths.add(norm);
                submittedPaths.add(norm);
                if (Files.isRegularFile(fp)) nativeModArchives.add(fp);
            }
            var modFileInfo = modFile.getModFileInfo();
            if (modFileInfo != null && modFileInfo.getMods() != null) {
                for (IModInfo info : modFileInfo.getMods()) {
                    if (info.getModId() != null) loadedModIds.add(info.getModId().toLowerCase(Locale.ROOT));
                }
            }
        }

        Path gameDir = FMLPaths.GAMEDIR.get();
        dev.modding.legacyconnector.loader.transform.compat.MixinAdmissionPolicy.configure(gameDir);
        dev.modding.legacyconnector.loader.transform.MixinToggleConfigs.configure(gameDir);
        Path modsDir = FMLPaths.MODSDIR.get();
        QUARANTINED = Quarantine.enabled(modsDir) ? Quarantine.read(gameDir, loaderBuildId()) : Map.of();
        Path cacheDir = gameDir.resolve(".legacyconnector").resolve("cache");
        Path coremodEvidence = gameDir.resolve(".legacyconnector").resolve("coremod-transform-evidence.tsv");
        Path coremodRequests = gameDir.resolve(".legacyconnector").resolve("coremod-mixin-requests.tsv");
        LoaderFlags.COREMOD_TRANSFORM_EVIDENCE.clear();
        LoaderFlags.COREMOD_MIXIN_REQUESTS.clear();
        dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixCoreEvidence.clearNotification();
        try {
            try { Files.deleteIfExists(coremodEvidence); Files.deleteIfExists(coremodRequests); }
            catch (IOException e) { LOG.warn("Cannot remove old coremod proof; it will not be used", e); }
            Files.createDirectories(cacheDir);
            loadDigestStore(gameDir.resolve(".legacyconnector").resolve("jar-digests.txt"));
            currentSide = side();
            Path runtimeJar = extractRuntime(cacheDir);

            LOG.info("Legacy Connector For Forge {} (loader) starting", Provenance.translatorVersion());
            Mc1112Jars.configure(LibraryBridges.readConfig(modsDir));
            Mc172Jars.configure(LibraryBridges.readConfig(modsDir));
            dev.modding.legacyconnector.loader.transform.AddonClassPatchers.init(modsDir, LibraryBridges.readConfig(modsDir));

            ShimIndex index = loadShimIndex(runtimeJar);
            dev.modding.legacyconnector.loader.audit.LivenessSource liveness = dev.modding.legacyconnector.loader.audit.LivenessSource.load(
                    runtimeJar, LoaderFlags.SHIM_INDEX.get());
            AUDIT_SIDECARS.clear();
            LOG.info("Legacy Connector: shim index has {} legacy API classes", index.size());

            unreadableNotes.clear();
            notSupportedNotes.clear();
            leftOutNotes.clear();
            List<LegacyJar> legacy = new ArrayList<>();
            Set<String> seenNames = new HashSet<>();
            List<Path> modDirs = List.of(
                    modsDir,
                    modsDir.resolve(Mc172Jars.FOLDER),
                    modsDir.resolve("1.7.10"),
                    modsDir.resolve("1.12.2"),
                    modsDir.resolve(Mc1112Jars.FOLDER));
            Set<Path> movedHere = new HashSet<>();
            prefetchInspections(modDirs, locatedPaths);
            for (Path dir : modDirs) {
                if (!Files.isDirectory(dir)) continue;
                try (Stream<Path> files = Files.list(dir)) {
                    for (Path p0 : files.filter(LegacyModLocator::isModArchive)
                            .sorted(Comparator.comparing(f -> f.getFileName().toString().toLowerCase(Locale.ROOT))).toList()) {
                        TranslationPool.heartbeat();
                        Path p = p0;
                        Path norm = p.toAbsolutePath().normalize();
                        if (locatedPaths.contains(norm) || !seenNames.add(p.getFileName().toString().toLowerCase(Locale.ROOT))) continue;
                        try {
                            Path nestedRoot = gameDir.resolve(".legacyconnector").resolve("nested");
                            // an archive taken out of one in mods/<version>/ keeps that folder: the version of a small mod is told by it alone
                            Path unpackRoot = dir.equals(modsDir) ? nestedRoot : nestedRoot.resolve(dir.getFileName().toString());
                            int packed = modpackArchiveSize(p);
                            if (packed > 0) {
                                locatedPaths.add(norm);
                                LOG.warn("Legacy Connector: {} is an archive of {} mod files, not a mod; it is not loaded (unpack the mods you want into mods/)",
                                        p.getFileName(), packed);
                                notSupportedNotes.add(p.getFileName() + ": an archive of " + packed + " mod files (a modpack zip?), not a mod; not loaded. Unpack the mods you want into mods/.");
                                continue;
                            }
                            List<Path> bundled = bundledMods(p, unpackRoot);
                            if (!bundled.isEmpty()) {
                                for (Path inner : bundled) {
                                    LegacyJar innerJar = LegacyJarInspector.inspect(inner);
                                    if (innerJar == null) continue;
                                    innerJar.bundledIn = p.getFileName().toString();
                                    innerJar.notes.add("Unpacked from the bundle " + innerJar.bundledIn);
                                    legacy.add(innerJar);
                                    addContainedDeps(inner, nestedRoot, legacy, seenNames);
                                }
                                continue;
                            }
                            Path packaged = packagedMod(p, unpackRoot);
                            Path unwrappedDir = null;
                            if (packaged == null) {
                                Path[] unwrapped = unwrapRootFolder(p, unpackRoot);
                                if (unwrapped != null) {
                                    packaged = unwrapped[0];
                                    unwrappedDir = unwrapped[1];
                                }
                            }
                            LegacyJar jar = inspectPrefetched(packaged != null ? packaged : p);
                            if (jar != null && jar.sourceVersion == LegacyVersion.V1_7_2 && !Mc172Jars.enabled()) {
                                locatedPaths.add(norm);
                                notSupportedNotes.add(Mc172Jars.reportLine(p.getFileName().toString(), jar.versionEvidence));
                                continue;
                            }
                            if (jar == null && packaged == null && MixinOnlyJars.isMixinOnly(p)) {
                                locatedPaths.add(norm);
                                LOG.info("Legacy Connector: {} only declares mixin configs; they are applied with the legacy jar that holds the mixin classes", p.getFileName());
                                continue;
                            }
                            String tweak = jar == null && packaged == null ? MixinOnlyJars.tweakerOnly(p) : null;
                            if (tweak != null) {
                                locatedPaths.add(norm);
                                LibraryBridges.EngineMod engine = LibraryBridges.engineModNamed(tweak);
                                LOG.info("Legacy Connector: {} is a LaunchWrapper tweaker ({}), not a Forge mod; not loaded{}", p.getFileName(), tweak,
                                        engine != null ? ": " + engine.reason() + (engine.replacement() == null || engine.replacement().isBlank() ? "" : " (use " + engine.replacement() + ")") : "");
                                continue;
                            }
                            if (jar == null && packaged == null && nativeModArchive(p)) nativeModArchives.add(p);
                            if (jar == null && LegacyJarInspector.takeDerivative(p)) {
                                locatedPaths.add(norm);
                                LOG.warn("Legacy Connector: {} is a translated copy of another mod made by Legacy Connector (not an original). "
                                        + "It is not loaded; put the original mod in mods/ instead and Legacy Connector translates it here.", p.getFileName());
                                continue;
                            }
                            if (jar != null && jar.version != null && dir.equals(modsDir) && autoSortMods(modsDir)) {
                                Path moved = moveIntoVersionFolder(p, modsDir, jar.sourceVersion != null ? jar.sourceVersion : jar.version);
                                if (moved != null) {
                                    movedHere.add(moved);
                                    if (jar.path != null && jar.path.equals(p)) jar.path = moved;
                                    p = moved;
                                }
                            }
                            if (jar != null) {
                                if (unwrappedDir != null) jar.sourceDir = unwrappedDir;
                                legacy.add(jar);
                                // a legacy mod's libraries only: an archive that is not one of ours is not unpacked
                                addContainedDeps(p, nestedRoot, legacy, seenNames);
                            }
                        } catch (IOException | RuntimeException e) {
                            noteUnreadable(p, e);
                        }
                    }
                }
                for (Path[] packed : DirectoryMods.pack(dir, gameDir.resolve(".legacyconnector").resolve("dirmods"))) {
                    if (!seenNames.add(packed[0].getFileName().toString().toLowerCase(Locale.ROOT))) continue;
                    try {
                        LegacyJar jar = LegacyJarInspector.inspect(packed[0]);
                        if (jar == null) continue;
                        jar.sourceDir = packed[1];
                        legacy.add(jar);
                    } catch (IOException | RuntimeException e) {
                        LOG.debug("Legacy Connector: could not inspect {}", packed[1], e);
                    }
                }
            }
            LegacyApiProviders.standDown(legacy, nativeModArchives, path -> locatedPaths.add(path.toAbsolutePath().normalize()));
            List<LegacyApiDonors.Donor> donors = LegacyApiDonors.find(modsDir, nativeModArchives);
            for (LegacyApiDonors.Donor d : donors) {
                if (d.source() != null) continue;
                LOG.warn("Legacy Connector: {}", d.missing());
            }
            SplitPackageResolver.nativeLibraries(nativeModArchives);
            if (legacy.isEmpty()) {
                if (runtimeJar != null) addDiscovered(runtimeJar, discovered, submittedPaths);
                return discovered;
            }
            List<LibraryBridges.Bridge> bridges = LibraryBridges.active(modsDir);
            for (LegacyJar j : LibraryBridges.hostEngineLibraries(legacy)) {
                LOG.info("Legacy Connector: {} {}", j.fileName(), j.notes.get(j.notes.size() - 1));
            }
            // a skipped engine mod's settings that its installed native replacement reads under another name (Oculus' shader pack choice to Iris)
            LegacyApiLibraries1122.clearInPlace();
            dev.modding.legacyconnector.loader.compat.TinkersApiRelocation1122.apply(modsDir, legacy, LibraryBridges.seenModernIds());
            NativeSuccessorApis1122.apply(modsDir, legacy, LibraryBridges.seenModernIds(), bridges);
            List<SideBySide.Unit> crossVersionUnits = dropDuplicateMods(legacy, SideBySide.enabled(LibraryBridges.readConfig(modsDir)));
            boolean tinkersReplaced = dev.modding.legacyconnector.loader.compat.TinkersReplaced1710.apply(legacy, LibraryBridges.seenModernIds());
            List<SideBySide.Unit> apiUnits = SideBySide.enabled(LibraryBridges.readConfig(modsDir))
                    ? LegacyApiLibraries1122.discover(modsDir, gameDir.resolve(".legacyconnector/api"), LibraryBridges.seenModernIds(), legacy, LegacyApiDonors.sources(donors))
                    : List.of();
            dev.modding.legacyconnector.loader.transform.compat.TinkersLoaded1122.prepare(legacy, tinkersReplaced);
            crossVersionUnits = new ArrayList<>(crossVersionUnits);
            crossVersionUnits.addAll(apiUnits);
            SideBySide.setCurrent(SideBySide.NONE);
            Map<LegacyJar, String> sideBySideNotes = Map.of();
            {
                SideBySidePlanner.Result sbs = SideBySidePlanner.plan(legacy, Set.of(),
                        LibraryBridges.readConfig(modsDir), crossVersionUnits, j -> LibraryBridges.bridgedBy(j, bridges) != null);
                SideBySide.setCurrent(sbs.plan());
                sideBySideNotes = sbs.notes();
                for (String line : sbs.notes().values()) LOG.info("Legacy Connector:{}", line.stripTrailing());
            }
            Set<Path> libraryKeep = new HashSet<>();
            LIBRARY_SKIPS.clear();
            List<LegacyJar> libraryUsers = legacy.stream()
                    .filter(j -> skipReason(j) == null && LibraryBridges.replacing(j, bridges) == null && LibraryBridges.obsoleteReason(j) == null).toList();
            TranslationPool.heartbeat();
            BundledLibraries.Result libraries = BundledLibraries.provide(
                    libPath -> addDiscovered(libPath, discovered, submittedPaths), cacheDir, libraryUsers, modDirs, LOADER_DIGEST, libraryKeep);
            TranslationPool.heartbeat();
            LIBRARY_SKIPS.putAll(libraries.unsupported());
            activeLibraryRelocations = libraries.relocatedPackages();
            libraryNotes = libraries.notes();
            liteNotes = liteLoaderNotes(modDirs, locatedPaths, legacy);
            LegacyVersion.setBridgedRoots(bridges.stream().map(LibraryBridges.Bridge::apiRoot).toList());

            List<String> present = new ArrayList<>();
            List<String> presentTagged = new ArrayList<>();
            for (LegacyJar j : legacy) {
                if (LibraryBridges.obsoleteReason(j) != null || clientOnlyHere(j)) continue;
                // Coremod containers (e.g. NEI) participate in @Optional checks even without an @Mod class.
                String prefix = j.version == null ? "" : j.version.family().id() + ":";
                for (var m : j.mods) {
                    present.add(m.legacyId);
                    presentTagged.add(prefix + m.legacyId);
                }
                for (String id : j.containerModIds) {
                    present.add(id);
                    // Player API only patches 1.7.10's own player classes, which does not happen here (CoreModPlugins.WITHOUT_EFFECT)
                    if (!"api.player.forge.PlayerAPIPlugin".equals(j.coreModClass)) presentTagged.add(prefix + id);
                }
            }
            for (SideBySide.Unit u : apiUnits) {
                present.add(u.modId());
                presentTagged.add(LegacyVersion.V1_12_2.id() + ":" + u.modId());
            }
            if (tinkersReplaced) {
                present.add("TConstruct");
                presentTagged.add("TConstruct");
            }
            for (LibraryBridges.Bridge b : bridges) if (b.legacyModId() != null) present.add(b.legacyModId());
            Map<String, String> apis = new LinkedHashMap<>();
            Set<String> apiPackages = new java.util.LinkedHashSet<>();
            for (LegacyJar j : legacy) for (String[] api : clientOnlyHere(j) ? List.<String[]>of() : j.apis) {
                apis.putIfAbsent(api[0], api[1] == null ? "" : api[1]);
                apiPackages.add(api[3]);
            }
            present.addAll(apis.keySet());
            for (LibraryBridges.Bridge b : bridges) if (b.legacyModId() != null) presentTagged.add(b.legacyModId());
            presentTagged.addAll(apis.keySet());
            LoaderFlags.LEGACY_APIS.set(apis.entrySet().stream().map(e -> e.getKey() + "@" + e.getValue())
                    .collect(java.util.stream.Collectors.joining(",")));
            LoaderFlags.LEGACY_API_PACKAGES.set(String.join(",", apiPackages));
            LoaderFlags.PRESENT_LEGACY_MODS.set(String.join(",", presentTagged));

            if (LoaderFlags.RENDER_LOCK.get() == null) {
                for (LegacyJar j : legacy) {
                    if (skipReason(j) == null && j.version != LegacyVersion.V1_12_2 && sharesStaticRenderState(j.path)) {
                        LoaderFlags.RENDER_LOCK.set("true");
                        LOG.info("Legacy Connector: {} has a render library with static state; legacy renderers on the render thread take the capture lock", j.path.getFileName());
                        break;
                    }
                }
            }
            LOG.info("Legacy Connector: process id {} game directory {}", ProcessHandle.current().pid(), System.getProperty("user.dir"));
            String loaderSwitches = LoaderFlags.nonDefaultSummary();
            if (!loaderSwitches.isEmpty()) LOG.info("Legacy Connector: loader switches set to a non-default value: {}", loaderSwitches);
            LoaderFlags.BRIDGED_MODS.set(String.join(",", Stream.concat(bridges.stream().map(LibraryBridges.Bridge::legacyModId),
                    Stream.of(tinkersReplaced ? "TConstruct" : null)).filter(java.util.Objects::nonNull).toList()));
            if (!bridges.isEmpty()) LOG.info("Legacy Connector: bridging {} to their modern replacements", bridges);

            MISSING_DEPENDENCIES.clear();
            {
                List<LegacyJar> checked = legacy.stream().filter(j -> skipReason(j) == null && LibraryBridges.replacing(j, bridges) == null
                        && LibraryBridges.obsoleteReason(j) == null).toList();
                Set<String> modernIds = new HashSet<>(LibraryBridges.seenModernIds());
                modernIds.addAll(loadedModIds);
                Set<String> have = LegacyDependencies.presentIds(legacy, bridges, modernIds, apis.keySet());
                if (tinkersReplaced) have.add("tconstruct");
                StringBuilder lines = new StringBuilder();
                List<LegacyDependencies.Problem> problems = new ArrayList<>(LegacyDependencies.check(checked, have, bridges, "CLIENT".equals(side())));
                List<Path> allJars = new ArrayList<>(legacy.stream().map(LegacyJar::existing).toList());
                allJars.addAll(nativeJars(modsDir));
                problems.addAll(MissingLegacyApi.check(checked, LegacyDependencies.presentIds(legacy, bridges, Set.of(), apis.keySet()), modernIds, allJars,
                        c -> index.contains("legacyconnector/v1_12_2/" + c) || index.contains("legacyconnector/v1_7_10/" + c), donors));
                for (LegacyDependencies.Problem p : problems) {
                    LegacyJar owner = checked.stream().filter(j -> j.mods.contains(p.mod())).findFirst().orElse(null);
                    if (p.fatal()) {
                        LOG.error("Legacy Connector: {}", p.message());
                        MISSING_DEPENDENCIES.computeIfAbsent(owner, k -> new ArrayList<>()).add(p.message());
                        lines.append(p.mod().legacyId).append("\t").append(p.message()).append("\n");
                    } else {
                        LOG.warn("Legacy Connector: {}", p.message());
                        if (owner != null) owner.notes.add(p.message());
                    }
                }
                LoaderFlags.MISSING_DEPENDENCIES.set(lines.toString());
                warnOptionalMods(checked, modernIds, modsDir);
            }
            String side = side();
            LegacyJarTransformer transformer = new LegacyJarTransformer(index, LegacyModLocator.class.getClassLoader())
                    .presentMods(present).side(side).relocatedLibraryPackages(activeLibraryRelocations);
            final boolean classOnly = OverlayJars.enabled(modsDir);
            final Path layerDir = cacheDir.getParent().toAbsolutePath().normalize();
            if (classOnly) transformer.overlays((jar0, out0) -> !out0.getFileName().toString().startsWith("donor-") && overlayable(jar0.existing(), layerDir));

            List<LegacyJar> loading = legacy.stream()
                    .filter(j -> skipReason(j) == null && LibraryBridges.replacing(j, bridges) == null && LibraryBridges.obsoleteReason(j) == null).toList();
            transformer.accessTransformers(dev.modding.legacyconnector.loader.transform.LegacyAccessTransformers.of(loading));
            Quarantine.writeLoaded(gameDir, loading, loaderBuildId());
            for (String line : dev.modding.legacyconnector.loader.transform.SourceCoremodNotes.apply(loading)) LOG.warn("Legacy Connector: {}", line);
            for (LegacyJar jar : legacy) {
                Quarantine.Entry q = Quarantine.matching(QUARANTINED, jar, currentSide);
                if (q == null) continue;
                String text = q.reason().startsWith(Quarantine.CLIENT_ONLY)
                        ? "{0} was left out: it is a client-only mod (" + q.reason().substring(Quarantine.CLIENT_ONLY.length()) + ")."
                        : "{0} was left out because " + Quarantine.leftOutText(q) + ".";
                LOG.warn("Legacy Connector: {}", text.replace("{0}", jar.fileName()));
            }

            Map<String, Path> coremodHooks = new LinkedHashMap<>();
            for (String mc : List.of("1.7.10", "1.12.2")) coremodHooks.put(mc, cacheDir.resolve("coremod-hooks-" + mc + ".txt"));
            var scanNotes = new dev.modding.legacyconnector.loader.transform.CoremodScanNotes(cacheDir);
            LoaderFlags.COREMOD_HOOKS.set(coremodHooks.values().stream().map(Path::toString).collect(java.util.stream.Collectors.joining(java.io.File.pathSeparator)));

            var coremods = new EnumMap<LegacyVersion, dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers>(LegacyVersion.class);
            boolean captureThaumcraftFix = dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixCoreEvidence.eligible(loading);
            Map<Path, Path> proofOwners = new LinkedHashMap<>();
            Set<Path> rebuiltCoremodTargets = new HashSet<>();
            Set<String> otherModTargets = java.util.concurrent.ConcurrentHashMap.newKeySet();
            var coremodsReady = new java.util.concurrent.ConcurrentHashMap<LegacyVersion, dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers>();
            var crossFills = dev.modding.legacyconnector.loader.transform.CrossFillTable.table(name -> runtimeResource(runtimeJar, name));
            transformer.patcher((jar, name, bytes) -> {
                if (!dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.supports(jar.version)) return bytes;
                LegacyVersion api = dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.apiFor(jar.version);
                var ready = coremodsReady.get(api);
                if (ready != null) {
                    byte[] known = ready.remembered(name, bytes);
                    if (known != null) {
                        if (known != bytes && (jar.coreModClass == null || jar.coreModClass.isBlank()) && otherModTargets.add(jar.fileName())) {
                            LOG.info("Legacy Connector: a legacy coremod of this mod set changes classes of {} (first: {}); its added members are part of the translated jar", jar.fileName(), name.replace('/', '.'));
                        }
                        return known;
                    }
                }
                synchronized (coremods) {
                    var transformers = coremods.get(api);
                    if (transformers == null) {
                        if (captureThaumcraftFix && api == LegacyVersion.V1_12_2) {
                            transformers = dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.load(loading, cacheDir, gameDir, side, runtimeJar, api,
                                    null, true, dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixCoreEvidence::captureClass,
                                    (plugin, loader) -> dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixCoreEvidence.captureLate(plugin, loader, present), libraryKeep);
                            transformers.observeOnly(dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixCoreEvidence.select(loading));
                        } else {
                            transformers = dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.load(loading, cacheDir, gameDir, side, runtimeJar, api,
                                    null, false, className -> true, null, libraryKeep);
                        }
                        coremods.put(api, transformers);
                        coremodsReady.put(api, transformers);
                        if (!transformers.isEmpty()) {
                            Set<String> versions = new java.util.TreeSet<>();
                            for (LegacyJar j : loading) {
                                if (j.coreModClass != null && !j.coreModClass.isBlank() && dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.supports(j.version)
                                        && dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.apiFor(j.version) == api) versions.add(j.version.id());
                            }
                            for (String mc : versions) {
                                Path list = coremodHooks.get(mc);
                                if (list == null) continue;
                                Path vanilla = dev.modding.legacyconnector.loader.transform.VanillaJar.find(gameDir, LibraryBridges.readConfig(modsDir), mc);
                                Path forge = vanilla == null ? null : dev.modding.legacyconnector.loader.transform.ForgeJar.find(gameDir, LibraryBridges.readConfig(modsDir), mc);
                                if (vanilla != null) dev.modding.legacyconnector.loader.transform.CoremodHookScan.write(transformers, vanilla,
                                        dev.modding.legacyconnector.loader.transform.ForgeJar.patches(gameDir, forge, mc), list, mc);
                                scanNotes.scanned(mc, dev.modding.legacyconnector.loader.transform.CoremodScanNotes.missing(vanilla, forge, mc));
                            }
                        }
                    }
                    byte[] patched = transformers.apply(jar.path, name, bytes);
                    if (patched != bytes && (jar.coreModClass == null || jar.coreModClass.isBlank()) && otherModTargets.add(jar.fileName())) {
                        LOG.info("Legacy Connector: a legacy coremod of this mod set changes classes of {} (first: {}); its added members are part of the translated jar", jar.fileName(), name.replace('/', '.'));
                    }
                    return patched;
                }
            });
            LegacyModDecl.setFmlIds(fmlIdRenames(loading, legacy, modDirs, loadedModIds));
            if (!LegacyModDecl.fmlIds().isEmpty()) LOG.info("Legacy Connector: mod ids a modern mod also uses; the legacy mods load as {}", LegacyModDecl.fmlIds());
            dev.modding.legacyconnector.loader.meta.ModMetadataGenerator.setLoadedMods(legacy.stream()
                    .filter(j -> skipReason(j) == null && LibraryBridges.replacing(j, bridges) == null && LibraryBridges.obsoleteReason(j) == null)
                    .flatMap(j -> j.mods.stream()).map(LegacyModDecl::fmlId).toList());
            Map<String, String> hostedVersions = new HashMap<>();
            for (LegacyJar j : legacy) {
                if (skipReason(j) != null || LibraryBridges.replacing(j, bridges) != null || LibraryBridges.obsoleteReason(j) != null) continue;
                String v = (j.sourceVersion != null ? j.sourceVersion : j.version).id();
                for (LegacyModDecl d : j.mods) hostedVersions.putIfAbsent(d.modernId(), v);
            }
            dev.modding.legacyconnector.loader.meta.ModMetadataGenerator.setHostedVersions(hostedVersions);
            Map<LegacyJar, String> outcomes = new LinkedHashMap<>();
            Map<LegacyJar, java.util.concurrent.CompletableFuture<dev.modding.legacyconnector.loader.audit.AuditSidecar.Loaded>> audits =
                    new LinkedHashMap<>();
            List<Path> translated = new ArrayList<>();
            Map<Path, Path> overlayOriginals = new HashMap<>();
            Set<Path> ownerKeeping = new HashSet<>();
            Set<Path> keep = new HashSet<>(libraryKeep);
            if (runtimeJar != null) keep.add(runtimeJar);
            keep.addAll(coremodHooks.values());
            keep.add(cacheDir.resolve(dev.modding.legacyconnector.loader.transform.CoremodScanNotes.FILE));
            for (Path list : coremodHooks.values()) keep.add(list.resolveSibling(list.getFileName().toString().replace("coremod-hooks-", "coremod-structure-")));
            for (Path list : coremodHooks.values()) keep.add(list.resolveSibling(list.getFileName().toString().replace("coremod-hooks-", "coremod-swaps-")));
            for (LegacyVersion api : List.of(LegacyVersion.V1_7_10, LegacyVersion.V1_12_2)) {
                keep.add(cacheDir.resolve(dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.apiJarName(api)));
            }

            TranslationPool.heartbeat();
            var crossVersion = crossVersionPackages(loading, legacy, modDirs);
            TranslationPool.heartbeat();
            if (!crossVersion.modernClashes().isEmpty()) {
                Set<String> pkgs = crossVersion.modernClashes();
                LOG.info("Legacy Connector: {} packages that legacy jars share with modern mods are relocated in the legacy jars: {}",
                        pkgs.size(), pkgs.size() > 12 ? new ArrayList<>(pkgs).subList(0, 12) + " ..." : pkgs);
            }
            if (!crossVersion.isEmpty()) {
                transformer.crossVersion(crossVersion);
                for (LegacyVersion v : LegacyVersion.values()) {
                    Set<String> pkgs = crossVersion.relocated(v);
                    if (!pkgs.isEmpty()) LOG.info("Legacy Connector: {} packages that {} jars share with another legacy version are relocated in its jars: {}",
                            pkgs.size(), v.id(), pkgs.size() > 12 ? new ArrayList<>(pkgs).subList(0, 12) + " ..." : pkgs);
                }
            }
            Map<LegacyVersion, Set<String>> bundledElsewhere = classesOfOtherVersions(legacy);
            transformer.bundledByOtherVersions(bundledElsewhere);
            TranslationPool.heartbeat();

            boolean bridgeVersions = !"false".equalsIgnoreCase(LoaderFlags.CROSS_VERSION.get());
            var fit = bridgeVersions
                    ? dev.modding.legacyconnector.loader.transform.CrossVersionFit.compute(
                            legacy.stream().filter(j -> j.version != null && skipReason(j) == null).toList(), cacheDir, crossFills)
                    : dev.modding.legacyconnector.loader.transform.CrossVersionFit.Result.NONE;
            TranslationPool.heartbeat();
            LoaderFlags.CROSS_VERSION_MODS.set(String.join(",", fit.fit()));
            if (!fit.fit().isEmpty()) LOG.info("Legacy Connector: mods of other legacy versions that count as loaded (their API links): {}", fit.fit());
            for (String note : fit.notes()) LOG.info("Legacy Connector: {}", note);
            transformer.crossVersionFit(fit);

            if (!"false".equalsIgnoreCase(LoaderFlags.NATIVE_CROSS_CALLS.get())) {
                try {
                    dev.modding.legacyconnector.loader.transform.NativeCrossCalls.prepare(
                            loading.stream().filter(j -> j.version != null).toList(),
                            nativeJars(modsDir), index, transformer.foreignDescriptors(), cacheDir);
                    LoaderFlags.NATIVE_CALLED.set(String.join(",", dev.modding.legacyconnector.loader.transform.NativeCrossCalls.calledMods()));
                } catch (RuntimeException e) {
                    LOG.warn("Legacy Connector: could not look for native mods calling hosted legacy classes: {}", e.toString());
                }
            }
            TranslationPool.heartbeat();
            var modernLibs = modernRequiredLibraries(loading, legacy, modDirs);
            transformer.modernLibraries(modernLibs);
            MixinOnlyJars.adopt(legacy, modDirs);
            Map<LegacyVersion, byte[]> modSet = modSetDigests(legacy, bridges, crossVersion, bundledElsewhere, modernLibs, fit.fingerprint());

            Map<Path, Boolean> overlayChecked = new java.util.concurrent.ConcurrentHashMap<>();
            java.util.function.BiPredicate<LegacyJar, Path> cachedOk = (jar0, out0) -> {
                if (!Files.exists(out0) || !Files.exists(out0.resolveSibling(out0.getFileName() + ".synth.txt"))) return false;
                return overlayChecked.computeIfAbsent(out0, o -> overlayUsable(o, jar0.existing(), classOnly));
            };
            Map<LegacyVersion, Map<String, ClassInfo>> peers = new EnumMap<>(LegacyVersion.class);
            Map<LegacyVersion, SynthDemand> demand = new EnumMap<>(LegacyVersion.class);

            Set<LegacyApiDonors.Donor> earlyDonors = new HashSet<>();
            Map<String, Path> donatedLibs = new HashMap<>();
            for (LegacyApiDonors.Donor d : donors) {
                LegacyJar src = d.source();
                if (src == null || src.version == LegacyVersion.V1_12_2) continue;
                try {
                    Path out = cacheDir.resolve("donor-" + cacheName(src, modSet.getOrDefault(src.version, new byte[0])));
                    Path demandFile = out.resolveSibling(out.getFileName() + ".synth.txt");
                    if (!Files.exists(out) || !Files.exists(demandFile)) {
                        Map<String, ClassInfo> srcPeers = peers.computeIfAbsent(src.version, v -> scanPeers(transformer, legacy, v, bridges));
                        long start = System.nanoTime();
                        LegacyJarTransformer.Result result = transformer.transform(src, out, srcPeers);
                        result.demand.write(demandFile);
                        LOG.info("Legacy Connector: translated {} for {} ({} classes) in {} ms", src.fileName(), d.provider().getFileName(), result.classes,
                                (System.nanoTime() - start) / 1_000_000);
                    }
                    demand.computeIfAbsent(src.version, v -> new SynthDemand()).merge(SynthDemand.read(demandFile));
                    keep.add(out);
                    keep.add(demandFile);
                    Path lib = LegacyApiDonors.library(d, out, cacheDir);
                    keep.add(lib);
                    addDiscovered(lib, discovered, submittedPaths);
                    Path merged = LegacyApiDonors.merge(d, out, cacheDir);
                    keep.add(merged);
                    donatedLibs.put(d.legacyId().toLowerCase(Locale.ROOT), merged);
                    earlyDonors.add(d);
                } catch (IOException | RuntimeException e) {
                    String text = "{0} could not take its classes from your copy of the legacy mod: " + e;
                    LOG.error("Legacy Connector: {}", text.replace("{0}", d.provider().getFileName().toString()), e);
                }
            }
            if (!donatedLibs.isEmpty()) {
                for (var e : donatedLibs.entrySet()) modernLibs = modernLibs.withJar(e.getKey(), e.getValue());
                transformer.modernLibraries(modernLibs);
                modSet = modSetDigests(legacy, bridges, crossVersion, bundledElsewhere, modernLibs, fit.fingerprint());
            }
            List<RiskyMods.Entry> risky = new ArrayList<>();
            int uncached = 0;
            Map<LegacyJar, Path> proofScratch = new java.util.IdentityHashMap<>();
            Path proofTarget = captureThaumcraftFix
                    ? dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixCoreEvidence.targetPath(loading) : null;
            Path proofStore = coremodEvidence.resolveSibling("coremod-proof");
            String proofDigest = captureThaumcraftFix && modSet.get(LegacyVersion.V1_12_2) != null
                    ? HexFormat.of().formatHex(modSet.get(LegacyVersion.V1_12_2)) : null;
            Path reusedProofOwner = proofDigest == null ? null : reusableProof(proofStore, proofDigest, coremodEvidence, coremodRequests);
            if (reusedProofOwner != null) proofTarget = null;
            SharedCache shared = SharedCache.configured();
            // Each jar's cached translation, named once: coremod plugins run during translation and may change what the name is made of (#717)
            Map<LegacyJar, Path> outputs = new java.util.IdentityHashMap<>();
            // sets translated while an original jar for the coremod scan was missing: when it is there now, all their jars are translated again, as what the
            // scan finds is in each of them
            Set<String> withCoremods = new HashSet<>();
            for (LegacyJar j : loading) if (j.coreModClass != null && !j.coreModClass.isBlank()) withCoremods.add(j.version.id());
            Set<String> scanAgain = scanNotes.retry(withCoremods, dev.modding.legacyconnector.loader.transform.CoremodScanNotes.missingNow(gameDir, LibraryBridges.readConfig(modsDir)));
            if (!scanAgain.isEmpty()) {
                LOG.info("Legacy Connector: the original jars legacy coremods are shown are there now; the {} mods are translated again to add their hooks", scanAgain);
                for (LegacyJar jar : legacy) {
                    if (!scanAgain.contains(jar.version.id()) || skipReason(jar) != null || LibraryBridges.replacing(jar, bridges) != null || LibraryBridges.obsoleteReason(jar) != null) continue;
                    Path cached = outputOf(outputs, cacheDir, jar, modSet);
                    try {
                        Files.deleteIfExists(cached.resolveSibling(cached.getFileName() + ".synth.txt"));
                        Files.deleteIfExists(cached);
                    } catch (IOException e) {
                        LOG.warn("Legacy Connector: the old translation of {} could not be removed: {}", jar.fileName(), e.toString());
                    }
                }
            }
            for (LegacyJar jar : legacy) {
                if (skipReason(jar) != null || LibraryBridges.replacing(jar, bridges) != null || LibraryBridges.obsoleteReason(jar) != null) continue;
                Path cached = outputOf(outputs, cacheDir, jar, modSet);
                if (shared != null && !cachedOk.test(jar, cached)) {
                    String key = sharedKey(jar, modSet.get(jar.version));
                    Map<String, Path> coremodParts = sharedCoremodParts(jar, coremodHooks, cached);
                    // the lists a coremod's translation writes for the run time (CoremodSites, class swaps, added members) come with its entry; an entry
                    // published before they did lacks them, and the jar is translated here instead, which writes them
                    if (coremodParts.isEmpty() || shared.hasPart(key, COREMOD_MARKER)) {
                        Map<String, Path> parts = sharedParts(cached);
                        parts.putAll(coremodParts);
                        if (shared.fetch(key, parts)) LOG.info("Legacy Connector: {} taken from the shared cache ({})", jar.fileName(), key.substring(key.length() - 12));
                    }
                }
                if (proofTarget != null && proofTarget.equals(jar.path) && Files.exists(cached)
                        && Files.exists(cached.resolveSibling(cached.getFileName() + ".synth.txt"))) {
                    try {
                        Path fresh = dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixProofScratch.create(gameDir, cached);
                        retainCachedTranslation(cached, keep);
                        proofScratch.put(jar, fresh);
                        LOG.info("Legacy Connector: rechecking legacy coremod patches in an isolated translation for this launch");
                    } catch (IOException e) {
                        LOG.warn("Cannot recheck cached coremod target; native mixin admission will fail closed", e);
                    }
                }
                Path selected = proofScratch.getOrDefault(jar, cached);
                if (!cachedOk.test(jar, selected)) uncached++;
            }
            translatedThisLaunch = uncached > 0;
            TranslationProgress progress = new TranslationProgress(uncached);
            TranslationPool pool = new TranslationPool(transformer, TranslationPool.defaultThreads(uncached));
            if (uncached > 1) {
                progress.step("reading all legacy jars");
                List<LegacyJar> bySize = new ArrayList<>(legacy);
                bySize.sort(Comparator.comparingLong((LegacyJar j) -> {
                    try {
                        return Files.size(j.path);
                    } catch (IOException | RuntimeException e) {
                        return 0L;
                    }
                }).reversed());
                for (LegacyJar jar : bySize) {
                    if (skipReason(jar) != null || LibraryBridges.replacing(jar, bridges) != null || LibraryBridges.obsoleteReason(jar) == null) {
                        if (skipReason(jar) != null || LibraryBridges.replacing(jar, bridges) != null || LibraryBridges.obsoleteReason(jar) != null) continue;
                    }
                    Path out = proofScratch.getOrDefault(jar, cacheDir.resolve(cacheName(jar, modSet.get(jar.version))));
                    if (cachedOk.test(jar, out)) continue;
                    Map<String, ClassInfo> jarPeers = peers.computeIfAbsent(jar.version, v -> scanPeers(transformer, legacy, v, bridges));
                    pool.submit(jar, out, jarPeers, null);
                }
            }
            for (LegacyJar jar : legacy) {
                locatedPaths.add(jar.path.toAbsolutePath().normalize());
                LibraryBridges.Bridge replacedBy = LibraryBridges.replacing(jar, bridges);
                String obsolete = LibraryBridges.obsoleteReason(jar);
                String skip = replacedBy != null ? "replaced by " + (replacedBy.modernModId() == null ? "Forge" : replacedBy.modernModId()) + " (legacy " + replacedBy.legacyModId()
                        + " API bridged)" : obsolete != null ? "not loaded: " + obsolete : skipReason(jar);
                if (skip != null) {
                    outcomes.put(jar, skip);
                    if (replacedBy == null && obsolete == null) LOG.warn("Legacy Connector skipped {}: {}", jar.fileName(), skip);
                    // both builds of a library or mod installed: which one runs
                    else if (replacedBy != null && "native1201".equals(replacedBy.configKey()))
                        LOG.info("Legacy Connector: {} is left out, the installed NeoForge 1.21.1 build of {} runs instead", jar.fileName(), replacedBy.modernModId());
                    else LOG.info("Legacy Connector: {} is left out: {}", jar.fileName(), skip);
                    continue;
                }
                boolean translating = false;
                for (;;) {
                    try {
                        Path out = proofScratch.getOrDefault(jar, cacheDir.resolve(cacheName(jar, modSet.get(jar.version))));
                        Path linkReport = out.resolveSibling(out.getFileName() + ".links.txt");
                        Path demandFile = out.resolveSibling(out.getFileName() + ".synth.txt");
                        Path riskFile = out.resolveSibling(out.getFileName() + ".risk.txt");
                        if (!cachedOk.test(jar, out)) {
                            translating = true;
                            if (!peers.containsKey(jar.version)) progress.step("reading all legacy jars");
                            Map<String, ClassInfo> jarPeers = peers.computeIfAbsent(jar.version, v -> scanPeers(transformer, legacy, v, bridges));
                            progress.starting(jar.fileName());
                            long start = System.nanoTime();
                            LegacyJarTransformer.Result result = pool.take(jar, out, jarPeers, null);
                            overlayChecked.remove(out);
                            result.demand.write(demandFile);
                            rebuiltCoremodTargets.add(jar.path);
                            LOG.info("Legacy Connector: translated {} ({} classes, {} JDK fixes, {} virtual fields, {} synthesized API classes) in {} ms",
                                    jar.fileName(), result.classes, result.compatRedirects, result.virtualFieldRedirects,
                                    result.links.synthesizedClasses.size(), (System.nanoTime() - start) / 1_000_000);
                            StringBuilder text = new StringBuilder();
                            for (String n : result.notes) text.append("  note: ").append(n).append('\n');
                            text.append("  ").append(result.links.errorCount()).append(" unresolved link(s)")
                                    .append(result.links.errorCount() == 0 ? " - every legacy API reference links\n" : ":\n");
                            text.append(result.links.render());
                            Files.writeString(linkReport, text);
                            try {
                                RiskyMods.write(riskFile, RiskyMods.summarize(result.links));
                            } catch (IOException | RuntimeException e) {
                                LOG.debug("Legacy Connector: could not write the risk summary of {}", jar.fileName(), e);
                            }
                            if (result.links.errorCount() > 0) {
                                LOG.warn("Legacy Connector: {} has {} reference(s) that cannot be linked; see logs/legacyconnector-report.txt",
                                        jar.fileName(), result.links.errorCount());
                            }
                            if (!result.links.otherVersionClasses.isEmpty()) {
                                LOG.warn("Legacy Connector: {} ({}) uses {} that only jars of another legacy version hold: its {} dependency is not installed, and "
                                        + "the other version's copy has a different API (calls into it fail). Install that dependency for {} too; see "
                                        + "logs/legacyconnector-report.txt", jar.fileName(), jar.version.id(), result.links.otherVersionPackages(), jar.version.id(),
                                        jar.version.id());
                            }
                        }
                        demand.computeIfAbsent(jar.version, v -> new SynthDemand()).merge(SynthDemand.read(demandFile));
                        if (shared != null && !proofScratch.containsKey(jar) && Files.exists(out) && Files.exists(demandFile)) {
                            String key = sharedKey(jar, modSet.get(jar.version));
                            String name = jar.fileName(), shortKey = key.substring(key.length() - 12);
                            shared.publishLater(key, sharedParts(out), () -> LOG.info("Legacy Connector: {} published to the shared cache ({})", name, shortKey));
                        }
                        keep.add(out);
                        keep.add(linkReport);
                        keep.add(demandFile);
                        keep.add(riskFile);
                        if (!"false".equalsIgnoreCase(LoaderFlags.AUDIT.get())) {
                            Path auditFile = out.resolveSibling(out.getFileName() + ".audit.json");
                            keep.add(auditFile);
                            Path auditOf = out;
                            LegacyJar auditJar = jar;
                            audits.put(jar, java.util.concurrent.CompletableFuture.supplyAsync(
                                    () -> dev.modding.legacyconnector.loader.audit.AuditSidecar.ensure(auditOf, auditFile, auditJar, index, liveness), AUDIT_POOL));
                        }
                        RiskyMods.Summary risk = RiskyMods.read(riskFile);
                        if (risk != null) risky.add(RiskyMods.entry(jar, risk));
                        if (risk != null) {
                            for (String lib : risk.libs()) {
                                String id = lib.substring(0, lib.indexOf(':'));
                                String ownerName = jar.mods.isEmpty() ? jar.fileName() : jar.mods.get(0).name != null && !jar.mods.get(0).name.isBlank() ? jar.mods.get(0).name : jar.mods.get(0).legacyId;
                                String message = ownerName
                                        + " requires " + id + " (required dependency): only a modern mod with that id is installed and it lacks " + lib.substring(lib.indexOf(':') + 1)
                                        + " class(es) of the legacy API this mod was built for; install the legacy " + id + " jar for Minecraft " + jar.version.id() + " in mods/" + jar.version.id() + "/";
                                LOG.error("Legacy Connector: {}", message);
                                MISSING_DEPENDENCIES.computeIfAbsent(jar, k -> new ArrayList<>()).add(message);
                                String lines = LoaderFlags.MISSING_DEPENDENCIES.get("");
                                LoaderFlags.MISSING_DEPENDENCIES.set(lines + (jar.mods.isEmpty() ? "" : jar.mods.get(0).legacyId) + "\t" + message + "\n");
                            }
                        }
                        outcomes.put(jar, sideBySideNotes.getOrDefault(jar, "") + (Files.exists(linkReport) ? Files.readString(linkReport) : "  (cached, no link report)\n"));
                        translated.add(out);
                        if (classOnly && OverlayJars.isOverlay(out)) overlayOriginals.put(out, jar.existing());
                        if (captureThaumcraftFix) proofOwners.put(jar.path, out);
                        if (jar.version != null && jar.version.flatNames()) ownerKeeping.add(out);
                        break;
                    } catch (Exception e) {
                        Path cached = cacheDir.resolve(cacheName(jar, modSet.get(jar.version)));
                        if (dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixProofScratch.canUseCached(proofScratch.get(jar), cached, jar.path, rebuiltCoremodTargets)) {
                            proofScratch.remove(jar);
                            LOG.warn("Coremod proof translation failed; keeping the existing cached mod and disabling its current-launch proof", e);
                            continue;
                        }
                        LOG.error("Legacy Connector: failed to translate {}", jar.fileName(), e);
                        outcomes.put(jar, "translation failed: " + e);
                        break;
                    }
                }
                if (translating) progress.finished();
            }
            progress.close();
            pool.close();
            for (var e : audits.entrySet()) {
                var audit = e.getValue().join();
                if (audit == null) continue;
                outcomes.computeIfPresent(e.getKey(), (jar, text) -> text + audit.text());
                AUDIT_SIDECARS.put(e.getKey(), audit.whole());
            }
            for (var e : coremods.entrySet()) {
                String timing = e.getValue().timingSummary(5);
                if (!timing.isEmpty()) LOG.info("Legacy Connector: legacy coremod transformers ({} API) this launch: {}", e.getKey().id(), timing);
                e.getValue().releaseResults();
            }
            dev.modding.legacyconnector.loader.transform.CoremodAdditionMixins.clear();
            boolean mayDownload = dev.modding.legacyconnector.loader.transform.CoremodScanNotes.mayDownload(LibraryBridges.readConfig(modsDir));
            for (String mc : scanNotes.versions()) {
                if (!mayDownload) { // the player's choice: no screen
                    LOG.info("Legacy Connector: changes legacy mods make to Minecraft {} itself are missing or incomplete, as coremods.downloadVanilla is off and its "
                            + "original jars are not in .legacyconnector/vanilla", mc);
                    continue;
                }
                String text = "Some legacy mods for Minecraft {0} change the game itself. Those changes are missing or incomplete, because the original files of "
                        + "Minecraft {0} or its Forge could not be downloaded. Connect to the internet and start the game again.";
                LOG.warn("Legacy Connector: {} (or put the jars in .legacyconnector/vanilla)", text.replace("{0}", mc));
            }
            if (shared != null) {
                LOG.info("Legacy Connector: {}", shared.summary());
                shared.pruneLater();
            }

            for (LegacyApiDonors.Donor d : donors) {
                LegacyJar src = d.source();
                if (src == null || earlyDonors.contains(d)) continue;
                try {
                    Path out = cacheDir.resolve("donor-" + cacheName(src, modSet.getOrDefault(src.version, new byte[0])));
                    Path demandFile = out.resolveSibling(out.getFileName() + ".synth.txt");
                    if (!Files.exists(out) || !Files.exists(demandFile)) {
                        Map<String, ClassInfo> srcPeers = peers.computeIfAbsent(src.version, v -> scanPeers(transformer, legacy, v, bridges));
                        long start = System.nanoTime();
                        LegacyJarTransformer.Result result = transformer.transform(src, out, srcPeers);
                        result.demand.write(demandFile);
                        LOG.info("Legacy Connector: translated {} for {} ({} classes) in {} ms", src.fileName(), d.provider().getFileName(), result.classes,
                                (System.nanoTime() - start) / 1_000_000);
                    }
                    demand.computeIfAbsent(src.version, v -> new SynthDemand()).merge(SynthDemand.read(demandFile));
                    keep.add(out);
                    keep.add(demandFile);
                    Path lib = LegacyApiDonors.library(d, out, cacheDir);
                    keep.add(lib);
                    addDiscovered(lib, discovered, submittedPaths);
                } catch (IOException | RuntimeException e) {
                    String text = "{0} could not take its classes from " + src.fileName() + " (" + e + "); it loads without them";
                    LOG.error("Legacy Connector: {}", text.replace("{0}", d.provider().getFileName().toString()), e);
                }
            }

            for (var e : demand.entrySet()) {
                if (e.getValue().isEmpty()) continue;
                TranslationPool.heartbeat();
                Path synthJar = buildSynthJar(cacheDir, e.getKey(), index, e.getValue());
                keep.add(synthJar);
                addDiscovered(synthJar, discovered, submittedPaths);
            }
            for (Path standIn : StandIns.select(cacheDir, legacy, nativeModArchives)) {
                keep.add(standIn);
                addDiscovered(standIn, discovered, submittedPaths);
            }

            if (runtimeJar != null) addDiscovered(runtimeJar, discovered, submittedPaths);
            List<Path> splitInputs = new ArrayList<>(translated);
            splitInputs.addAll(libraries.extended());
            TranslationPool.heartbeat();
            SplitPackageResolver.Outcome split = SplitPackageResolver.resolve(splitInputs, cacheDir, ownerKeeping, Set.copyOf(proofScratch.values()));
            TranslationPool.heartbeat();
            if (captureThaumcraftFix && reusedProofOwner != null && coremods.get(LegacyVersion.V1_12_2) == null) {
                dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixCoreEvidence.bindNotification(reusedProofOwner);
                LoaderFlags.COREMOD_TRANSFORM_EVIDENCE.set(coremodEvidence.toAbsolutePath().normalize().toString());
                LoaderFlags.COREMOD_MIXIN_REQUESTS.set(coremodRequests.toAbsolutePath().normalize().toString());
                LOG.info("Legacy Connector: reusing the coremod proof of the last launch of this mod set");
            } else if (captureThaumcraftFix) {
                try {
                    var staged = coremods.get(LegacyVersion.V1_12_2);
                    if (staged != null) {
                        var finalOwners = dev.modding.legacyconnector.loader.transform.CoremodEvidenceFile.remapOwners(proofOwners, splitInputs, split.jars());
                        if (dev.modding.legacyconnector.loader.transform.CoremodEvidenceFile.write(coremodEvidence, staged.transformEvidence(), finalOwners, rebuiltCoremodTargets)
                                && dev.modding.legacyconnector.loader.transform.CoremodEvidenceFile.writeRequests(coremodRequests, staged.mixinRequests(), finalOwners)) {
                            var requestOwners = staged.mixinRequests().stream().map(r -> r.owner()).distinct().toList();
                            if (requestOwners.size() != 1 || finalOwners.get(requestOwners.get(0)) == null)
                                throw new IOException("ambiguous original coremod request owner");
                            dev.modding.legacyconnector.loader.transform.compat.ThaumcraftFixCoreEvidence.bindNotification(finalOwners.get(requestOwners.get(0)));
                            LoaderFlags.COREMOD_TRANSFORM_EVIDENCE.set(coremodEvidence.toAbsolutePath().normalize().toString());
                            LoaderFlags.COREMOD_MIXIN_REQUESTS.set(coremodRequests.toAbsolutePath().normalize().toString());
                            if (proofDigest != null) storeProof(proofStore, proofDigest, coremodEvidence, coremodRequests, finalOwners.get(requestOwners.get(0)));
                        }
                    }
                } catch (IOException | RuntimeException e) {
                    LOG.warn("Could not publish current-launch coremod proof; native mixin admission must fail closed", e);
                }
            }
            submitSplitPackages(split, splitInputs, overlayOriginals, discovered, submittedPaths, keep);
            writeReport(gameDir, outcomes, split);
            saveRuntimeReads(cacheDir, legacy, modSet, keep);
            warnRiskyMods(gameDir, modsDir, risky);
            pruneCache(cacheDir, keep);
        } catch (IOException e) {
            LOG.error("Legacy Connector: legacy mod discovery failed", e);
        } finally {
            releaseLoaderData(modsDir);
        }
        return discovered;
    }

    private static void warnRiskyMods(Path gameDir, Path modsDir, List<RiskyMods.Entry> risky) {
        try {
            if (risky.isEmpty()) return;
            if ("false".equalsIgnoreCase(LibraryBridges.readConfig(modsDir).getProperty("warnings.riskyMods", "true").trim())) return;
            Path state = gameDir.resolve(".legacyconnector");
            String hash = RiskyMods.hash(risky);
            if (RiskyMods.acknowledged(state, hash)) {
                LOG.info("Legacy Connector: {} risky mod(s) already acknowledged (warning not shown again until the set changes)", risky.size());
                return;
            }
            String text = RiskyMods.message(risky);
            if (text == null) return;
            LOG.warn("Legacy Connector: {}", text.replace('\n', ' '));
            Files.createDirectories(state);
            Files.writeString(state.resolve(RiskyMods.NOTICE_FILE), text, StandardCharsets.UTF_8);
            RiskyMods.acknowledge(state, hash);
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: risky mods summary failed", e);
        }
    }

    private static void warnOptionalMods(List<LegacyJar> jars, Set<String> modern, Path modsDir) {
        if ("false".equalsIgnoreCase(LibraryBridges.readConfig(modsDir).getProperty("warnings.optionalMods", "true").trim())) return;
        Set<OptionalModNeeds.Need> missing = java.util.EnumSet.noneOf(OptionalModNeeds.Need.class);
        if (!modern.contains("pehkui")) missing.add(OptionalModNeeds.Need.PEHKUI);
        boolean baubles = jars.stream().anyMatch(j -> j.mods.stream().anyMatch(m -> m.legacyId.equalsIgnoreCase("Baubles")));
        if (!modern.contains("curios") && !baubles) missing.add(OptionalModNeeds.Need.CURIOS);
        Map<OptionalModNeeds.Need, List<String>> affected = new EnumMap<>(OptionalModNeeds.Need.class);
        for (LegacyJar jar : jars) {
            if (jar.mods.isEmpty()) continue;
            Set<OptionalModNeeds.Need> wanted = java.util.EnumSet.noneOf(OptionalModNeeds.Need.class);
            wanted.addAll(missing);
            if (jar.version != LegacyVersion.V1_7_10) wanted.remove(OptionalModNeeds.Need.PEHKUI);
            LegacyModDecl mod = jar.mods.get(0);
            String name = mod.name != null && !mod.name.isBlank() ? mod.name : mod.legacyId;
            for (OptionalModNeeds.Need need : OptionalModNeeds.scan(jar.path, wanted)) {
                affected.computeIfAbsent(need, k -> new ArrayList<>()).add(name);
            }
        }
        affected.forEach((need, names) -> {
            String list = String.join(", ", names);
            LOG.warn("Legacy Connector: {}", need.message().replace("{0}", list));
        });
    }

    private static final Map<Path, List<String>> LEGACY_CLASS_ENTRIES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<Path, Set<String>> MODERN_TOML_IDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<String> legacyClassEntries(Path jarPath) {
        return LEGACY_CLASS_ENTRIES.computeIfAbsent(jarPath.toAbsolutePath().normalize(), p -> {
            List<String> names = new ArrayList<>();
            try (ZipFile zip = new ZipFile(p.toFile())) {
                var en = zip.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (n.endsWith(".class") && !n.startsWith("META-INF/") && n.indexOf('/') > 0) {
                        names.add(n.substring(0, n.length() - ".class".length()));
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: could not list {}", p.getFileName(), e);
            }
            return List.copyOf(names);
        });
    }

    private static Set<String> modernTomlIds(Path jarPath) {
        return MODERN_TOML_IDS.computeIfAbsent(jarPath.toAbsolutePath().normalize(), p -> {
            try (ZipFile zip = new ZipFile(p.toFile())) {
                var e = zip.getEntry("META-INF/mods.toml");
                if (e == null) e = zip.getEntry("META-INF/neoforge.mods.toml");
                if (e == null) return Set.of();
                try (InputStream in = zip.getInputStream(e)) {
                    String toml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    return Set.copyOf(ModsToml.allModIds(toml));
                }
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: could not read the mod ids of {}", p, e);
                return Set.of();
            }
        });
    }

    private static void releaseLoaderData(Path modsDir) {
        try {
            LEGACY_CLASS_ENTRIES.clear();
            MODERN_TOML_IDS.clear();
            PREFETCHED.clear();
            if ("false".equalsIgnoreCase(LibraryBridges.readConfig(modsDir).getProperty("perf.releaseLoaderData", "true").trim())) return;
            dev.modding.legacyconnector.loader.synth.SynthCaches.release();
            dev.modding.legacyconnector.loader.mapping.McpMappings.releaseCaches();
            dev.modding.legacyconnector.loader.transform.Hierarchy.releaseCaches();
            HASHED.clear();
        } catch (RuntimeException | LinkageError e) {
            LOG.debug("Legacy Connector: could not release the loader's tables", e);
        }
    }

    static Map<String, ClassInfo> scanPeers(LegacyJarTransformer transformer, List<LegacyJar> legacy, LegacyVersion version, List<LibraryBridges.Bridge> bridges) {
        dev.modding.legacyconnector.loader.transform.PeerClasses out = new dev.modding.legacyconnector.loader.transform.PeerClasses();
        List<LegacyJar> providers = new ArrayList<>();
        for (LegacyJar jar : legacy) {
            if (jar.version != version || skipReason(jar) != null || LibraryBridges.replacing(jar, bridges) != null
                    || LibraryBridges.obsoleteReason(jar) != null) continue;
            providers.add(jar);
        }
        TranslationPool.heartbeat();
        Set<String> owned = java.util.concurrent.ConcurrentHashMap.newKeySet();
        providers.parallelStream().forEach(jar -> {
            try {
                owned.addAll(transformer.originalClassNames(jar));
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: could not read peer class names in {}", jar.fileName(), e);
            }
        });
        TranslationPool.heartbeat();
        Set<String> ownedView = java.util.Collections.unmodifiableSet(owned);
        List<List<ClassInfo>> scanned = providers.parallelStream().map(jar -> {
            try {
                return transformer.scan(jar, ownedView);
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: could not scan {}", jar.fileName(), e);
                return null;
            }
        }).toList();
        TranslationPool.heartbeat();
        for (List<ClassInfo> s : scanned) {
            if (s != null) out.add(s);
        }
        return out.classes();
    }

    private static boolean isModArchive(Path f) {
        String name = f.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".jar") || name.endsWith(".zip");
    }

    private static Map<String, String> fmlIdRenames(List<LegacyJar> loading, List<LegacyJar> allLegacy, List<Path> dirs, Set<String> loadedModIds) {
        Set<String> legacyIds = new HashSet<>();
        for (LegacyJar j : loading) for (LegacyModDecl m : j.mods) legacyIds.add(m.modernId());
        if (legacyIds.isEmpty()) return Map.of();
        Set<Path> legacyPaths = new HashSet<>();
        for (LegacyJar j : allLegacy) {
            legacyPaths.add(j.path.toAbsolutePath().normalize());
            legacyPaths.add(j.existing().toAbsolutePath().normalize());
        }
        Set<String> mentioned = new HashSet<>(loadedModIds);
        mentioned.remove(dev.modding.legacyconnector.loader.meta.ModMetadataGenerator.RUNTIME_MOD_ID);
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.list(dir)) {
                for (Path p : files.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).toList()) {
                    TranslationPool.heartbeat();
                    if (p.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("legacyconnector") || legacyPaths.contains(p.toAbsolutePath().normalize())) continue;
                    Set<String> ids = modernTomlIds(p);
                    if (ids.isEmpty() || ids.contains(dev.modding.legacyconnector.loader.meta.ModMetadataGenerator.RUNTIME_MOD_ID)) continue;
                    mentioned.addAll(ids);
                }
            } catch (IOException e) {
                LOG.debug("Legacy Connector: could not list {}", dir, e);
            }
        }
        Map<String, String> out = new java.util.TreeMap<>();
        for (String id : legacyIds) {
            if (!mentioned.contains(id)) continue;
            String fml = id + "_legacy";
            for (int n = 2; legacyIds.contains(fml) || mentioned.contains(fml); n++) fml = id + "_legacy" + n;
            out.put(id, fml);
        }
        return out;
    }

    private static dev.modding.legacyconnector.loader.transform.ModernLibraries modernRequiredLibraries(List<LegacyJar> loading, List<LegacyJar> allLegacy, List<Path> dirs) {
        Set<String> required = new HashSet<>();
        for (LegacyJar j : loading) {
            for (LegacyModDecl m : j.mods) {
                for (LegacyDependencies.Dep d : LegacyDependencies.parse(m.dependencies)) {
                    if (d.required()) required.add(LibraryBridges.alias(d.id()).toLowerCase(Locale.ROOT));
                }
            }
        }
        required.removeAll(Set.of("forge", "fml", "minecraft", "minecraftforge", "mcp", "*"));
        if (required.isEmpty()) return dev.modding.legacyconnector.loader.transform.ModernLibraries.NONE;
        Set<Path> legacyPaths = new HashSet<>();
        for (LegacyJar j : allLegacy) {
            legacyPaths.add(j.path.toAbsolutePath().normalize());
            legacyPaths.add(j.existing().toAbsolutePath().normalize());
        }
        Map<String, dev.modding.legacyconnector.loader.transform.ModernLibraries.Lib> out = new HashMap<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.list(dir)) {
                for (Path p : files.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).sorted().toList()) {
                    TranslationPool.heartbeat();
                    if (p.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("legacyconnector") || legacyPaths.contains(p.toAbsolutePath().normalize())) continue;
                    Set<String> declared = modernTomlIds(p);
                    if (declared.isEmpty()) continue;
                    Set<String> ids = new HashSet<>();
                    for (String id : declared) if (required.contains(id.toLowerCase(Locale.ROOT))) ids.add(id.toLowerCase(Locale.ROOT));
                    if (ids.isEmpty()) continue;
                    try (ZipFile zip = new ZipFile(p.toFile())) {
                        Set<String> packages = new HashSet<>();
                        var en = zip.entries();
                        while (en.hasMoreElements()) {
                            String n = en.nextElement().getName();
                            if (!n.endsWith(".class") || n.startsWith("META-INF/") || n.lastIndexOf('/') <= 0) continue;
                            packages.add(n.substring(0, n.lastIndexOf('/')));
                        }
                        for (String id : ids) out.putIfAbsent(id, new dev.modding.legacyconnector.loader.transform.ModernLibraries.Lib(id, p, packages));
                    } catch (IOException | RuntimeException e) {
                        LOG.debug("Legacy Connector: could not read the mod ids of {}", p, e);
                    }
                }
            } catch (IOException e) {
                LOG.debug("Legacy Connector: could not list {}", dir, e);
            }
        }
        return new dev.modding.legacyconnector.loader.transform.ModernLibraries(out);
    }

    private static dev.modding.legacyconnector.loader.transform.CrossVersionPackages crossVersionPackages(List<LegacyJar> jars, List<LegacyJar> allLegacy, List<Path> modernDirs) {
        var out = new dev.modding.legacyconnector.loader.transform.CrossVersionPackages();
        Set<Path> legacyPaths = new HashSet<>();
        for (LegacyJar j : allLegacy) {
            legacyPaths.add(j.path.toAbsolutePath().normalize());
            legacyPaths.add(j.existing().toAbsolutePath().normalize());
        }
        for (LegacyJar jar : jars) {
            TranslationPool.heartbeat();
            for (String name : legacyClassEntries(jar.existing())) {
                if (LegacyVersion.isRelocatedRoot(name)) continue;
                if (dev.modding.legacyconnector.loader.transform.LegacyJarTransformer.isProvidedLibrary(name)) continue;
                out.add(jar.version, name);
            }
        }
        Set<String> modern = new HashSet<>();
        for (String pkg : BundledLibraries.scanProviders(modernDirs, legacyPaths).keySet()) modern.add(pkg.replace('.', '/'));
        out.modern(modern, Set.of());
        return out.done();
    }

    private static Map<LegacyVersion, Set<String>> classesOfOtherVersions(List<LegacyJar> legacy) {
        Map<LegacyVersion, Set<String>> own = new EnumMap<>(LegacyVersion.class);
        for (LegacyJar jar : legacy) {
            if (jar.version == null || skipReason(jar) != null) continue;
            TranslationPool.heartbeat();
            own.computeIfAbsent(jar.version, v -> new HashSet<>()).addAll(legacyClassEntries(jar.existing()));
        }
        Map<LegacyVersion, Set<String>> out = new EnumMap<>(LegacyVersion.class);
        if (own.size() < 2) return out;
        for (LegacyVersion v : own.keySet()) {
            Set<String> others = new HashSet<>();
            own.forEach((ov, names) -> {
                if (ov != v) others.addAll(names);
            });
            out.put(v, others);
        }
        return out;
    }

    private static List<Path> nativeJars(Path modsDir) {
        try (Stream<Path> files = Files.list(modsDir)) {
            return files.filter(f -> f.toString().endsWith(".jar")).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static Map<LegacyVersion, byte[]> modSetDigests(List<LegacyJar> legacy, List<LibraryBridges.Bridge> bridges,
            dev.modding.legacyconnector.loader.transform.CrossVersionPackages crossVersion, Map<LegacyVersion, Set<String>> bundledElsewhere,
            dev.modding.legacyconnector.loader.transform.ModernLibraries modernLibs, String crossFit) throws IOException {
        Map<LegacyVersion, MessageDigest> digests = new EnumMap<>(LegacyVersion.class);
        legacy.parallelStream().forEach(j -> {
            try {
                fileDigest(j.existing());
            } catch (IOException | RuntimeException e) {
                // reported by the sequential read below
            }
        });
        for (LegacyJar jar : legacy) {
            MessageDigest md = digests.computeIfAbsent(jar.version, v -> SplitPackageResolver.sha256());
            md.update(fileDigest(jar.existing()));
            if (jar.version == LegacyVersion.V1_12_2) {
                md.update((byte) (dev.modding.legacyconnector.loader.transform.compat.CraftTweakerSidecar1122.hasNativeCompiler() ? 1 : 0));
            }
            md.update(bridges.toString().getBytes(StandardCharsets.UTF_8));
            md.update(side().getBytes(StandardCharsets.UTF_8));
            md.update(jar.droppedClasses.toString().getBytes(StandardCharsets.UTF_8));
        }
        byte[] shared = (crossVersion.fingerprint() + "|fmlIds=" + new java.util.TreeMap<>(LegacyModDecl.fmlIds()) + "|" + SideBySide.current().fingerprint()
                + "|modernLibs=" + modernLibs.fingerprint()
                + "|containers=" + legacy.stream().flatMap(j -> j.containerModIds.stream()).sorted().toList()).getBytes(StandardCharsets.UTF_8);
        digests.forEach((v, md) -> md.update(shared));
        digests.forEach((v, md) -> md.update(Integer.toString(bundledElsewhere.getOrDefault(v, Set.of()).hashCode()).getBytes(StandardCharsets.UTF_8)));
        byte[] bridge = ("|crossVersion=" + !"false".equalsIgnoreCase(LoaderFlags.CROSS_VERSION.get()) + "|" + crossFit).getBytes(StandardCharsets.UTF_8);
        digests.forEach((v, md) -> md.update(bridge));
        Map<LegacyVersion, byte[]> out = new EnumMap<>(LegacyVersion.class);
        digests.forEach((v, md) -> out.put(v, md.digest()));
        saveDigestStore();
        return out;
    }

    private record Hashed(long size, long modified, byte[] digest) {}
    private static final java.util.concurrent.ConcurrentHashMap<String, Hashed> HASHED = new java.util.concurrent.ConcurrentHashMap<>();

    private static volatile Path digestStore;
    private static final java.util.concurrent.ConcurrentHashMap<String, Hashed> PERSISTED = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean digestsDirty;

    private static byte[] fileDigest(Path p) throws IOException {
        long size = Files.size(p), modified = Files.getLastModifiedTime(p).toMillis();
        Hashed known = HASHED.get(p.toString());
        if (known != null && known.size == size && known.modified == modified) return known.digest;
        known = PERSISTED.get(p.toString());
        if (known != null && known.size == size && known.modified == modified) {
            HASHED.put(p.toString(), known);
            return known.digest;
        }
        byte[] d = hashFile(p);
        Hashed fresh = new Hashed(size, modified, d);
        HASHED.put(p.toString(), fresh);
        PERSISTED.put(p.toString(), fresh);
        digestsDirty = true;
        return d;
    }

    private static void loadDigestStore(Path file) {
        digestStore = file;
        PERSISTED.clear();
        try {
            if (!Files.exists(file)) return;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] f = line.split("\t", 4);
                if (f.length == 4) PERSISTED.put(f[3], new Hashed(Long.parseLong(f[0]), Long.parseLong(f[1]), HexFormat.of().parseHex(f[2])));
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: could not read the jar digest store", e);
            PERSISTED.clear();
        }
    }

    private static void saveDigestStore() {
        Path file = digestStore;
        if (file == null || !digestsDirty) return;
        digestsDirty = false;
        try {
            StringBuilder sb = new StringBuilder();
            for (var e : new java.util.TreeMap<>(HASHED).entrySet()) {
                Hashed h = e.getValue();
                sb.append(h.size).append('\t').append(h.modified).append('\t').append(HexFormat.of().formatHex(h.digest)).append('\t').append(e.getKey()).append('\n');
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, sb, StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: could not write the jar digest store", e);
        }
    }

    private static byte[] hashFile(Path p) throws IOException {
        MessageDigest md = SplitPackageResolver.sha256();
        try (InputStream in = Files.newInputStream(p)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        return md.digest();
    }

    private static Path synthJarPath(Path cacheDir, LegacyVersion version, byte[] demandBytes) {
        MessageDigest md = SplitPackageResolver.sha256();
        md.update(demandBytes);
        md.update(LOADER_DIGEST);
        if (runtimeDigest != null) md.update(runtimeDigest);
        if (indexDigest != null) md.update(indexDigest);
        return cacheDir.resolve("legacyconnector-synth-" + version.id() + "-" + HexFormat.of().formatHex(md.digest()).substring(0, 16) + ".jar");
    }

    private static final Map<Path, Object[]> SYNTH_DEMAND = new java.util.concurrent.ConcurrentHashMap<>();

    private static Path buildSynthJar(Path cacheDir, LegacyVersion version, ShimIndex index, SynthDemand demand) throws IOException {
        Path tmpDemand = Files.createTempFile(cacheDir, "demand", ".txt");
        try {
            demand.write(tmpDemand);
            byte[] demandBytes = Files.readAllBytes(tmpDemand);
            Path target = synthJarPath(cacheDir, version, demandBytes);
            SYNTH_DEMAND.put(target, new Object[] {version, demandBytes});
            if (Files.exists(target)) return target;
            long start = System.nanoTime();
            Map<String, byte[]> classes = new SynthJarBuilder(version, index, LegacyModLocator.class.getClassLoader(), demand).build();
            Manifest m = new Manifest();
            m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
            m.getMainAttributes().putValue("FMLModType", "GAMELIBRARY");
            m.getMainAttributes().putValue("Automatic-Module-Name", "legacyconnector.synth.v" + version.id().replace('.', '_'));
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            try (OutputStream os = Files.newOutputStream(tmp); JarOutputStream jos = new JarOutputStream(os, m)) {
                for (var e : classes.entrySet()) {
                    ZipEntry z = new ZipEntry(e.getKey() + ".class");
                    z.setTime(0);
                    jos.putNextEntry(z);
                    jos.write(e.getValue());
                    jos.closeEntry();
                }
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            LOG.info("Legacy Connector: synthesized {} legacy {} API classes the shim does not implement yet ({} helpers) in {} ms",
                    classes.size(), version.id(), demand.helperCount(), (System.nanoTime() - start) / 1_000_000);
            return target;
        } finally {
            Files.deleteIfExists(tmpDemand);
        }
    }

    static void retainCachedTranslation(Path jar, Set<Path> keep) {
        keep.addAll(sharedParts(jar).values());
    }

    static void pruneCache(Path cacheDir, Set<Path> keep) {
        try (Stream<Path> files = Files.list(cacheDir)) {
            for (Path p : files.toList()) {
                if (keep.contains(p) || !Files.isRegularFile(p) || p.getFileName().toString().equals(RUNTIME_READS)) continue;
                try {
                    Files.delete(p);
                } catch (IOException e) {
                    LOG.debug("Legacy Connector: could not prune {}", p, e);
                }
            }
        } catch (IOException e) {
            LOG.debug("Legacy Connector: could not prune cache", e);
        }
    }

    /** "CLIENT" or "SERVER". Dist is read reflectively: its class is not on the loader's compile classpath. */
    private static String side() {
        try {
            Object dist = FMLLoader.class.getMethod("getDist").invoke(null);
            return dist == null || "CLIENT".equals(String.valueOf(dist)) ? "CLIENT" : "SERVER";
        } catch (Throwable e) {
            return "CLIENT";
        }
    }

    private static volatile Map<String, Quarantine.Entry> QUARANTINED = Map.of();
    private static final Map<LegacyJar, String> LIBRARY_SKIPS = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    private static volatile List<String> libraryNotes = List.of();
    private static volatile List<String> liteNotes = List.of();
    private static final List<String> unreadableNotes = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final List<String> notSupportedNotes = new java.util.concurrent.CopyOnWriteArrayList<>();

    static List<String> unreadableNotes() {
        return unreadableNotes;
    }

    static void noteUnreadable(Path archive, Exception e) {
        String reason = e.getClass().getSimpleName() + ": " + e.getMessage();
        LOG.warn("Legacy Connector: skipped {}: it could not be read as an archive ({}). Download the file again; the other mods are not affected.",
                archive.getFileName(), reason);
        LOG.debug("Legacy Connector: unreadable archive {}", archive, e);
        unreadableNotes.add(archive.getFileName() + ": skipped, unreadable archive (" + reason + ")");
    }

    private static boolean isModArchive(String lowerCaseName) {
        return lowerCaseName.endsWith(".jar") || lowerCaseName.endsWith(".zip");
    }

    private static List<String> liteLoaderNotes(List<Path> dirs, Set<Path> alreadyLocated, List<LegacyJar> legacyJars) {
        Set<Path> known = new HashSet<>(alreadyLocated);
        for (LegacyJar j : legacyJars) {
            if (j.path != null) known.add(j.path.toAbsolutePath().normalize());
            known.add(j.existing().toAbsolutePath().normalize());
        }
        List<String> notes = new ArrayList<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".litemod")).sorted().forEach(f -> {
                    LOG.info("Legacy Connector: {} is a LiteLoader mod, not a Forge mod; it is ignored", f.getFileName());
                    notes.add(f.getFileName() + ": LiteLoader mod (.litemod), not a Forge mod; ignored (LiteLoader is not supported)");
                });
            } catch (IOException e) {
                LOG.debug("Legacy Connector: could not list {}", dir, e);
            }
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(f -> isModArchive(f.getFileName().toString().toLowerCase(Locale.ROOT))).sorted().forEach(f -> {
                    TranslationPool.heartbeat();
                    if (known.contains(f.toAbsolutePath().normalize())) return;
                    if (isPatchedGameJar(f)) {
                        LOG.warn("Legacy Connector: {} is a patched-game jar mod (it replaces Minecraft's own classes), not a Forge mod; it is ignored", f.getFileName());
                        notes.add(f.getFileName() + ": not supported: patched-game jar mod. It is installed by copying files over minecraft.jar and replaces Minecraft's own classes"
                                + " (Better Than Wolves and its add-ons are of this kind); this layer runs mods that add to the game, so the file is ignored");
                    }
                });
            } catch (IOException e) {
                LOG.debug("Legacy Connector: could not list {}", dir, e);
            }
        }
        return notes;
    }

    static boolean isPatchedGameJar(Path file) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            if (zip.getEntry("mcmod.info") != null || zip.getEntry("litemod.json") != null
                    || zip.getEntry("META-INF/mods.toml") != null || zip.getEntry("META-INF/neoforge.mods.toml") != null
                    || zip.getEntry("fabric.mod.json") != null || zip.getEntry("quilt.mod.json") != null) return false;
            int rootShort = 0, minecraftDirs = 0;
            boolean modClass = false;
            for (var en = zip.entries(); en.hasMoreElements(); ) {
                String n = en.nextElement().getName();
                String up = n.toUpperCase(Locale.ROOT);
                if (up.startsWith("MINECRAFT-JAR/") || up.startsWith("MINECRAFT_SERVER-JAR/") || up.startsWith("MINECRAFT.JAR/")) minecraftDirs++;
                else if (n.endsWith(".class") && n.indexOf('/') < 0) {
                    if (n.length() <= 9) rootShort++;
                    else if (n.startsWith("mod_")) modClass = true;
                }
            }
            return minecraftDirs >= 10 || (rootShort >= 30 && !modClass);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static volatile String currentSide = "CLIENT";

    /** The version folders under mods/ that Legacy Connector For Forge scans. */
    private static final Set<String> VERSION_FOLDERS = Set.of("1.7.2", "1.7.10", "1.11.2", "1.12.2");

    private static boolean autoSortMods(Path modsDir) {
        return !"false".equalsIgnoreCase(LibraryBridges.readConfig(modsDir).getProperty("legacy.autoSortMods", "true").trim());
    }

    private static Path moveIntoVersionFolder(Path jar, Path modsDir, LegacyVersion version) {
        if (!VERSION_FOLDERS.contains(version.id())) return null;
        try {
            Path dir = modsDir.resolve(version.id());
            Path target = dir.resolve(jar.getFileName());
            if (Files.exists(target)) {
                LOG.warn("Legacy Connector: {} is also in mods/{}/; the copy in mods/ is left where it is (delete one of them).", jar.getFileName(), version.id());
                return null;
            }
            Files.createDirectories(dir);
            Files.move(jar, target);
            LOG.info("Legacy Connector: moved {} (a Minecraft {} mod) into mods/{}/ (legacy.autoSortMods=false turns this off)", jar.getFileName(), version.id(), version.id());
            return target;
        } catch (IOException | RuntimeException e) {
            LOG.warn("Legacy Connector: could not move {} into mods/{}/ ({}); it is loaded from where it is. Move it there yourself.", jar.getFileName(), version.id(), e.toString());
            return null;
        }
    }

    private static final Map<LegacyJar, String> DUPLICATE_SKIPS = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<SideBySide.Unit> dropDuplicateMods(List<LegacyJar> legacy, boolean sideBySide) {
        DUPLICATE_SKIPS.clear();
        dropIdenticalJars(legacy);
        List<SideBySide.Unit> units = new ArrayList<>();
        Map<String, List<LegacyJar>> byId = new LinkedHashMap<>();
        for (LegacyJar j : legacy) for (LegacyModDecl m : j.mods) byId.computeIfAbsent(m.modernId(), k -> new ArrayList<>()).add(j);
        for (Map.Entry<String, List<LegacyJar>> e : byId.entrySet()) {
            List<LegacyJar> jars = e.getValue().stream().distinct().toList();
            if (jars.size() < 2) continue;
            Map<LegacyVersion, LegacyJar> bestPerVersion = new LinkedHashMap<>();
            for (LegacyJar j : jars) {
                LegacyJar best = bestPerVersion.get(j.version);
                if (best == null || compareDeclared(j, e.getKey(), best, e.getKey()) > 0) bestPerVersion.put(j.version, j);
            }
            for (LegacyJar j : jars) {
                LegacyJar best = bestPerVersion.get(j.version);
                if (j == best || DUPLICATE_SKIPS.containsKey(j) || DUPLICATE_SKIPS.containsKey(best)) continue;
                if (!onlyIn(j, byId).isEmpty()) {
                    if (onlyIn(best, byId).isEmpty() && modIds(j).containsAll(modIds(best))) {
                        bestPerVersion.put(j.version, j);
                        DUPLICATE_SKIPS.put(best, "another file holds the same mod (" + e.getKey() + ") together with mods this one lacks: " + j.fileName());
                        LOG.warn("Legacy Connector: {} and {} are two copies of the mod '{}'; {} also holds {}, so only it is loaded (remove the other from mods/).",
                                best.fileName(), j.fileName(), e.getKey(), j.fileName(), onlyIn(j, byId));
                    } else {
                        LOG.error("Legacy Connector: {} and {} both hold the mod '{}', and each also holds mods the other lacks ({} / {}); FML refuses one mod id in "
                                + "two files, so {} is not loaded and with it {} (remove the duplicate mod from one of the files).", j.fileName(), best.fileName(),
                                e.getKey(), onlyIn(j, byId), onlyIn(best, byId), j.fileName(), onlyIn(j, byId));
                        DUPLICATE_SKIPS.put(j, "another file holds the same mod (" + e.getKey() + "): " + best.fileName());
                    }
                    continue;
                }
                DUPLICATE_SKIPS.put(j, "another file holds the same mod (" + e.getKey() + ") in a newer version: " + best.fileName());
                LOG.warn("Legacy Connector: {} and {} are two copies of the mod '{}'; only {} is loaded (remove the other from mods/).",
                        j.fileName(), best.fileName(), e.getKey(), best.fileName());
            }
            if (bestPerVersion.size() < 2) continue;
            LegacyVersion primary = null;
            for (LegacyVersion v : bestPerVersion.keySet()) if (primary == null || v.ordinal() > primary.ordinal()) primary = v;
            for (var v : bestPerVersion.entrySet()) {
                if (v.getKey() == primary) continue;
                if (!sideBySide) {
                    DUPLICATE_SKIPS.put(v.getValue(), "another file holds the same mod (" + e.getKey() + ") for " + primary.id() + ": " + bestPerVersion.get(primary).fileName()
                            + " (experimental.sideBySideLibraries=false)");
                    continue;
                }
                units.add(new SideBySide.Unit(v.getKey(), e.getKey(), SideBySide.newIdFor(e.getKey(), v.getKey()), Set.of(),
                        "the " + primary.id() + " copy " + bestPerVersion.get(primary).fileName() + " has the same mod id"));
            }
        }
        return units;
    }

    private static Set<String> modIds(LegacyJar jar) {
        Set<String> ids = new java.util.LinkedHashSet<>();
        for (LegacyModDecl m : jar.mods) ids.add(m.modernId());
        return ids;
    }

    private static Set<String> onlyIn(LegacyJar jar, Map<String, List<LegacyJar>> byId) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (String id : modIds(jar)) {
            boolean elsewhere = false;
            for (LegacyJar other : byId.getOrDefault(id, List.of())) {
                if (other != jar && !DUPLICATE_SKIPS.containsKey(other)) elsewhere = true;
            }
            if (!elsewhere) out.add(id);
        }
        return out;
    }

    private static void dropIdenticalJars(List<LegacyJar> legacy) {
        Map<String, LegacyJar> byContent = new HashMap<>();
        Map<Long, List<LegacyJar>> bySize = new HashMap<>();
        for (LegacyJar j : legacy) {
            if (j.hasMods() || DUPLICATE_SKIPS.containsKey(j)) continue;
            try {
                bySize.computeIfAbsent(Files.size(j.existing()), k -> new ArrayList<>()).add(j);
            } catch (IOException | RuntimeException ignored) {
                // unreadable: left alone
            }
        }
        for (List<LegacyJar> same : bySize.values()) {
            if (same.size() < 2) continue;
            for (LegacyJar j : same) {
                String key;
                try (var in = Files.newInputStream(j.existing())) {
                    var digest = MessageDigest.getInstance("SHA-256");
                    byte[] buf = new byte[1 << 16];
                    for (int n; (n = in.read(buf)) > 0; ) digest.update(buf, 0, n);
                    key = j.version + ":" + HexFormat.of().formatHex(digest.digest());
                } catch (IOException | java.security.NoSuchAlgorithmException | RuntimeException ex) {
                    continue;
                }
                LegacyJar kept = byContent.putIfAbsent(key, j);
                if (kept == null) continue;
                DUPLICATE_SKIPS.put(j, "an identical copy of " + kept.fileName());
                LOG.warn("Legacy Connector: {} is an identical copy of {}; only {} is loaded (remove the other from mods/).", j.fileName(), kept.fileName(), kept.fileName());
            }
        }
    }

    private static int compareDeclared(LegacyJar a, String idA, LegacyJar b, String idB) {
        long[] na = numbers(declaredVersion(a, idA)), nb = numbers(declaredVersion(b, idB));
        for (int i = 0; i < Math.max(na.length, nb.length); i++) {
            long x = i < na.length ? na[i] : 0, y = i < nb.length ? nb[i] : 0;
            if (x != y) return Long.compare(x, y);
        }
        try {
            return Long.compare(Files.getLastModifiedTime(a.existing()).toMillis(), Files.getLastModifiedTime(b.existing()).toMillis());
        } catch (IOException | RuntimeException ex) {
            return 0;
        }
    }

    private static String declaredVersion(LegacyJar jar, String modernId) {
        return jar.mods.stream().filter(m -> m.modernId().equals(modernId)).map(m -> m.version).filter(java.util.Objects::nonNull).findFirst().orElse("");
    }

    private static long[] numbers(String version) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d{1,9}").matcher(version);
        List<Long> out = new ArrayList<>();
        while (m.find()) out.add(Long.parseLong(m.group()));
        return out.stream().mapToLong(Long::longValue).toArray();
    }

    private static boolean clientOnlyHere(LegacyJar jar) {
        return jar.hasMods() && "SERVER".equals(currentSide) && jar.mods.stream().allMatch(m -> m.clientSideOnly);
    }

    private static String skipReason(LegacyJar jar) {
        if (jar.otherVersionReason != null) return jar.otherVersionReason;
        Quarantine.Entry quarantined = Quarantine.matching(QUARANTINED, jar, currentSide);
        if (quarantined != null && quarantined.reason().startsWith(Quarantine.CLIENT_ONLY))
            return "client-only mod (" + quarantined.reason().substring(Quarantine.CLIENT_ONLY.length()) + "); not loaded on a dedicated server";
        if (quarantined != null) return "disabled because " + Quarantine.leftOutText(quarantined);
        String lib = LIBRARY_SKIPS.get(jar);
        if (lib != null) return lib;
        String dup = DUPLICATE_SKIPS.get(jar);
        if (dup != null) return dup;
        if (clientOnlyHere(jar)) {
            return "client-only mod (@SideOnly(CLIENT) mod class); not loaded on a dedicated server";
        }
        boolean libraryTweaker = jar.version == LegacyVersion.V1_12_2 && jar.tweakClass != null && !jar.tweakClass.toLowerCase(Locale.ROOT).contains("mixin");
        if (!jar.hasMods() && jar.tweakClass != null && !libraryTweaker) {
            return "LaunchWrapper tweaker (" + jar.tweakClass + ") with no @Mod; tweakers cannot run on modlauncher";
        }
        return null;
    }

    private static void storeProof(Path store, String digest, Path evidence, Path requests, Path owner) {
        try {
            Files.createDirectories(store);
            Files.copy(evidence, store.resolve("evidence.tsv"), StandardCopyOption.REPLACE_EXISTING);
            Files.copy(requests, store.resolve("requests.tsv"), StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(store.resolve("key.txt"), digest + "\n" + owner.toAbsolutePath().normalize() + "\n");
        } catch (IOException | RuntimeException e) {
            LOG.debug("Could not keep the coremod proof for later launches", e);
        }
    }

    private static Path reusableProof(Path store, String digest, Path evidence, Path requests) {
        try {
            Path key = store.resolve("key.txt"), storedEvidence = store.resolve("evidence.tsv"), storedRequests = store.resolve("requests.tsv");
            if (!Files.isRegularFile(key) || !Files.isRegularFile(storedEvidence) || !Files.isRegularFile(storedRequests)) return null;
            List<String> lines = Files.readAllLines(key);
            if (lines.size() < 2 || !lines.get(0).equals(digest)) return null;
            Path owner = Path.of(lines.get(1));
            if (!Files.isRegularFile(owner)) return null;
            Files.copy(storedEvidence, evidence, StandardCopyOption.REPLACE_EXISTING);
            Files.copy(storedRequests, requests, StandardCopyOption.REPLACE_EXISTING);
            return owner;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The jar's cached translation: named on the first call of a launch, the same path from then on. */
    static Path outputOf(Map<LegacyJar, Path> outputs, Path cacheDir, LegacyJar jar, Map<LegacyVersion, byte[]> modSet) throws IOException {
        Path out = outputs.get(jar);
        if (out == null) outputs.put(jar, out = cacheDir.resolve(cacheName(jar, modSet.get(jar.version))));
        return out;
    }

    private static String cacheName(LegacyJar jar, byte[] modSet) throws IOException {
        return baseName(jar) + "-" + HexFormat.of().formatHex(cacheDigest(jar, modSet)).substring(0, 16) + ".jar";
    }

    static String sharedKey(LegacyJar jar, byte[] modSet) throws IOException {
        return baseName(jar) + "-" + HexFormat.of().formatHex(cacheDigest(jar, modSet));
    }

    private static String baseName(LegacyJar jar) {
        String name = jar.fileName().replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.endsWith(".jar") || name.endsWith(".zip")) name = name.substring(0, name.length() - 4);
        return name;
    }

    private static Map<String, String> activeLibraryRelocations = Map.of();

    private static byte[] cacheDigest(LegacyJar jar, byte[] modSet) throws IOException {
        MessageDigest md = SplitPackageResolver.sha256();
        md.update(fileDigest(jar.existing()));
        md.update(LOADER_DIGEST);
        if (runtimeDigest != null && dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.supports(jar.version)) md.update(runtimeDigest);
        if (indexDigest != null) md.update(indexDigest);
        if (modSet != null) md.update(modSet);
        if (!activeLibraryRelocations.isEmpty()) {
            for (var e : new java.util.TreeMap<>(activeLibraryRelocations).entrySet()) {
                md.update(("|libreloc=" + e.getKey() + "->" + e.getValue()).getBytes(StandardCharsets.UTF_8));
            }
        }
        translationSwitches(md, jar);
        if (dev.modding.legacyconnector.loader.transform.AddonClassPatchers.any() && jar.version != null) dev.modding.legacyconnector.loader.transform.AddonClassPatchers.updateDigest(md, jar.existing(), (jar.sourceVersion != null ? jar.sourceVersion : jar.version).id());
        dev.modding.legacyconnector.loader.transform.compat.MixinAdmissionPolicy.updateDigest(md, jar);
        if (jar.version == LegacyVersion.V1_12_2 || jar.version == LegacyVersion.V1_7_10) {
            dev.modding.legacyconnector.loader.transform.MixinToggleConfigs.updateDigest(md, jar.existing());
        }
        for (var e : jar.adoptedResources.entrySet()) {
            md.update(("|adopted=" + e.getKey()).getBytes(StandardCharsets.UTF_8));
            md.update(e.getValue());
        }
        return md.digest();
    }

    private static void translationSwitches(MessageDigest md, LegacyJar jar) {
        StringBuilder sb = new StringBuilder();
        if (jar.sourceVersion != null && jar.sourceVersion != jar.version) sb.append("|source=").append(jar.sourceVersion);
        for (LoaderFlags f : LoaderFlags.values()) {
            if (f.category() != LoaderFlags.Category.COMPAT && f.category() != LoaderFlags.Category.WORKAROUND && f.category() != LoaderFlags.Category.DEBUG) continue;
            if (f.type() == LoaderFlags.Type.PATH || f == LoaderFlags.FORGE1201_SOFTLINK) continue;
            String v = f.nonDefaultValue();
            if (v != null) sb.append('|').append(f.property()).append('=').append(v);
        }
        if (sb.length() > 0) md.update(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    static Map<String, Path> sharedParts(Path out) {
        Map<String, Path> parts = new LinkedHashMap<>();
        parts.put("jar", out);
        parts.put("synth", out.resolveSibling(out.getFileName() + ".synth.txt"));
        parts.put("links", out.resolveSibling(out.getFileName() + ".links.txt"));
        parts.put("risk", out.resolveSibling(out.getFileName() + ".risk.txt"));
        return parts;
    }

    private static byte[] indexDigest;
    private static final Map<LegacyJar, com.google.gson.JsonObject> AUDIT_SIDECARS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ExecutorService AUDIT_POOL = java.util.concurrent.Executors.newFixedThreadPool(
            Math.max(1, Runtime.getRuntime().availableProcessors() / 2), r -> {
                Thread t = new Thread(r, "legacyconnector-audit");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });
    private static byte[] runtimeDigest;
    private static final byte[] LOADER_DIGEST = loaderDigest();

    static String loaderBuildId() {
        return new String(LOADER_DIGEST, StandardCharsets.UTF_8).trim();
    }

    private static byte[] loaderDigest() {
        try (InputStream in = LegacyModLocator.class.getClassLoader().getResourceAsStream("legacyconnector/loader-build-id.txt")) {
            if (in != null) return in.readAllBytes();
        } catch (IOException e) {
            LOG.debug("Legacy Connector: cannot read loader build id", e);
        }
        LOG.warn("Legacy Connector: loader build id missing; translation caches may be stale after updates");
        return new byte[0];
    }

    private static Path extractRuntime(Path cacheDir) throws IOException {
        EmbeddedJar runtime = EmbeddedJar.find(EMBEDDED_RUNTIME);
        if (runtime == null) {
            runtimeDigest = devRuntimeReadsDigest(cacheDir);
            return null;
        }
        byte[] whole = runtime.sha256();
        String hash = HexFormat.of().formatHex(whole).substring(0, 16);
        Path target = cacheDir.resolve("legacyconnector-runtime-" + hash + ".jar");
        if (!Files.exists(target)) runtime.extract(target);
        embeddedRuntime = true;
        embeddedRuntimeJar = target;
        embeddedRuntimeWhole = whole;
        runtimeDigest = embeddedRuntimeReadsDigest(cacheDir, target, whole);
        return target;
    }

    private static volatile boolean embeddedRuntime;
    private static volatile Path embeddedRuntimeJar;
    private static volatile byte[] embeddedRuntimeWhole;

    static byte[] embeddedRuntimeReadsDigest(Path cacheDir, Path runtimeJar, byte[] whole) {
        Path list = cacheDir.resolve(RUNTIME_READS);
        if (!Files.isRegularFile(list)) return whole;
        long started = System.nanoTime();
        MessageDigest md = SplitPackageResolver.sha256();
        md.update("runtime-reads".getBytes(StandardCharsets.UTF_8));
        int n = 0;
        try (ZipFile zip = new ZipFile(runtimeJar.toFile())) {
            for (String line : Files.readAllLines(list, StandardCharsets.UTF_8).stream().filter(l -> !l.isBlank()).sorted().toList()) {
                boolean probe = line.startsWith("?");
                var e = zip.getEntry(probe ? line.substring(1) : line);
                md.update(line.getBytes(StandardCharsets.UTF_8));
                if (e == null || e.isDirectory()) md.update((byte) 0);
                else if (probe) md.update((byte) 1);
                else try (InputStream in = zip.getInputStream(e)) { md.update(in.readAllBytes()); }
                n++;
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: cannot read {}; the whole runtime counts", list, e);
            return whole;
        }
        LOG.info("Legacy Connector: runtime keyed on the {} class files legacy coremods read ({} ms)", n, (System.nanoTime() - started) / 1_000_000);
        return md.digest();
    }

    private static final String RUNTIME_READS = "runtime-reads.txt";

    static byte[] devRuntimeReadsDigest(Path cacheDir) {
        String root = LoaderFlags.RUNTIME_CLASSES.get();
        Path list = cacheDir.resolve(RUNTIME_READS);
        if (root == null || !Files.isRegularFile(list)) return devRuntimeDigest();
        long started = System.nanoTime();
        MessageDigest md = SplitPackageResolver.sha256();
        md.update("runtime-reads".getBytes(StandardCharsets.UTF_8));
        Path dir = Path.of(root);
        int n = 0;
        try {
            for (String line : Files.readAllLines(list, StandardCharsets.UTF_8).stream().filter(l -> !l.isBlank()).sorted().toList()) {
                boolean probe = line.startsWith("?");
                Path f = dir.resolve(probe ? line.substring(1) : line);
                md.update(line.getBytes(StandardCharsets.UTF_8));
                if (!Files.isRegularFile(f)) md.update((byte) 0);
                else if (probe) md.update((byte) 1);
                else md.update(Files.readAllBytes(f));
                n++;
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: cannot read {}; every runtime file counts", list, e);
            return devRuntimeDigest();
        }
        LOG.info("Legacy Connector: development runtime keyed on the {} class files legacy coremods read ({} ms)", n, (System.nanoTime() - started) / 1_000_000);
        return md.digest();
    }

    private static volatile boolean translatedThisLaunch;

    private static void saveRuntimeReads(Path cacheDir, List<LegacyJar> legacy, Map<LegacyVersion, byte[]> modSet, Set<Path> keep) {
        if (writeRuntimeReads(cacheDir)) carryOverToNewRuntimeKey(cacheDir, legacy, modSet, keep);
    }

    private static void carryOverToNewRuntimeKey(Path cacheDir, List<LegacyJar> legacy, Map<LegacyVersion, byte[]> modSet, Set<Path> keep) {
        byte[] old = runtimeDigest;
        byte[] next = embeddedRuntime ? embeddedRuntimeReadsDigest(cacheDir, embeddedRuntimeJar, embeddedRuntimeWhole) : devRuntimeReadsDigest(cacheDir);
        if (next == null || java.util.Arrays.equals(old, next)) return;
        Map<Path, Path> moves = new LinkedHashMap<>();
        try {
            for (LegacyJar jar : legacy) {
                try {
                    runtimeDigest = old;
                    Path from = cacheDir.resolve(cacheName(jar, modSet.get(jar.version)));
                    if (!Files.isRegularFile(from) || !Files.isRegularFile(from.resolveSibling(from.getFileName() + ".synth.txt"))) continue;
                    runtimeDigest = next;
                    Path to = cacheDir.resolve(cacheName(jar, modSet.get(jar.version)));
                    Map<String, Path> a = sharedParts(from), b = sharedParts(to);
                    for (String part : a.keySet()) if (Files.isRegularFile(a.get(part))) moves.put(a.get(part), b.get(part));
                } catch (IOException | RuntimeException e) {
                    LOG.debug("Legacy Connector: cannot carry {} over to the new runtime key", jar.fileName(), e);
                }
            }
            for (var e : SYNTH_DEMAND.entrySet()) {
                if (!Files.isRegularFile(e.getKey())) continue;
                runtimeDigest = next;
                moves.put(e.getKey(), synthJarPath(cacheDir, (LegacyVersion) e.getValue()[0], (byte[]) e.getValue()[1]));
            }
        } finally {
            runtimeDigest = old;
        }
        int carried = 0;
        for (var m : moves.entrySet()) {
            Path from = m.getKey(), to = m.getValue();
            if (from.equals(to)) continue;
            try {
                if (!Files.exists(to)) {
                    try {
                        Files.createLink(to, from);
                    } catch (IOException | UnsupportedOperationException e) {
                        Files.copy(from, to);
                    }
                }
                keep.add(to);
                carried++;
            } catch (IOException e) {
                LOG.debug("Legacy Connector: cannot carry {} over to {}", from, to, e);
            }
        }
        LOG.info("Legacy Connector: the record of runtime class files changed; {} cached file(s) carried over to the new key", carried);
    }

    private static boolean writeRuntimeReads(Path cacheDir) {
        if ((LoaderFlags.RUNTIME_CLASSES.get() == null && !embeddedRuntime) || !translatedThisLaunch) return false;
        var reads = dev.modding.legacyconnector.loader.transform.RuntimeReads.entries();
        Path list = cacheDir.resolve(RUNTIME_READS);
        try {
            java.util.TreeSet<String> all = new java.util.TreeSet<>(reads);
            boolean existed = Files.isRegularFile(list);
            if (existed) for (String line : Files.readAllLines(list, StandardCharsets.UTF_8)) if (!line.isBlank()) all.add(line);
            if (existed && all.size() == Files.readAllLines(list, StandardCharsets.UTF_8).stream().filter(l -> !l.isBlank()).count()) return false;
            Files.write(list, all, StandardCharsets.UTF_8);
            return true;
        } catch (IOException e) {
            LOG.debug("Legacy Connector: cannot write {}", list, e);
            return false;
        }
    }

    static byte[] devRuntimeDigest() {
        String folders = System.getProperty("fml.modFolders");
        if (folders == null || folders.isBlank()) return null;
        long started = System.nanoTime();
        List<Path> dirs = new ArrayList<>();
        for (String entry : folders.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
            int sep = entry.indexOf("%%");
            if (sep < 0 || !entry.substring(0, sep).equals("legacyconnector")) continue;
            Path dir = Path.of(entry.substring(sep + 2));
            if (Files.isDirectory(dir)) dirs.add(dir);
        }
        if (dirs.isEmpty()) return null;
        MessageDigest stat = SplitPackageResolver.sha256();
        List<List<Path>> lists = new ArrayList<>();
        for (Path dir : dirs) {
            try (var files = Files.walk(dir)) {
                List<Path> list = files.filter(Files::isRegularFile).sorted().toList();
                lists.add(list);
                for (Path f : list) {
                    var attrs = Files.readAttributes(f, java.nio.file.attribute.BasicFileAttributes.class);
                    stat.update((dir.relativize(f).toString().replace('\\', '/') + '\0' + attrs.size() + '\0' + attrs.lastModifiedTime().toMillis() + '\n')
                            .getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: cannot list runtime folder {}", dir, e);
                lists.add(List.of());
            }
        }
        String statKey = HexFormat.of().formatHex(stat.digest());
        Path memo = dirs.get(0).toAbsolutePath().getParent() == null ? null
                : dirs.get(0).toAbsolutePath().getParent().resolve(".legacyconnector-runtime-digest-" + dirs.get(0).getFileName());
        if (memo != null) {
            try {
                if (Files.isRegularFile(memo)) {
                    String[] parts = Files.readString(memo, StandardCharsets.UTF_8).trim().split(" ");
                    if (parts.length == 2 && parts[0].equals(statKey)) {
                        LOG.info("Legacy Connector: development runtime unchanged since its last hash (checked in {} ms)", (System.nanoTime() - started) / 1_000_000);
                        return HexFormat.of().parseHex(parts[1]);
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: cannot read {}", memo, e);
            }
        }
        MessageDigest md = SplitPackageResolver.sha256();
        boolean any = false;
        for (int i = 0; i < dirs.size(); i++) {
            Path dir = dirs.get(i);
            try {
                for (Path f : lists.get(i)) {
                    md.update(dir.relativize(f).toString().replace('\\', '/').getBytes(StandardCharsets.UTF_8));
                    md.update(Files.readAllBytes(f));
                }
                if (!lists.get(i).isEmpty()) any = true;
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: cannot hash runtime folder {}", dir, e);
            }
        }
        if (!any) return null;
        byte[] digest = md.digest();
        if (memo != null) {
            try {
                Path tmp = memo.resolveSibling(memo.getFileName() + "." + ProcessHandle.current().pid() + ".tmp");
                Files.writeString(tmp, statKey + " " + HexFormat.of().formatHex(digest), StandardCharsets.UTF_8);
                Files.move(tmp, memo, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException | RuntimeException e) {
                LOG.debug("Legacy Connector: cannot write {}", memo, e);
            }
        }
        LOG.info("Legacy Connector: development runtime hashed for the translation cache in {} ms", (System.nanoTime() - started) / 1_000_000);
        return digest;
    }

    private static final java.util.concurrent.ConcurrentHashMap<Path, java.util.concurrent.Future<LegacyJar>> PREFETCHED = new java.util.concurrent.ConcurrentHashMap<>();

    private static void prefetchInspections(List<Path> dirs, Set<Path> locatedPaths) {
        PREFETCHED.clear();
        List<Path> archives = new ArrayList<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(f -> isModArchive(f) && !locatedPaths.contains(f.toAbsolutePath().normalize())).forEach(archives::add);
            } catch (IOException | RuntimeException e) {
                // listed again by the loop, which reports it
            }
        }
        if (archives.size() < 4) return;
        int threads = Math.max(1, Math.min(archives.size(), Runtime.getRuntime().availableProcessors() - 1));
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "Legacy Connector jar inspection");
            t.setDaemon(true);
            return t;
        });
        for (Path archive : archives) PREFETCHED.put(archive, pool.submit(() -> LegacyJarInspector.inspect(archive)));
        pool.shutdown();
    }

    private static LegacyJar inspectPrefetched(Path path) throws IOException {
        java.util.concurrent.Future<LegacyJar> pending = PREFETCHED.remove(path);
        if (pending != null) {
            try {
                return pending.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (java.util.concurrent.ExecutionException e) {
                // inspected again below, so the error surfaces exactly as before
            }
        }
        return LegacyJarInspector.inspect(path);
    }

    private static final String CROSS_FILLS = dev.modding.legacyconnector.loader.transform.CrossFillTable.RESOURCE;

    private static InputStream runtimeResource(Path runtimeJar, String name) {
        try {
            if (runtimeJar != null) {
                try (ZipFile zip = new ZipFile(runtimeJar.toFile())) {
                    ZipEntry e = zip.getEntry(name);
                    if (e != null) try (InputStream in = zip.getInputStream(e)) {
                        return new java.io.ByteArrayInputStream(in.readAllBytes());
                    }
                }
            }
            for (String entry : System.getProperty("fml.modFolders", "").split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
                int sep = entry.indexOf("%%");
                if (sep < 0) continue;
                Path file = Path.of(entry.substring(sep + 2)).resolve(name);
                if (Files.isRegularFile(file)) return Files.newInputStream(file);
            }
        } catch (IOException e) {
            LOG.warn("Legacy Connector: cannot read {} of the runtime", name, e);
        }
        return LegacyModLocator.class.getClassLoader().getResourceAsStream(name);
    }

    private static ShimIndex loadShimIndex(Path runtimeJar) throws IOException {
        byte[] data = null;
        String override = LoaderFlags.SHIM_INDEX.get();
        if (override != null && Files.exists(Path.of(override))) {
            data = Files.readAllBytes(Path.of(override));
        } else if (runtimeJar != null) {
            try (ZipFile zip = new ZipFile(runtimeJar.toFile())) {
                ZipEntry e = zip.getEntry(ShimIndex.RESOURCE);
                if (e != null) try (InputStream in = zip.getInputStream(e)) {
                    data = in.readAllBytes();
                }
            }
        }
        if (data == null) {
            try (InputStream in = LegacyModLocator.class.getClassLoader().getResourceAsStream(ShimIndex.RESOURCE)) {
                if (in != null) data = in.readAllBytes();
            }
        }
        if (data == null) {
            LOG.warn("Legacy Connector: no shim index found; link checking and duplicate-class removal are disabled");
            return ShimIndex.empty();
        }
        indexDigest = SplitPackageResolver.sha256().digest(data);
        return ShimIndex.read(new java.io.ByteArrayInputStream(data));
    }

    private static final Map<LegacyJar, List<String>> MISSING_DEPENDENCIES = new LinkedHashMap<>();

    /** Archives of the mods folders that are not loaded, with the reason (a section of the report). */
    private static final List<String> leftOutNotes = new ArrayList<>();

    /** One line in the log and in the report for an archive that is not loaded. */
    private static void leftOut(Path archive, Path dir, Path modsDir, String reason) {
        String name = dir.equals(modsDir) ? archive.getFileName().toString() : dir.getFileName() + "/" + archive.getFileName();
        // in a version folder it was meant for this layer; in mods/ another loader layer may still take it (Fabric mods)
        if (dir.equals(modsDir)) LOG.info("Legacy Connector: {} is left out: {}", name, reason);
        else LOG.warn("Legacy Connector: {} is left out: {}", name, reason);
        leftOutNotes.add(name + ": " + reason);
    }

    /** The shared-cache part containing coremod lists for the whole translated mod set. */
    static final String COREMOD_MARKER = "coremods";
    private static final List<String> COREMOD_LISTS = List.of("coremod-hooks", "coremod-structure", "coremod-swaps");

    static Map<String, Path> sharedCoremodParts(LegacyJar jar, Map<String, Path> coremodHooks, Path out) {
        if (jar.coreModClass == null || jar.coreModClass.isBlank()
                || !dev.modding.legacyconnector.loader.transform.LegacyCoreModTransformers.supports(jar.version)) return Map.of();
        Path hooks = coremodHooks.get(jar.version.id());
        if (hooks == null) return Map.of();
        Map<String, Path> parts = new LinkedHashMap<>();
        for (String list : COREMOD_LISTS) {
            parts.put(list, hooks.resolveSibling(hooks.getFileName().toString().replace("coremod-hooks-", list + "-")));
        }
        parts.put(COREMOD_MARKER, out.resolveSibling(out.getFileName() + ".coremods.txt"));
        return parts;
    }

    private static void writeReport(Path gameDir, Map<LegacyJar, String> outcomes, SplitPackageResolver.Outcome split) {
        Path report = gameDir.resolve("logs").resolve("legacyconnector-report.txt");
        try {
            Files.createDirectories(report.getParent());
            try (Writer w = Files.newBufferedWriter(report, StandardCharsets.UTF_8)) {
                w.write("Legacy Connector For Forge " + Provenance.translatorVersion() + " legacy mod report - " + LocalDateTime.now() + "\n");
                w.write("=".repeat(78) + "\n\n");
                for (var e : outcomes.entrySet()) {
                    LegacyJar jar = e.getKey();
                    w.write(jar.fileName() + "  [" + jar.version.id() + ", " + jar.versionEvidence + "]\n");
                    for (String missing : MISSING_DEPENDENCIES.getOrDefault(jar, List.of())) w.write("  MISSING DEPENDENCY: " + missing + "\n");
                    for (LegacyModDecl mod : jar.mods) {
                        w.write("  mod " + mod.legacyId + " -> " + mod.modernId() + "  (" + mod.name + " " + mod.version + ")\n");
                    }
                    if (jar.coreModClass != null) {
                        w.write("  WARNING: ships a coremod (" + jar.coreModClass + "): its plugin runs and its bytecode transformers are applied to mod\n"
                                + "           classes. Hooks it puts into Minecraft's own classes are replayed only at the places the layer offers (see the\n"
                                + "           coremod hook line in the log); features behind other patches of Minecraft code are missing.\n");
                    }
                    if (jar.mixinConfigs != null) {
                        w.write("  " + LegacyModReportNotes.mixinStatus(jar.version, jar.mixinConfigs) + "\n");
                    }
                    if (jar.accessTransformer != null) w.write("  NOTE: legacy access transformer " + jar.accessTransformer + " applied to the other mods' classes it names (shim members are public).\n");
                    for (String n : jar.notes) w.write("  note: " + n + "\n");
                    String outcome = e.getValue();
                    w.write(outcome.startsWith("  ") ? outcome : "  " + outcome + "\n");
                    w.write("\n");
                }
                if (!unreadableNotes.isEmpty()) {
                    w.write("Archives that could not be read (skipped):" + System.lineSeparator());
                    for (String n : unreadableNotes) w.write("  " + n + System.lineSeparator());
                    w.write(System.lineSeparator());
                }
                if (!notSupportedNotes.isEmpty()) {
                    w.write("Mods of a Minecraft version that is not supported:" + System.lineSeparator());
                    for (String n : notSupportedNotes) w.write("  " + n + System.lineSeparator());
                    w.write(System.lineSeparator());
                }
                if (!liteNotes.isEmpty()) {
                    w.write("Files that are not Forge mods:" + System.lineSeparator());
                    for (String n : liteNotes) w.write("  " + n + System.lineSeparator());
                    w.write(System.lineSeparator());
                }
                if (!libraryNotes.isEmpty()) {
                    w.write("Bundled libraries (Scala, trove, ...):\n");
                    for (String n : libraryNotes) w.write("  " + n + "\n");
                    w.write("\n");
                }
                if (!split.sharedPackages().isEmpty()) {
                    w.write("Packages shared by several jars (moved to " + split.sharedLibrary().getFileName() + "):\n");
                    for (String p : split.sharedPackages()) w.write("  " + p.replace('/', '.') + "\n");
                    if (!split.libraries().isEmpty()) {
                        w.write("Libraries shipped in different copies (one copy serves each whole library):\n");
                        for (String l : split.libraries()) w.write("  " + l + "\n");
                    }
                }
            }
            writeAuditJson(report.resolveSibling("legacyconnector-audit.json"));
            LOG.info("Legacy Connector: wrote compatibility report to {}", ArchivePaths.shown(report));
        } catch (IOException e) {
            LOG.warn("Legacy Connector: could not write report", e);
        }
    }

    private static void writeAuditJson(Path file) {
        try {
            if (AUDIT_SIDECARS.isEmpty()) {
                Files.deleteIfExists(file);
                return;
            }
            com.google.gson.JsonArray all = new com.google.gson.JsonArray();
            AUDIT_SIDECARS.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(LegacyJar::fileName)))
                    .forEach(e -> {
                        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
                        o.addProperty("jar", e.getKey().fileName());
                        o.addProperty("mc", e.getKey().version.id());
                        o.add("mods", modsJson(e.getKey()));
                        o.add("audit", e.getValue().getAsJsonObject("audit"));
                        all.add(o);
                    });
            Files.writeString(file, new com.google.gson.Gson().toJson(all), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            LOG.debug("Legacy Connector: could not write the audit file", e);
        }
    }

    private static com.google.gson.JsonArray modsJson(LegacyJar jar) {
        com.google.gson.JsonArray a = new com.google.gson.JsonArray();
        for (LegacyModDecl m : jar.mods) {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("id", m.legacyId);
            o.addProperty("name", m.name);
            o.addProperty("version", m.version);
            a.add(o);
        }
        return a;
    }

    @Override
    public String toString() {
        return "Legacy Connector For Forge legacy mod locator";
    }
}
