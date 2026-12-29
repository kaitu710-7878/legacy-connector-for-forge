package dev.modding.legacyconnector.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Decides whether a jar is a legacy Forge mod and, if so, which {@link LegacyVersion} family it targets.
 *
 * <p>Detection never trusts a single signal: mcmod.info is optional and often wrong, so the inspector
 * also reads the {@code @Mod} annotation and counts which FML package the bytecode links against.</p>
 */
public final class LegacyJarInspector {
    static final String MOD_1_7 = "Lcpw/mods/fml/common/Mod;";
    static final String MOD_1_12 = "Lnet/minecraftforge/fml/common/Mod;";

    private LegacyJarInspector() {}

    private static final java.util.Set<Path> DERIVATIVES = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** True once if the last {@link #inspect} of this path found a translated jar (it carries a provenance watermark). */
    /** True when a zip in mods/ holds class files (a mod distributed as a zip, as most 1.5.2 ones were) rather than only resources. */
    public static boolean zipHasClasses(Path path) {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                if (entries.nextElement().getName().endsWith(".class")) return true;
            }
        } catch (IOException | RuntimeException e) {
            // not a readable zip: leave it to whoever else looks at it
        }
        return false;
    }

    static boolean takeDerivative(Path path) {
        return DERIVATIVES.remove(path);
    }

    /** Classes a ModLoader mod's class chain ends in: BaseMod, ModLoaderMP's BaseModMp (an SMP mod) and Forge 3.x's NetworkMod (which extends BaseMod). */
    private static final java.util.Set<String> MODLOADER_BASES = java.util.Set.of("BaseMod", "net/minecraft/src/BaseMod", "BaseModMp", "net/minecraft/src/BaseModMp",
            "forge/NetworkMod", "net/minecraft/src/forge/NetworkMod");

    /**
     * Returns null if the jar is not a legacy Forge mod (e.g. it is a modern NeoForge/Forge/Fabric mod).
     */
    /** FML's version file next to its loader class: a Forge or FML release jar, not a mod built against it. */
    static boolean legacyPlatformJar(ZipFile zip) {
        return zip.getEntry("fmlversion.properties") != null
                && (zip.getEntry("cpw/mods/fml/common/Loader.class") != null || zip.getEntry("net/minecraftforge/fml/common/Loader.class") != null);
    }

    /**
     * Modern Forge 1.17+ / 1.20.1+ language providers, game libraries, and ModLauncher / ForgeSPI services (for example
     * ScalableCatsForce / kotori_scala) carry no {@code META-INF/mods.toml} and reference {@code net/minecraftforge/fml/*},
     * which would otherwise look like a 1.12.2 jar. Recognize them by their {@code FMLModType} manifest header or modern
     * service provider entries so they stay with the host loader.
     */
    static boolean isModernForgeServiceOrLibrary(ZipFile zip) {
        ZipEntry manifestEntry = zip.getEntry("META-INF/MANIFEST.MF");
        if (manifestEntry != null) {
            try (InputStream in = zip.getInputStream(manifestEntry)) {
                String modType = new Manifest(in).getMainAttributes().getValue("FMLModType");
                if (modType != null && !modType.isBlank()) {
                    return true;
                }
            } catch (IOException | RuntimeException ignored) {
                // malformed manifest: fall through to service entry check
            }
        }
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            String name = entries.nextElement().getName();
            if (name.startsWith("META-INF/services/net.minecraftforge.forgespi.")
                    || name.startsWith("META-INF/services/cpw.mods.modlauncher.")
                    || name.startsWith("META-INF/services/net.neoforged.")) {
                return true;
            }
        }
        return false;
    }

    /**
     * A jar nested in a Forge 1.20.1 jar. One whose {@code mods.toml} names no Minecraft version, no Forge version and no data pack format
     * ({@code loaderVersion = "*"}, no dependencies: Dynamic Crosshair's API) says nothing about its version by itself, but it was built with the jar
     * around it. Left as it was, FML took it for a library below the game's layer, and its first use of a Minecraft class failed with an
     * IllegalAccessError. A jar that names an {@code FMLModType} of its own (MixinSquared) keeps it.
     */
    public static LegacyJar inspectNested(Path path) throws IOException {
        LegacyJar jar = inspect(path);
        if (jar != null) return jar;
        try (ZipFile zip = new ZipFile(path.toFile())) {
            ZipEntry toml = zip.getEntry("META-INF/mods.toml");
            if (toml == null || zip.getEntry("META-INF/neoforge.mods.toml") != null) return null;
            ZipEntry manifest = zip.getEntry("META-INF/MANIFEST.MF");
            if (manifest != null) {
                try (InputStream in = zip.getInputStream(manifest)) {
                    if (new java.util.jar.Manifest(in).getMainAttributes().getValue("FMLModType") != null) return null;
                }
            }
            String text;
            try (InputStream in = zip.getInputStream(toml)) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            String mc = dependencyRange(text, "minecraft");
            if (mc != null && !mc.contains("${") && !namesNoVersion(mc) || forgeMajor(text) >= 0 || dependencyRange(text, "neoforge") != null) return null;
            if (!namesForge(zip)) return null;
            return inspectForge1201(zip, path, "META-INF/mods.toml", "nested in a Forge 1.20.1 jar; its mods.toml names no version and its classes name Forge classes");
        }
    }

    private static boolean namesForge(ZipFile zip) throws IOException {
        for (var entries = zip.entries(); entries.hasMoreElements(); ) {
            ZipEntry entry = entries.nextElement();
            if (!entry.getName().endsWith(".class")) continue;
            try (InputStream in = zip.getInputStream(entry)) {
                if (new String(in.readAllBytes(), StandardCharsets.ISO_8859_1).contains("net/minecraftforge/")) return true;
            }
        }
        return false;
    }

    public static LegacyJar inspect(Path path) throws IOException {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            if (zip.getEntry("dev/modding/legacyconnector/loader/LegacyModLocator.class") != null) return null;
            if (legacyPlatformJar(zip)) return null;
            if (zip.getEntry(Provenance.RESOURCE) != null) {
                DERIVATIVES.add(path);
                return null;
            }
            if (isModernForgeServiceOrLibrary(zip)) {
                return null;
            }
            boolean modern1201 = pinsModernForge1201(zip);
            boolean templateToml = !modern1201 && (strayTemplateModsToml(zip) || mismatchedEarlyModsToml(zip, path) || staleForgeModsToml(zip, path) || universalLegacyJar(zip));
            boolean strayModsToml = (!modern1201 && zip.getEntry("META-INF/neoforge.mods.toml") == null && zip.getEntry("fabric.mod.json") == null
                    && zip.getEntry("META-INF/MANIFEST.MF") != null && legacyCorePlugin(zip)) || templateToml;
            strayModsToml |= !modern1201 && decoyModsToml(zip);
            // Native Forge 1.20.1+ (mods.toml), NeoForge, Fabric, and Quilt mods belong to the modern host loader, not Legacy Connector.
            if (zip.getEntry("META-INF/neoforge.mods.toml") != null
                    || (zip.getEntry("META-INF/mods.toml") != null && !strayModsToml)
                    || zip.getEntry("fabric.mod.json") != null
                    || zip.getEntry("quilt.mod.json") != null) {
                return null;
            }

            LegacyJar jar = new LegacyJar(path);
            readManifest(zip, jar);

            Map<String, JsonObject> infoById = readMcModInfo(zip, jar);
            int refs17 = 0, refs112 = 0;
            Markers markers = new Markers();
            List<LegacyModDecl> found = new ArrayList<>();
            List<String> modLoaderMods = new ArrayList<>();
            Map<String, String> supers = new java.util.HashMap<>();
            List<String> modClassCandidates = new ArrayList<>();
            String mc125Evidence = null;

            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".class") || entry.getName().startsWith("META-INF/versions/")) continue;
                byte[] bytes;
                try (InputStream in = zip.getInputStream(entry)) {
                    bytes = in.readAllBytes();
                }
                ClassReader reader;
                try {
                    reader = new ClassReader(bytes);
                } catch (RuntimeException e) {
                    jar.notes.add("Unreadable class file " + entry.getName());
                    continue;
                }
                // Cheap family evidence: which FML package names appear in the constant pool.
                String pool = constantPoolText(reader);
                if (pool.contains("cpw/mods/fml/")) refs17++;
                if (pool.contains("net/minecraftforge/fml/")) refs112++;
                markers.scan(pool, entry.getName());
                // ModLoader (1.4.x): a mod is a class extending BaseMod (net.minecraft.src.BaseMod, or the bare name in a reobfuscated jar)
                String superName = reader.getSuperName();
                // (ModLoader only loads classes named mod_*; the others of a jar, such as MCreator's per-element mcreator_*, are helpers the mod_ class constructs)
                // (also through classes of the jar and the API bases that extend BaseMod: BaseModMp, Forge's NetworkMod, a mod's own SdkBaseModMp / Ic2 platform class)
                supers.put(reader.getClassName(), superName);
                if (reader.getClassName().substring(reader.getClassName().lastIndexOf('/') + 1).startsWith("mod_") && reader.getClassName().indexOf('$') < 0) {
                    modClassCandidates.add(reader.getClassName());
                }

                if (pool.contains(MOD_1_7) || pool.contains(MOD_1_12)) {
                    LegacyModDecl decl = readModAnnotation(reader);
                    if (decl != null) found.add(decl);
                }
                if (pool.contains("cpw/mods/fml/common/SidedProxy") || pool.contains("net/minecraftforge/fml/common/SidedProxy")) {
                    collectSidedProxies(reader, jar);
                }
                if (entry.getName().endsWith("package-info.class")
                        && (pool.contains("Lcpw/mods/fml/common/API;") || pool.contains("Lnet/minecraftforge/fml/common/API;"))) {
                    collectApi(reader, jar, entry.getName());
                }
            }

            for (String cand : modClassCandidates) {
                String c = cand;
                for (int hop = 0; hop < 12 && c != null; hop++) {
                    if (MODLOADER_BASES.contains(c)) {
                        modLoaderMods.add(cand);
                        break;
                    }
                    c = supers.get(c);
                }
            }
            boolean bare = found.isEmpty() && refs17 == 0 && refs112 == 0 && infoById.isEmpty() && jar.coreModClass == null;
            if (bare) {
                return null;
            }
            // ModLoader-only jars have no @Mod: each BaseMod subclass is a mod (id = its class name, as ModLoader showed it)
            if (found.isEmpty()) {
                for (String cls : modLoaderMods) {
                    LegacyModDecl decl = new LegacyModDecl();
                    decl.mainClass = cls;
                    decl.legacyId = cls.substring(cls.lastIndexOf('/') + 1);
                    decl.modLoader = true;
                    found.add(decl);
                }
            }

            // Scala objects carry @Mod on both the mirror class Foo and the module class Foo$; one mod each.
            java.util.Map<String, LegacyModDecl> unique = new java.util.LinkedHashMap<>();
            for (LegacyModDecl decl : found) {
                LegacyModDecl prev = unique.get(decl.legacyId);
                if (prev == null || prev.mainClass.endsWith("$") && !decl.mainClass.endsWith("$")) unique.put(decl.legacyId, decl);
            }
            for (LegacyModDecl decl : unique.values()) {
                if (decl.mainClass.endsWith("$")) decl.mainClass = decl.mainClass.substring(0, decl.mainClass.length() - 1);
                JsonObject info = infoById.get(decl.legacyId);
                if (info != null) applyMcModInfo(decl, info);
                if (decl.name == null) decl.name = decl.legacyId;
                if (decl.version == null || decl.version.isBlank() || decl.version.contains("${")) decl.version = "0.0.0-legacy";
                jar.mods.add(decl);
            }

            if (unique.isEmpty() && jar.coreModClass != null && !jar.coreModClass.isBlank()) jar.containerModIds.addAll(infoById.keySet());
            if (jar.coreModClass != null && !jar.coreModClass.isBlank()) addCoreModContainerIds(zip, jar);
            jar.version = chooseVersion(zip, jar, infoById, refs17, refs112, markers, !modLoaderMods.isEmpty());
            if (jar.version != LegacyVersion.V1_7_10 && jar.version != LegacyVersion.V1_12_2) {
                return null;
            }
            if (jar.version == LegacyVersion.V1_12_2) {
                String evidence1112 = Mc1112Jars.evidence(zip, jar, infoById);
                if (evidence1112 != null) {
                    jar.sourceVersion = LegacyVersion.V1_11_2;
                    jar.versionEvidence = "Minecraft 1.11.2, " + evidence1112 + " (hosted as 1.12.2 with the 1.11.2 name and signature tables)";
                }
            }
            if (jar.version == LegacyVersion.V1_7_10 && refs17 > 0) {
                String ev172 = Mc172Jars.evidence(jar, infoById, path);
                if (ev172 != null) {
                    jar.sourceVersion = LegacyVersion.V1_7_2;
                    jar.versionEvidence = "Minecraft 1.7.2, " + ev172 + " (hosted as 1.7.10; " + jar.versionEvidence + ")";
                }
            }
            return jar;
        }
    }

    /**
     * A coremod jar may ship a {@code DummyModContainer} that FML registers as a mod of its own (OpenModsLib's {@code OpenModsCore}); other
     * mods then depend on it with {@code required-after}. Its id is the string stored into {@code ModMetadata.modId} by the container's
     * constructor, and counts as installed since the container lives in this jar.
     */
    static void addCoreModContainerIds(ZipFile zip, LegacyJar jar) {
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (!e.getName().endsWith(".class") || e.getName().indexOf('$') >= 0) continue;
                byte[] bytes;
                try (InputStream in = zip.getInputStream(e)) {
                    bytes = in.readAllBytes();
                }
                ClassReader cr = new ClassReader(bytes);
                String sup = cr.getSuperName();
                if (sup == null || !sup.endsWith("/DummyModContainer")) continue;
                cr.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public org.objectweb.asm.MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                        if (name.equals("getModId") && desc.equals("()Ljava/lang/String;")) {
                            // an override returning a constant (Thaumic Energistics' ThECore)
                            return new org.objectweb.asm.MethodVisitor(Opcodes.ASM9) {
                                String lastString;

                                @Override
                                public void visitLdcInsn(Object value) {
                                    lastString = value instanceof String str ? str : null;
                                }

                                @Override
                                public void visitInsn(int opcode) {
                                    if (opcode == Opcodes.ARETURN && lastString != null && !jar.containerModIds.contains(lastString)) jar.containerModIds.add(lastString);
                                }
                            };
                        }
                        if (!name.equals("<init>")) return null;
                        return new org.objectweb.asm.MethodVisitor(Opcodes.ASM9) {
                            String lastString;

                            @Override
                            public void visitLdcInsn(Object value) {
                                lastString = value instanceof String str ? str : null;
                            }

                            @Override
                            public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                                if (opcode == Opcodes.PUTFIELD && fname.equals("modId") && lastString != null && !jar.containerModIds.contains(lastString)) {
                                    jar.containerModIds.add(lastString);
                                }
                                lastString = null;
                            }

                            /** {@code MetadataCollection.from(...).getMetadataForId("<id>", null)}: CodeChickenCore's container takes its id from a ".info" file this way. */
                            @Override
                            public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean itf) {
                                if (mname.equals("getMetadataForId") && lastString != null && !jar.containerModIds.contains(lastString)) {
                                    jar.containerModIds.add(lastString);
                                }
                            }
                        };
                    }
                }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
        } catch (IOException | RuntimeException ignored) {
            // best effort: the dependency check only loses an id
        }
    }

    private static final java.util.regex.Pattern TOML_STRING = java.util.regex.Pattern.compile("^\\s*([A-Za-z]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");

    /**
     * A Forge 1.20.1 jar: {@code mods.toml} with {@code modLoader} {@code javafml}, {@code lowcodefml}, {@code kotlinforforge} or {@code kotori_scala} (the
     * Kotlin and Scala language providers have NeoForge 1.21.1 builds that keep these loader names; {@code scorge}, the Scala loader of Forge 1.16, is hosted by
     * the Java loader, ScorgeEntries1201) that depends on {@code minecraft} 1.20 / 1.20.1 and not
     * on NeoForge. Returns null for everything else (Forge mods of other versions, NeoForge 1.20.1 mods).
     */
    static LegacyJar inspectForge1201(ZipFile zip, Path path) throws IOException {
        return inspectForge1201(zip, path, "META-INF/mods.toml");
    }

    /** Native jars (neoforge.mods.toml) whose Minecraft range excludes 1.21.1 and that were left alone: listed in the report (the game rejects them). */
    private static final java.util.List<String> PINNED_NATIVE = new java.util.concurrent.CopyOnWriteArrayList<>();

    static java.util.List<String> pinnedNativeNotes() {
        return PINNED_NATIVE;
    }

    /** True when a Minecraft range contains a version of the Forge 1.16 to 1.19 lines (the ones a mods.toml jar of this layer can be). */
    static boolean pinsForge116To119(String mc) {
        for (int[] v : new int[][] {{1, 16, 5}, {1, 16, 1}, {1, 17, 1}, {1, 18, 2}, {1, 19, 2}, {1, 19, 4}}) if (rangeContains(mc, v)) return true;
        return false;
    }

    /**
     * A jar with {@code neoforge.mods.toml} whose {@code minecraft} dependency excludes 1.21.1 but names 1.20.x. With a {@code mods.toml} next to it, or without
     * any code (a data pack), it is a 1.20.1 jar for this layer; a NeoForge 1.20.2+ jar with code is left to the game and reported. A range that accepts
     * 1.21.1, or none, is a native mod.
     */
    /** Whether the jar's neoforge.mods.toml is a build template: its loader version or Minecraft range is still a {@code ${...}} placeholder. */
    static boolean unfilledNeoForgeToml(ZipFile zip) throws IOException {
        String neo;
        try (InputStream in = zip.getInputStream(zip.getEntry("META-INF/neoforge.mods.toml"))) {
            neo = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?s)'''.*?'''|\"\"\".*?\"\"\"", "\"\"");
        }
        var loader = java.util.regex.Pattern.compile("(?m)^\\s*loaderVersion\\s*=\\s*[\"']([^\"']*)[\"']").matcher(neo);
        String mc = dependencyRange(neo, "minecraft");
        return (loader.find() && loader.group(1).contains("${")) || (mc != null && mc.contains("${"));
    }

    /** Whether a class of the jar (outside META-INF) carries NeoForge's {@code @Mod} entry annotation. */
    private static boolean hasNeoForgeEntry(ZipFile zip) throws IOException {
        for (var en = zip.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement();
            if (!e.getName().endsWith(".class") || e.getName().startsWith("META-INF/")) continue;
            try (InputStream in = zip.getInputStream(e)) {
                if (new String(in.readAllBytes(), StandardCharsets.ISO_8859_1).contains("Lnet/neoforged/fml/common/Mod;")) return true;
            }
        }
        return false;
    }

    private static LegacyJar inspectPinnedNeoForgeToml(ZipFile zip, Path path) throws IOException {
        String neo;
        try (InputStream in = zip.getInputStream(zip.getEntry("META-INF/neoforge.mods.toml"))) {
            neo = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?s)'''.*?'''|\"\"\".*?\"\"\"", "\"\"");
        }
        String mc = dependencyRange(neo, "minecraft");
        // no Minecraft pin at all (a multi-loader jar whose NeoForge file is a template): decided by the code like the 1.21.1 case, see below
        if (mc == null || mc.isBlank()) {
            boolean forgeFile = zip.getEntry("META-INF/mods.toml") != null;
            return forgeFile ? inspectMislabelledForgeJar(zip, path, "(no minecraft pin)") : null;
        }
        if (rangeContains(mc, new int[] {1, 21, 1})) return inspectMislabelledForgeJar(zip, path, mc);
        if (!rangeContains(mc, new int[] {1, 20, 1}) && !rangeContains(mc, new int[] {1, 20})) {
            // a Forge 1.16 to 1.19 jar that ships its mods.toml a second time as neoforge.mods.toml (same text, an old Minecraft pin): NeoForge rejects
            // the copy, the Forge file is the jar's real metadata
            if (zip.getEntry("META-INF/mods.toml") != null && pinsForge116To119(mc)) {
                LegacyJar jar = inspectForge1201(zip, path);
                if (jar != null) {
                    jar.versionEvidence = "neoforge.mods.toml copies mods.toml (minecraft " + mc.strip() + "); " + jar.versionEvidence;
                    return jar;
                }
            }
            return null;
        }
        boolean forgeToml = zip.getEntry("META-INF/mods.toml") != null;
        boolean hasCode = false;
        for (var en = zip.entries(); en.hasMoreElements(); ) {
            String n = en.nextElement().getName();
            if (n.endsWith(".class") && !n.startsWith("META-INF/")) {
                hasCode = true;
                break;
            }
        }
        if (forgeToml || !hasCode) {
            LegacyJar jar = inspectForge1201(zip, path, forgeToml ? "META-INF/mods.toml" : "META-INF/neoforge.mods.toml");
            if (jar != null) {
                jar.versionEvidence = "neoforge.mods.toml pins minecraft " + mc + (forgeToml ? " (mods.toml present too)" : " (data pack)") + "; " + jar.versionEvidence;
                return jar;
            }
        }
        PINNED_NATIVE.add(path.getFileName() + ": neoforge.mods.toml pins minecraft " + mc + ", which excludes 1.21.1; NeoForge rejects or ignores it");
        return null;
    }

    private static final java.util.regex.Pattern SRG_MEMBER = java.util.regex.Pattern.compile("[mf]_\\d{4,}_");

    /**
     * A Forge 1.20.1 build that also carries a {@code neoforge.mods.toml} accepting 1.21.1 (Berezka API's Forge jar ships its NeoForge sibling's file): the
     * game loads it as a NeoForge mod and its SRG-named mixins and calls find nothing. Taken only on all three signs: {@code mods.toml} asks for 1.20.1
     * and not 1.21.1, classes name Minecraft members by SRG names, and the {@code @Mod} entry class is Forge's only (a jar built for both loaders has one
     * for each). When the neoforge file pins no Minecraft version at all, SRG names are not required (a jar compiled with Mojang names through a refmap has none):
     * the Forge entry class without any NeoForge entry class, plus references to {@code net.minecraftforge} (which 1.21.1 does not have), decide, and
     * {@code mods.toml} may not name another Minecraft version than 1.20.x.
     */
    private static LegacyJar inspectMislabelledForgeJar(ZipFile zip, Path path, String neoRange) throws IOException {
        var entry = zip.getEntry("META-INF/mods.toml");
        if (entry == null) return null;
        String forge;
        try (InputStream in = zip.getInputStream(entry)) {
            forge = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?s)'''.*?'''|\"\"\".*?\"\"\"", "\"\"");
        }
        String mc = dependencyRange(forge, "minecraft");
        boolean unpinned = neoRange.startsWith("(no minecraft pin)");
        if (mc == null ? !unpinned : (!rangeContains(mc, new int[] {1, 20, 1}) || rangeContains(mc, new int[] {1, 21, 1}))) return null;
        if (unpinned && lowerBoundMajor(dependencyRange(forge, "forge")) >= 48) return null; // Forge for 1.20.2 and later: not ours
        boolean srg = false, forgeEntry = false, forgeApi = false;
        for (var en = zip.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement();
            if (!e.getName().endsWith(".class") || e.getName().startsWith("META-INF/")) continue;
            String bytes;
            try (InputStream in = zip.getInputStream(e)) {
                bytes = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            }
            // a NeoForge entry class means the jar has code for that loader (NeoForge annotations on a few helper classes do not)
            if (bytes.contains("Lnet/neoforged/fml/common/Mod;")) return null;
            forgeEntry |= bytes.contains("Lnet/minecraftforge/fml/common/Mod;");
            srg |= bytes.contains("net/minecraft/") && SRG_MEMBER.matcher(bytes).find();
            forgeApi |= bytes.contains("net/minecraftforge/");
        }
        if (!forgeEntry || !(srg || (unpinned && forgeApi))) return null;
        LegacyJar jar = inspectForge1201(zip, path, "META-INF/mods.toml", unpinned ? "Forge entry class without a NeoForge one, no Minecraft pin in either toml" : null);
        if (jar != null && unpinned) {
            jar.versionEvidence = "Forge build (mods.toml" + (mc != null ? " depends on minecraft " + mc : "") + "; its neoforge.mods.toml pins no Minecraft version and no class has a NeoForge entry point); " + jar.versionEvidence;
        } else if (jar != null) {
            jar.versionEvidence = "Forge build with SRG names (mods.toml depends on minecraft " + mc + "); its neoforge.mods.toml claiming " + neoRange
                    + " does not match the code; " + jar.versionEvidence;
        }
        return jar;
    }

    static LegacyJar inspectForge1201(ZipFile zip, Path path, String tomlEntry) throws IOException {
        return inspectForge1201(zip, path, tomlEntry, null);
    }

    /** {@code fallbackEvidence}: what the caller already established when the toml itself names no version (null: then the jar is not taken). */
    static LegacyJar inspectForge1201(ZipFile zip, Path path, String tomlEntry, String fallbackEvidence) throws IOException {
        String text;
        try (InputStream in = zip.getInputStream(zip.getEntry(tomlEntry))) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        // multi-line strings (descriptions) can contain anything, including lines that look like tables or keys
        text = text.replaceAll("(?s)'''.*?'''|\"\"\".*?\"\"\"", "\"\"");
        String loader = null;
        String table = "";
        List<LegacyModDecl> mods = new ArrayList<>();
        LegacyModDecl current = null;
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.startsWith("#") || line.isEmpty()) continue;
            if (line.startsWith("[")) {
                table = line;
                current = null;
                if (line.startsWith("[[mods]]")) {
                    current = new LegacyModDecl();
                    mods.add(current);
                }
                continue;
            }
            var m = TOML_STRING.matcher(line);
            if (!m.find()) continue;
            String key = m.group(1), value = m.group(2) != null ? m.group(2) : m.group(3);
            if (table.isEmpty() && key.equals("modLoader")) loader = value;
            if (current != null) {
                switch (key) {
                    case "modId" -> current.legacyId = value;
                    case "displayName" -> current.name = value;
                    case "version" -> current.version = value;
                    case "description" -> current.description = value;
                    case "displayURL" -> current.url = value;
                    case "logoFile" -> current.logoFile = value;
                    case "credits" -> current.credits = value;
                    case "authors" -> current.authors.add(value);
                    default -> { }
                }
            }
        }
        if (mods.isEmpty()) {
            // inline form: mods = [ { modId = "x", version = "1", displayName = "X" } ]
            var inline = java.util.regex.Pattern.compile("\\{[^{}]*?modId\\s*=\\s*[\"']([^\"']+)[\"']([^{}]*)\\}").matcher(text);
            while (inline.find()) {
                LegacyModDecl d = new LegacyModDecl();
                d.legacyId = inline.group(1);
                var v = java.util.regex.Pattern.compile("version\\s*=\\s*[\"']([^\"']*)[\"']").matcher(inline.group(0));
                if (v.find()) d.version = v.group(1);
                var n = java.util.regex.Pattern.compile("displayName\\s*=\\s*[\"']([^\"']*)[\"']").matcher(inline.group(0));
                if (n.find()) d.name = n.group(1);
                mods.add(d);
            }
        }
        // Forge 1.20.1 dependency tables are separate TOML tables; preserve them for NeoForge mod dependency validation and ordering.
        // Some released mods (including AlienEvo) use a placeholder owner such as "examplemod" for a single-mod jar.
        readForge1201Dependencies(text, mods);
        if (loader == null || !java.util.Set.of("javafml", "lowcodefml", "kotlinforforge", "kotori_scala", "scorge").contains(loader) || mods.isEmpty() || mods.stream().anyMatch(d -> d.legacyId == null)) return null;
        String evidence = forge1201Evidence(zip, text, loader);
        if (evidence == null) evidence = fallbackEvidence;
        if (evidence == null) return null;
        LegacyJar jar = new LegacyJar(path);
        readManifest(zip, jar);
        jar.coreModClass = null;
        for (LegacyModDecl d : mods) {
            if (d.name == null) d.name = d.legacyId;
            if (d.version == null || d.version.isBlank()) d.version = "0.0.0-legacy";
            d.mainClass = "";
            jar.mods.add(d);
        }
        jar.version = LegacyVersion.V1_20_1;
        jar.versionEvidence = evidence;
        return jar;
    }

    /**
     * Preserve Forge 1.20.1 {@code [[dependencies.<modid>]]} declarations for NeoForge mod dependency validation and ordering.
     * A few single-mod jars copied the Forge template's {@code examplemod} table owner without changing it to
     * their actual mod id. In that unambiguous case, associate the dependency tables with the sole declared mod.
     */
    private static void readForge1201Dependencies(String text, List<LegacyModDecl> mods) {
        if (mods.isEmpty()) return;
        java.util.regex.Pattern table = java.util.regex.Pattern.compile(
                "(?ms)^\\s*\\[\\[dependencies\\.([^\\]]+)\\]\\]\\s*(.*?)(?=^\\s*\\[|\\z)");
        java.util.regex.Pattern mandatoryPattern = java.util.regex.Pattern.compile(
                "(?i)^\\s*mandatory\\s*=\\s*(true|false)\\s*(?:#.*)?$");
        Map<String, LegacyModDecl> byId = new HashMap<>();
        for (LegacyModDecl mod : mods) byId.put(mod.legacyId, mod);
        var blocks = table.matcher(text);
        while (blocks.find()) {
            String owner = blocks.group(1).trim();
            String modId = null;
            String ordering = "NONE";
            String versionRange = null;
            boolean mandatory = false;
            for (String raw : blocks.group(2).split("\\R")) {
                var string = TOML_STRING.matcher(raw);
                if (string.find()) {
                    String key = string.group(1);
                    String value = string.group(2) != null ? string.group(2) : string.group(3);
                    switch (key) {
                        case "modId" -> modId = value;
                        case "ordering" -> ordering = value;
                        case "versionRange" -> versionRange = value;
                        default -> { }
                    }
                } else {
                    var bool = mandatoryPattern.matcher(raw);
                    if (bool.find()) mandatory = Boolean.parseBoolean(bool.group(1));
                }
            }
            if (modId == null || modId.isBlank()) continue;
            LegacyModDecl declaration = byId.get(owner);
            if (declaration == null && mods.size() == 1) declaration = mods.get(0);
            if (declaration == null) continue; // ambiguous owner in a multi-mod jar: do not guess
            String order = switch (ordering.toUpperCase(java.util.Locale.ROOT)) {
                case "AFTER" -> "after";
                case "BEFORE" -> "before";
                default -> "none";
            };
            String dependency = (mandatory ? "required-" : "") + order + ":" + modId;
            if (versionRange != null && !versionRange.isBlank() && !versionRange.equals("*")) dependency += "@" + versionRange;
            declaration.dependencies = declaration.dependencies == null || declaration.dependencies.isBlank()
                    ? dependency : declaration.dependencies + ";" + dependency;
        }
    }

    private static final java.util.regex.Pattern RANGE = java.util.regex.Pattern.compile("([\\[(])\\s*([^,\\])\\s]*)\\s*(?:(,)\\s*([^,\\])\\s]*)\\s*)?([\\])])");

    /** Maven version range ({@code [1.20,1.21)}, {@code [1.20.1]}, {@code (,1.21)}, several joined by commas) contains {@code version}. */
    /** A {@code versionRange} that names no version: {@code "*"}, empty, or text that is neither a Maven range nor a bare version. */
    static boolean namesNoVersion(String spec) {
        String s = spec.strip();
        return !RANGE.matcher(s).find() && !s.matches("\\d+(\\.\\d+)*");
    }

    static boolean rangeContains(String spec, int[] version) {
        var m = RANGE.matcher(spec);
        boolean any = false;
        while (m.find()) {
            any = true;
            String lo = m.group(2), hi = m.group(3) == null ? lo : m.group(4);
            boolean loIncl = m.group(1).equals("["), hiIncl = m.group(5).equals("]");
            // one version without a comma is that version (Maven writes it [v]; Extreme Sound Muffler 1.19.2 wrote "[1.19.2)", which Forge accepted): a
            // bracket of the wrong kind made the range empty, and the jar was not seen as a 1.19.2 jar
            if (m.group(3) == null && !lo.isEmpty()) loIncl = hiIncl = true;
            boolean ok = true;
            if (!lo.isEmpty()) {
                int c = compareVersions(version, lo);
                ok = loIncl ? c >= 0 : c > 0;
            }
            if (ok && !hi.isEmpty()) {
                int c = compareVersions(version, hi);
                ok = hiIncl ? c <= 0 : c < 0;
            }
            if (ok) return true;
        }
        // a bare version ("1.20.1") is a soft requirement in Maven's syntax, which Forge accepted for any version: accept it when it is 1.20.x, and a bare
        // comma list without brackets ("1.19,1.20.1,", a malformed range Forge also accepted) when it names 1.20 or 1.20.1
        if (any) return false;
        for (String v : spec.split(",")) if (v.strip().matches("1\\.20(\\.[01])?")) return true;
        return false;
    }

    private static int compareVersions(int[] version, String other) {
        String[] parts = other.split("[.\\-]");
        for (int i = 0; i < Math.max(version.length, parts.length); i++) {
            int a = i < version.length ? version[i] : 0;
            int b = 0;
            if (i < parts.length) {
                try {
                    b = Integer.parseInt(parts[i].replaceAll("\\D.*$", ""));
                } catch (NumberFormatException e) {
                    b = 0;
                }
            }
            if (a != b) return Integer.compare(a, b);
        }
        return 0;
    }

    /** The version range a {@code [[dependencies.X]]} table gives for {@code modId}, or null. */
    static String dependencyRange(String text, String modId) {
        var sections = java.util.regex.Pattern.compile("(?ms)^\\s*\\[\\[([^]]+)]]\\s*(.*?)(?=^\\s*\\[|\\z)").matcher(text);
        while (sections.find()) {
            if (!sections.group(1).startsWith("dependencies.")) continue;
            String block = sections.group(2);
            if (!java.util.regex.Pattern.compile("(?m)^\\s*modId\\s*=\\s*[\"']" + java.util.regex.Pattern.quote(modId) + "[\"']\\h*(?:#.*)?$").matcher(block).find()) continue;
            var r = java.util.regex.Pattern.compile("(?m)^\\s*versionRange\\s*=\\s*[\"']([^\"']*)[\"']\\h*(?:#.*)?$").matcher(block);
            return r.find() ? r.group(1) : "";
        }
        return null;
    }

    /** The lower bound of the {@code forge} dependency range, else of {@code loaderVersion}; -1 when neither names one. */
    private static int forgeMajor(String text) {
        int forge = lowerBoundMajor(dependencyRange(text, "forge"));
        if (forge >= 0) return forge;
        var l = java.util.regex.Pattern.compile("(?m)^\\s*loaderVersion\\s*=\\s*[\"']([^\"']*)[\"']").matcher(text);
        return l.find() ? lowerBoundMajor(l.group(1)) : -1;
    }

    private static int lowerBoundMajor(String range) {
        var m = java.util.regex.Pattern.compile("[\\[(]\\s*(\\d+)").matcher(range == null ? "" : range);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /**
     * Why this {@code mods.toml} jar is for Minecraft 1.20.1, or null if it is not. In order: the declared {@code minecraft} range; the Forge version it
     * needs (46 is 1.20, 47 is 1.20.1, 48 and up are later versions); the data pack format (15 is 1.20 and 1.20.1). Many mods declare none of the first two,
     * and a range still written as a build placeholder ({@code ${minecraft_version_range}}) counts as none.
     */
    private static String forge1201Evidence(ZipFile zip, String text, String loader) throws IOException {
        String mc = dependencyRange(text, "minecraft");
        // a range left as the build's placeholder (${minecraft_version_range}: the jar was built without expanding it) declares nothing
        if (mc != null && mc.contains("${")) mc = null;
        // "*", an empty range, a build placeholder or no Maven range at all ("1.19,1.20.1,"): it names no version, so the Forge range and the jar decide.
        // A mods.toml that depends on neoforge instead (NeoForge 20.2 to 20.4, Minecraft 1.20.2+) is not taken on that basis.
        if (mc != null && namesNoVersion(mc)) {
            if (dependencyRange(text, "neoforge") != null) return null;
            mc = null;
        }
        if (mc != null) return rangeContains(mc, new int[] {1, 20, 1}) ? "mods.toml depends on minecraft " + mc : null;
        int forge = lowerBoundMajor(dependencyRange(text, "forge"));
        if (forge < 0) {
            var l = java.util.regex.Pattern.compile("(?m)^\\s*loaderVersion\\s*=\\s*[\"']([^\"']*)[\"']").matcher(text);
            forge = l.find() ? lowerBoundMajor(l.group(1)) : -1;
        }
        if (forge == 46 || forge == 47) return "mods.toml needs Forge " + forge + " (Minecraft 1.20.1)";
        if (forge >= 48) return null;
        boolean hasCode = false;
        for (var en = zip.entries(); en.hasMoreElements(); ) {
            String n = en.nextElement().getName();
            if (n.endsWith(".class") && !n.startsWith("META-INF/")) {
                hasCode = true;
                break;
            }
        }
        if (!hasCode) return "data-only mod (mods.toml, no code)";
        ZipEntry pack = zip.getEntry("pack.mcmeta");
        if (pack != null) {
            try (InputStream in = zip.getInputStream(pack)) {
                var f = java.util.regex.Pattern.compile("\"pack_format\"\\s*:\\s*(\\d+)").matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                if (f.find() && f.group(1).equals("15")) return "pack.mcmeta pack_format 15 (Minecraft 1.20.1)";
            }
        }
        // Forge 41 to 45 (1.19.x) or no Forge range at all: nothing in the jar says which version it is. A mods.toml jar on NeoForge 1.21.1 cannot load
        // as it is, so it is attempted as 1.20.1 (SRG names are mostly shared with 1.19.4/1.20) and the result is reported.
        if (forge >= 0) return "mods.toml needs Forge " + forge + "+, Minecraft version not declared (assumed 1.20.1)";
        return null;
    }

    /**
     * What tells Forge 1.6.4 code from 1.7.x code, both of which link against {@code cpw.mods.fml}: names that exist in only one of the two
     * (counted per class, with the first example kept for the report).
     */
    static final class Markers {
        // 1.6.4 only: Icon (1.7: IIcon), the IconRegister, the 1.6 packet and event APIs, the Forge classes 1.7 moved, the SRG ids of Block.blocksList / Item.itemsList
        private static final String[] V164 = {"net/minecraft/util/Icon", "net/minecraft/client/renderer/texture/IconRegister",
                "net/minecraft/network/packet/Packet250CustomPayload", "net/minecraft/network/packet/Packet",
                "cpw/mods/fml/common/Mod$PreInit", "cpw/mods/fml/common/Mod$Init", "cpw/mods/fml/common/Mod$PostInit",
                "cpw/mods/fml/common/Mod$ServerStarting", "cpw/mods/fml/common/Mod$ServerStopping",
                "cpw/mods/fml/common/network/NetworkMod", "cpw/mods/fml/common/network/IPacketHandler",
                "cpw/mods/fml/common/network/PacketDispatcher", "cpw/mods/fml/common/registry/TickRegistry", "cpw/mods/fml/common/ITickHandler",
                "net/minecraftforge/event/ForgeSubscribe", "net/minecraftforge/event/Event", "net/minecraftforge/common/Configuration",
                "net/minecraftforge/common/ForgeDirection", "net/minecraftforge/liquids/", "net/minecraft/item/EnumToolMaterial",
                "net/minecraft/block/StepSound", "net/minecraft/util/EnumMovingObjectType", "net/minecraft/world/EnumGameType",
                "field_71973_m", "field_77698_e"};
        // 1.7.x only: IIcon, Blocks/Items, the 1.7 event, packet (SimpleNetworkWrapper) and tick APIs
        private static final String[] V17 = {"net/minecraft/util/IIcon", "net/minecraft/client/renderer/texture/IIconRegister",
                "net/minecraft/init/Blocks", "net/minecraft/init/Items", "cpw/mods/fml/common/eventhandler/",
                "cpw/mods/fml/common/network/simpleimpl/", "cpw/mods/fml/common/gameevent/", "net/minecraftforge/common/util/",
                "net/minecraftforge/common/config/", "net/minecraft/util/ChatComponentText", "net/minecraft/block/Block$SoundType"};

        // 1.5.2 only (absent from 1.6.4; legacy/*/hierarchy.txt diff): the string-path texture API, the Forge classes 1.6 moved
        private static final String[] V152 = {"net/minecraft/client/renderer/RenderEngine", "net/minecraft/client/renderer/texture/TextureStitched",
                "net/minecraft/client/renderer/texture/Texture", "net/minecraft/client/texturepacks/", "net/minecraftforge/common/ISidedInventory",
                "net/minecraftforge/common/IThrowableEntity", "net/minecraftforge/common/IArmorTextureProvider", "net/minecraft/block/BlockCloth",
                "net/minecraftforge/client/event/TextureLoadEvent", "cpw/mods/fml/client/ITextureFX"};
        // 1.6 and later only (absent from 1.5.2): EntityLivingBase, attributes, the resource system, @EventHandler, the 1.6 blocks
        private static final String[] V16 = {"net/minecraft/entity/EntityLivingBase", "net/minecraft/entity/ai/attributes/", "net/minecraft/util/ResourceLocation",
                "net/minecraft/client/resources/", "cpw/mods/fml/common/Mod$EventHandler", "net/minecraft/client/renderer/texture/TextureManager",
                "net/minecraft/client/renderer/texture/TextureAtlasSprite", "net/minecraft/client/renderer/entity/RendererLivingEntity",
                "net/minecraft/client/entity/AbstractClientPlayer", "net/minecraft/entity/passive/EntityHorse", "net/minecraft/block/BlockColored",
                "net/minecraft/block/BlockRotatedPillar", "cpw/mods/fml/common/Optional"};

        // 1.4.7 only (absent from 1.5.2; legacy/*/hierarchy.txt diff): FML's texture-FX helpers, the dispenser hooks, the 1.4 minecart registry and special-spawn event
        private static final String[] V147 = {"cpw/mods/fml/client/FMLTextureFX", "cpw/mods/fml/client/SpriteHelper", "cpw/mods/fml/common/IDispenseHandler",
                "cpw/mods/fml/common/IDispenserHandler", "net/minecraftforge/common/MinecartRegistry",
                "net/minecraftforge/event/entity/living/LivingSpecialSpawnEvent"};
        // 1.5.2 and later only (absent from 1.4.7): Forge classes added in 1.5. (Packaged vanilla names do not tell: the last 1.4.7 builds of Forge, 6.6.2.5xx, already
        // compiled mods against MCP 7 package names, so 1.4.7 jars mix notch names with a few net/minecraft/world/World.)
        private static final String[] V152_ONLY = {"net/minecraftforge/common/BiomeDictionary", "net/minecraftforge/common/IExtendedEntityProperties",
                "net/minecraftforge/common/FakePlayer", "net/minecraftforge/client/event/TextureStitchEvent", "net/minecraftforge/client/event/RenderGameOverlayEvent",
                "net/minecraftforge/client/event/RenderLivingEvent", "net/minecraftforge/client/event/RenderPlayerEvent", "net/minecraftforge/client/model/",
                "net/minecraftforge/common/network/", "cpw/mods/fml/relauncher/IClassNameTransformer"};
        /** Classes the ModLoader emulation keeps in net.minecraft.src (default package in a reobfuscated jar); every other net/minecraft/src name is flat vanilla. */
        private static final java.util.Set<String> ML_NAMES = java.util.Set.of("BaseMod", "ModLoader", "MLProp", "ModTextureStatic", "ModTextureAnimation",
                "TradeEntry", "EntityRendererProxy", "FMLRenderAccessLibrary");

        int v164, v17, v152, v16, v147, v152only, flat;
        String example164, example17, example152, example16, example147, example152only, exampleFlat;

        /** True when {@code pool} references a vanilla class by its flat MCP 6.x name {@code net/minecraft/src/<Name>} (1.4.7). */
        private static String flatVanilla(String pool) {
            int from = 0;
            for (int i; (i = pool.indexOf("net/minecraft/src/", from)) >= 0; from = i + 1) {
                int start = i + "net/minecraft/src/".length();
                int end = start;
                while (end < pool.length() && Character.isJavaIdentifierPart(pool.charAt(end))) end++;
                String name = pool.substring(start, end);
                if (!name.isEmpty() && !ML_NAMES.contains(name)) return name;
            }
            return null;
        }

        /** True when {@code pool} (one name per line) holds {@code name} as a whole class or field name (or a package prefix when it ends with '/'). */
        private static boolean has(String pool, String name) {
            int from = 0;
            for (int i; (i = pool.indexOf(name, from)) >= 0; from = i + 1) {
                if (name.endsWith("/")) return true;
                int end = i + name.length();
                // class names sit inside descriptors ("(Lnet/minecraft/util/Icon;)V"); a bare member name needs a boundary before it too
                boolean before = name.indexOf('/') >= 0 || i == 0 || !Character.isJavaIdentifierPart(pool.charAt(i - 1));
                boolean after = end >= pool.length() || !Character.isJavaIdentifierPart(pool.charAt(end));
                if (before && after) return true;
            }
            return false;
        }

        void scan(String pool, String entry) {
            if (entry.startsWith("META-INF/")) return;
            for (String m : V164) {
                if (has(pool, m)) {
                    v164++;
                    if (example164 == null) example164 = m.replaceAll("^.*/", "");
                    break;
                }
            }
            for (String m : V152) {
                if (has(pool, m)) {
                    v152++;
                    if (example152 == null) example152 = m.replaceAll("/$", "").replaceAll("^.*/", "");
                    break;
                }
            }
            for (String m : V16) {
                if (has(pool, m)) {
                    v16++;
                    if (example16 == null) example16 = m.replaceAll("/$", "").replaceAll("^.*/", "");
                    break;
                }
            }
            for (String m : V17) {
                if (has(pool, m)) {
                    v17++;
                    if (example17 == null) example17 = m.replaceAll("^.*/", "");
                    break;
                }
            }
            for (String m : V147) {
                if (has(pool, m)) {
                    v147++;
                    if (example147 == null) example147 = m.replaceAll("^.*/", "");
                    break;
                }
            }
            for (String m : V152_ONLY) {
                if (has(pool, m)) {
                    v152only++;
                    if (example152only == null) example152only = m.replaceAll("/$", "").replaceAll("^.*/", "");
                    break;
                }
            }
            String flatName = flatVanilla(pool);
            if (flatName != null) {
                flat++;
                if (exampleFlat == null) exampleFlat = flatName;
            }
        }
    }

    /** True when a mod of the jar declares {@code acceptedMinecraftVersions} (or mcmod.info {@code mcversion}) of {@code version}. */
    private static boolean declaresVersion(LegacyJar jar, Map<String, JsonObject> infos, LegacyVersion version) {
        for (LegacyModDecl decl : jar.mods) {
            if (LegacyVersion.fromMinecraftVersion(decl.acceptedMinecraftVersions) == version) return true;
        }
        for (JsonObject info : infos.values()) {
            if (info.has("mcversion") && LegacyVersion.fromMinecraftVersion(info.get("mcversion").getAsString()) == version) return true;
        }
        return false;
    }

    /** The family of a jar that links against {@code cpw.mods.fml}: 1.5.2, 1.6.4 or 1.7.x (1.7.10 shim). */
    private static LegacyVersion chooseCpw(ZipFile zip, LegacyJar jar, Map<String, JsonObject> infos, int refs17, Markers markers) {
        if (markers.v164 > 0 && markers.v17 == 0 && markers.v152 > 0 && markers.v16 == 0) {
            jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes) and uses 1.5.2-only API (" + markers.v152 + " classes, e.g. " + markers.example152 + ")";
            return LegacyVersion.V1_5_2;
        }
        if (markers.v164 > 0 && markers.v17 == 0) {
            // the 1.6.4 markers (Icon, @PreInit, ForgeSubscribe...) exist in 1.5.2 as well: with neither side's own API present, the declared version decides
            // (a jar that also carries 1.6 API, like Immibis Core's texture switch, still is a 1.5.2 jar when it declares 1.5.2 and uses 1.5.2-only API)
            if ((markers.v16 == 0 || markers.v152 > 0) && declaresVersion(jar, infos, LegacyVersion.V1_5_2)) {
                jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes), 1.5.2 declared";
                return LegacyVersion.V1_5_2;
            }
            // nothing declared: a file name naming 1.5.2 (and no 1.6-only API) is the last hint
            if (markers.v16 == 0 && jar.fileName().matches("(?i).*(1\\.5\\.2|mc15x).*")) {
                jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes), file name says 1.5.2";
                return LegacyVersion.V1_5_2;
            }
            jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes) and uses 1.6.4-only API (" + markers.v164 + " classes, e.g. " + markers.example164 + ")";
            return LegacyVersion.V1_6_4;
        }
        if (markers.v164 == 0 && markers.v17 == 0) {
            // nothing in the code tells them apart: the declared Minecraft version does
            if (declaresVersion(jar, infos, LegacyVersion.V1_5_2)) {
                jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes), 1.5.2 declared";
                return LegacyVersion.V1_5_2;
            }
            if (markers.v16 == 0 && jar.fileName().matches("(?i).*(1\\.5\\.2|mc15x).*")) {
                jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes), file name says 1.5.2";
                return LegacyVersion.V1_5_2;
            }
            for (LegacyModDecl decl : jar.mods) {
                if (LegacyVersion.fromMinecraftVersion(decl.acceptedMinecraftVersions) == LegacyVersion.V1_6_4) {
                    jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes), @Mod(acceptedMinecraftVersions=" + decl.acceptedMinecraftVersions + ")";
                    return LegacyVersion.V1_6_4;
                }
            }
            for (JsonObject info : infos.values()) {
                if (info.has("mcversion") && LegacyVersion.fromMinecraftVersion(info.get("mcversion").getAsString()) == LegacyVersion.V1_6_4) {
                    jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes), mcmod.info mcversion=" + info.get("mcversion").getAsString();
                    return LegacyVersion.V1_6_4;
                }
            }
            // a jar that names Minecraft by obfuscated (notch) names cannot be 1.7.x: the obfuscation that fits is the version (Advanced Survival declares nothing)
            double[] fp = NotchFingerprint.scores(zip);
            if (fp != null && fp[2] >= 0.6 && fp[2] > fp[1] + 0.15) {
                jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes), obfuscated names match Minecraft 1.6.4 (" + Math.round(fp[2] * 100) + "% of the member references)";
                return LegacyVersion.V1_6_4;
            }
        }
        jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes)"
                + (markers.v17 > 0 ? ", 1.7-only API (" + markers.v17 + " classes, e.g. " + markers.example17 + ")" : "");
        return LegacyVersion.V1_7_10;
    }

    /**
     * Forge 1.4.7: told from 1.5.2 and later by what it does not have. 1.4.x mods name Minecraft by obfuscated (notch) names, or by the flat
     * {@code net/minecraft/src/<Name>} of MCP 6.x; none of the packaged vanilla names, 1.5 Forge classes or 1.6/1.7 markers appear. Positive evidence, in order:
     * flat names, a 1.4.7-only FML/Forge class, the notch fingerprint (member references that resolve against the 1.4.7 table but not the 1.5.2/1.6.4 ones),
     * the declared Minecraft version. Returns null when the jar is not 1.4.7 (or nothing says so), leaving the other versions' detection untouched.
     */
    static final String OTHER_VERSION_REASON = "built for another Minecraft version (likely 1.6.2/1.6.3 or other): its obfuscated names match none of 1.4.7, 1.5.2 or 1.6.4";

    /** True when a jar with enough obfuscated member references (the scores exist) fits none of the three supported obfuscations (every one under 0.5; real matches score 0.66 and up, 1.6.2 jars 0.24-0.39). */
    static boolean otherVersionScores(double[] score) {
        return score != null && score[0] < 0.5 && score[1] < 0.5 && score[2] < 0.5;
    }

    private static LegacyVersion choose147(ZipFile zip, LegacyJar jar, Map<String, JsonObject> infos, int refs17, Markers markers, boolean modLoader) {
        if (markers.v17 > 0) return null;
        // the notch fingerprint is the strongest evidence, so it comes first and overrides the 1.5.2/1.6 markers (1.4.7 jars use @PreInit, ISidedInventory...)
        boolean candidate = refs17 > 0 || modLoader;
        double[] score = candidate ? NotchFingerprint.scores(zip) : null;
        if (score != null && score[0] >= 0.6 && score[0] > score[1] + 0.15 && score[0] > score[2] + 0.15) {
            jar.versionEvidence = "obfuscated names match Minecraft 1.4.7 (" + Math.round(score[0] * 100) + "% of the member references; 1.5.2 " + Math.round(score[1] * 100)
                    + "%, 1.6.4 " + Math.round(score[2] * 100) + "%)";
            return LegacyVersion.V1_4_7;
        }
        // an older or newer version's obfuscation clearly fits better (a 1.5.2 ModLoader mod can name flat net/minecraft/src classes as well)
        if (score != null && (score[1] >= 0.6 || score[2] >= 0.6) && Math.max(score[1], score[2]) > score[0] + 0.15) return null;
        if (markers.v16 > 0 || markers.v152only > 0) return null;
        if (markers.flat > 0) {
            jar.versionEvidence = "names Minecraft classes by their flat MCP 6.x names (net/minecraft/src/" + markers.exampleFlat + ")";
            return LegacyVersion.V1_4_7;
        }
        if (markers.v147 > 0) {
            jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes) and uses 1.4.7-only API (" + markers.v147 + " classes, e.g. " + markers.example147 + ")";
            return LegacyVersion.V1_4_7;
        }
        if (!candidate) return null;
        if (declaresVersion(jar, infos, LegacyVersion.V1_4_7)) {
            jar.versionEvidence = "1.4.x declared" + (modLoader ? " (ModLoader mod)" : "");
            return LegacyVersion.V1_4_7;
        }
        // tiny jars give the fingerprint too little to count: their file name (BiblioCraft-1.4.7.zip, PonySocks147.jar, ...MC1.4...) is the last hint
        String fileName = jar.path.getFileName().toString().toLowerCase();
        if (java.util.regex.Pattern.compile("(^|[^0-9.])1\\.4\\.[67]([^0-9]|$)|mc1\\.4|[a-z]147([^0-9]|$)").matcher(fileName).find()) {
            jar.versionEvidence = "links against cpw.mods.fml (" + refs17 + " classes), file name names Minecraft 1.4";
            return LegacyVersion.V1_4_7;
        }
        if (modLoader && refs17 == 0) {
            // BaseMod exists up to 1.5.2; without any other evidence a bare ModLoader mod is taken for the oldest supported version
            // ... unless its obfuscated names fit none of the supported versions (a 1.6.2/1.6.3 jar): then it is reported, not guessed. Only here: Minecraft 1.2.5 and Beta jars were
            // decided before this point (they never reach it), and a jar with any other evidence (declared version, markers, file name) keeps its version.
            if (jar.sourceVersion == null && otherVersionScores(score)) jar.otherVersionReason = OTHER_VERSION_REASON;
            jar.versionEvidence = "ModLoader mod (extends BaseMod), no version evidence: taken for 1.4.7";
            return LegacyVersion.V1_4_7;
        }
        return null;
    }

    /**
     * Which version's obfuscation a notch-named jar was built against: the share of its member references (to default-package owners the jar does not define)
     * that resolve in the notch table of 1.4.7, 1.5.2 and 1.6.4 respectively ({@code legacy/<id>/notch.txt}, same owner, name and descriptor). The obfuscation
     * is re-randomized with every Minecraft release, so only the right version matches more than a few percent.
     */
    static final class NotchFingerprint {
        private NotchFingerprint() {}

        /** {1.4.7, 1.5.2, 1.6.4} match ratios, or null when the jar has too few member references into obfuscated classes to say. */
        static double[] scores(ZipFile zip) {
            java.util.Set<String> own = new java.util.HashSet<>();
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.endsWith(".class")) own.add(n.substring(0, n.length() - 6));
            }
            dev.modding.legacyconnector.loader.mapping.NotchNames[] tables = {
                    dev.modding.legacyconnector.loader.mapping.NotchNames.get("1.4.7"),
                    dev.modding.legacyconnector.loader.mapping.NotchNames.get("1.5.2"),
                    dev.modding.legacyconnector.loader.mapping.NotchNames.get("1.6.4")};
            int[] hits = new int[3];
            int[] total = {0};
            en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry entry = en.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".class") || entry.getName().startsWith("META-INF/versions/")) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                        @Override
                        public org.objectweb.asm.MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                            return new org.objectweb.asm.MethodVisitor(Opcodes.ASM9) {
                                @Override
                                public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean itf) {
                                    count(owner, mname, mdesc, false);
                                }

                                @Override
                                public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                                    count(owner, fname, fdesc, true);
                                }

                                private void count(String owner, String mname, String mdesc, boolean field) {
                                    // only members whose name is itself obfuscated tell the versions apart ("a", "b"... or "func_" free names of 1-3 letters)
                                    if (owner.indexOf('/') >= 0 || own.contains(owner) || mname.length() > 3 || mname.startsWith("<")) return;
                                    total[0]++;
                                    for (int v = 0; v < 3; v++) {
                                        String r = field ? tables[v].field(owner, mname, null) : tables[v].method(owner, mname, mdesc, null);
                                        if (r != null) hits[v]++;
                                    }
                                }
                            };
                        }
                    }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                } catch (IOException | RuntimeException e) {
                    // an unreadable class does not count
                }
            }
            if (total[0] < 15) return null;
            return new double[] {hits[0] / (double) total[0], hits[1] / (double) total[0], hits[2] / (double) total[0]};
        }
    }

    private static LegacyVersion chooseVersion(ZipFile zip, LegacyJar jar, Map<String, JsonObject> infos, int refs17, int refs112, Markers markers, boolean modLoader) {
        // 0. Forge 1.4.7 / ModLoader: decided on what it lacks (see choose147); leaves the other versions as they were
        if (refs112 == 0) {
            LegacyVersion v147 = choose147(zip, jar, infos, refs17, markers, modLoader);
            if (v147 != null) return v147;
        }
        // 1. The package the code actually links against is the most reliable signal.
        if (refs17 > 0 && refs112 == 0) return chooseCpw(zip, jar, infos, refs17, markers);
        if (refs112 > 0 && refs17 == 0) {
            jar.versionEvidence = "links against net.minecraftforge.fml (" + refs112 + " classes)";
            return LegacyVersion.V1_12_2;
        }
        // 2. Declared versions.
        for (LegacyModDecl decl : jar.mods) {
            LegacyVersion v = LegacyVersion.fromMinecraftVersion(decl.acceptedMinecraftVersions);
            if (v != null) {
                jar.versionEvidence = "@Mod(acceptedMinecraftVersions=" + decl.acceptedMinecraftVersions + ")";
                return v;
            }
        }
        for (JsonObject info : infos.values()) {
            if (info.has("mcversion")) {
                LegacyVersion v = LegacyVersion.fromMinecraftVersion(info.get("mcversion").getAsString());
                if (v != null) {
                    jar.versionEvidence = "mcmod.info mcversion=" + info.get("mcversion").getAsString();
                    return v;
                }
            }
        }
        if (refs17 > 0 || refs112 > 0) {
            if (refs17 == refs112 && dev.modding.legacyconnector.loader.transform.compat.SerializationIsBadFamily1122.matches(jar)) {
                jar.versionEvidence = "audited dual-FML core plugin in the 1.12.2 folder";
                return LegacyVersion.V1_12_2;
            }
            jar.versionEvidence = "mixed FML references, majority wins";
            return refs17 >= refs112 ? LegacyVersion.V1_7_10 : LegacyVersion.V1_12_2;
        }
        if (modLoader && refs17 == 0 && refs112 == 0) {
            // a bare ModLoader mod (BaseMod subclass, no FML, no mcmod.info) that choose147 rejected because another version's notch names fit better
            double[] fp = NotchFingerprint.scores(zip);
            if (fp != null && fp[1] >= 0.6 && fp[1] > fp[2] + 0.15) {
                jar.versionEvidence = "ModLoader mod, obfuscated names match Minecraft 1.5.2 (" + Math.round(fp[1] * 100) + "% of the member references)";
                return LegacyVersion.V1_5_2;
            }
            if (fp != null && fp[2] >= 0.6 && fp[2] > fp[1] + 0.15) {
                jar.versionEvidence = "ModLoader mod, obfuscated names match Minecraft 1.6.4 (" + Math.round(fp[2] * 100) + "% of the member references)";
                return LegacyVersion.V1_6_4;
            }
        }
        return null;
    }

    private static final java.util.regex.Pattern DECOY_MC_RANGE = java.util.regex.Pattern.compile(
            "modId\\s*=\\s*[\"']minecraft[\"'][^\\[]*?versionRange\\s*=\\s*[\"']\\[1\\.([0-9]|1[0-2])(\\.[0-9]+)?\\][\"']", java.util.regex.Pattern.DOTALL);

    /** A mods.toml that only exists to stop modern loaders: it pins {@code minecraft} to one pre-1.13 version and the jar also carries an {@code mcmod.info}. */
    static boolean decoyModsToml(ZipFile zip) throws IOException {
        ZipEntry toml = zip.getEntry("META-INF/mods.toml");
        if (toml == null || zip.getEntry("mcmod.info") == null || zip.getEntry("META-INF/neoforge.mods.toml") != null || zip.getEntry("fabric.mod.json") != null) return false;
        try (InputStream in = zip.getInputStream(toml)) {
            return DECOY_MC_RANGE.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8)).find();
        }
    }

    /**
     * True when {@code META-INF/mods.toml} explicitly targets modern Forge 1.20.x (Forge >= 46, javafml loaderVersion >= 46,
     * or a minecraft version range covering 1.20.1 without matching 1.19.2 / pre-1.13). Ensures native ATM9 / 1.20.1 jars are
     * never misclassified as legacy jars even if they carry auxiliary manifest attributes or multi-release classes.
     */
    static boolean pinsModernForge1201(ZipFile zip) throws IOException {
        ZipEntry toml = zip.getEntry("META-INF/mods.toml");
        if (toml == null) return false;
        String text;
        try (InputStream in = zip.getInputStream(toml)) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?s)'''.*?'''|\"\"\".*?\"\"\"", "\"\"");
        }
        String forge = dependencyRange(text, "forge");
        if (forge != null && lowerBoundMajor(forge) >= 46) return true;
        if (isJavaFmlToml(text) && loaderLowerBound(text) >= 46) return true;
        String mc = dependencyRange(text, "minecraft");
        if (mc != null && !mc.contains("${") && !namesNoVersion(mc)
                && rangeContains(mc, new int[] {1, 20, 1})
                && !rangeContains(mc, new int[] {1, 19, 2})
                && !rangeContains(mc, new int[] {1, 12, 2})) {
            return true;
        }
        return false;
    }

    private static boolean isJavaFmlToml(String toml) {
        var m = java.util.regex.Pattern.compile("(?m)^\\s*modLoader\\s*=\\s*[\"']([^\"']+)[\"']").matcher(toml);
        return !m.find() || "javafml".equals(m.group(1).strip());
    }

    /** The lower bound of {@code loaderVersion} in a mods.toml ("[28,)" is 28), or -1. Forge 1.20.1 is loader 47. */
    static int loaderLowerBound(String toml) {
        var m = java.util.regex.Pattern.compile("(?m)^\\s*loaderVersion\\s*=\\s*[\"']\\s*[\\[(]\\s*(\\d+)").matcher(toml);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /**
     * A 1.12.2 jar carrying a mods.toml written for an older Forge (a 1.14-1.19 template or a dual build: loader 28, 33; Mouse Tweaks,
     * Mixin Compatibility, Botania Needs It): the toml cannot be a Forge 1.20.1 one (loaderVersion below 47, its minecraft range, if any,
     * is not one made for 1.20) and the code is a 1.12 mod ({@code @Mod(modid = ...)}, no 1.13+ lifecycle API). Read as 1.20.1, its 1.12 {@code @Mod}
     * became a NeoForge one without a value and the game did not start. Nothing else in the jar may speak against the 1.12 reading: the toml
     * names one mod, any minecraft dependency is that mod's own, a 1.12 {@code @Mod} has that id and accepts 1.12.2, and the mod's
     * mcmod.info entry, if there is one, is for 1.12.2.
     */
    /**
     * One jar for several Minecraft versions (a mod's single Forge build: an mcmod.info and an FML core plugin for 1.8-1.12, a mods.toml for
     * Forge 25+ with no Minecraft range). Its mods.toml was written for the Forge of 1.13-1.16, not for 1.20.1, so the jar is the legacy mod it also is:
     * read as a 1.20.1 mod it kept its stand-ins for vanilla classes in net.minecraft packages (which split the game's module) and its modern
     * Forge JS coremods. A Minecraft range that includes 1.20.1, or a Forge range from 1.20's (47) up, keeps it a 1.20.1 mod.
     */
    static boolean universalLegacyJar(ZipFile zip) throws IOException {
        ZipEntry toml = zip.getEntry("META-INF/mods.toml");
        if (toml == null || zip.getEntry("mcmod.info") == null || zip.getEntry("META-INF/neoforge.mods.toml") != null
                || zip.getEntry("fabric.mod.json") != null || zip.getEntry("quilt.mod.json") != null) return false;
        String text;
        try (InputStream in = zip.getInputStream(toml)) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (!isJavaFmlToml(text)) return false;
        int loader = loaderLowerBound(text);
        if (loader < 0 || loader >= 47) return false;
        String mc = dependencyRange(text, "minecraft");
        // a jar that pins a Minecraft version says which version it is for (decided by the other checks); this one names none
        if (mc != null) return false;
        String forge = dependencyRange(text, "forge");
        if (forge != null && lowerBoundMajor(forge) >= 47) return false;
        if (legacyCorePlugin(zip)) return true;
        for (var entries = zip.entries(); entries.hasMoreElements(); ) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory() || !entry.getName().endsWith(".class") || entry.getName().startsWith("META-INF/versions/")) continue;
            try (InputStream in = zip.getInputStream(entry)) {
                ClassReader reader = new ClassReader(in.readAllBytes());
                if (!constantPoolText(reader).contains(MOD_1_12)) continue;
                boolean[] modid = {false};
                reader.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        if (!descriptor.equals(MOD_1_12)) return null;
                        return new AnnotationVisitor(Opcodes.ASM9) {
                            @Override public void visit(String name, Object value) {
                                if ("modid".equals(name)) modid[0] = true;
                            }
                        };
                    }
                }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                if (modid[0]) return true;
            } catch (RuntimeException e) {
                // an unreadable class decides nothing
            }
        }
        return false;
    }

    static boolean staleForgeModsToml(ZipFile zip) throws IOException {
        return staleForgeModsToml(zip, null);
    }

    static boolean staleForgeModsToml(ZipFile zip, Path path) throws IOException {
        ZipEntry toml = zip.getEntry("META-INF/mods.toml");
        if (toml == null || zip.getEntry("META-INF/neoforge.mods.toml") != null || zip.getEntry("fabric.mod.json") != null
                || zip.getEntry("quilt.mod.json") != null) return false;
        String text;
        try (InputStream in = zip.getInputStream(toml)) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (!isJavaFmlToml(text)) return false;
        int loader = loaderLowerBound(text);
        if (loader < 0 || loader >= 47) return false;
        String tomlId = null;
        var idPattern = java.util.regex.Pattern.compile("(?m)^\\s*modId\\s*=\\s*[\"']([^\"']+)[\"']");
        int minecraftDeps = 0;
        for (String block : text.split("(?m)^\\s*\\[\\[")) {
            if (block.startsWith("mods]]")) {
                var id = idPattern.matcher(block);
                if (!id.find() || tomlId != null) return false; // no id, or several mods: not one 1.12 mod's leftover
                tomlId = id.group(1);
            } else if (block.startsWith("dependencies.")) {
                int end = block.indexOf("]]");
                if (end < 0) return false;
                var id = idPattern.matcher(block);
                if (!id.find() || !"minecraft".equals(id.group(1))) continue;
                // the minecraft dependency must be the one mod's own, and there must be one
                if (++minecraftDeps > 1 || tomlId == null || !tomlId.equals(block.substring("dependencies.".length(), end))) return false;
            }
        }
        if (tomlId == null) return false;
        String mc = dependencyRange(text, "minecraft");
        // a range made for 1.20 ([1.20,1.21)) speaks for a 1.20.1 toml; an open one from an older template ([1.14.4,)) does not
        if (mc != null && rangeContains(mc, new int[] {1, 20, 1}) && !rangeContains(mc, new int[] {1, 19, 2})) return false;
        boolean legacyMod = false;
        for (var entries = zip.entries(); entries.hasMoreElements(); ) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory() || !entry.getName().endsWith(".class") || entry.getName().startsWith("META-INF/versions/")) continue;
            try (InputStream in = zip.getInputStream(entry)) {
                ClassReader reader = new ClassReader(in.readAllBytes());
                String pool = constantPoolText(reader);
                if (pool.contains("net/minecraftforge/fml/javafmlmod/") || pool.contains("net/minecraftforge/fml/event/lifecycle/")
                        || pool.contains("net/minecraftforge/fml/ModLoadingContext")) return false;
                if (!pool.contains(MOD_1_12)) continue;
                boolean[] keys = {false, false}; // modid, value
                reader.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        if (!descriptor.equals(MOD_1_12)) return null;
                        return new AnnotationVisitor(Opcodes.ASM9) {
                            @Override public void visit(String name, Object value) {
                                if ("modid".equals(name)) keys[0] = true;
                                if ("value".equals(name)) keys[1] = true;
                            }
                        };
                    }
                }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                if (keys[1]) return false; // a 1.13+ @Mod("id")
                if (!keys[0]) continue;
                LegacyModDecl decl = readModAnnotation(reader);
                if (decl == null || !tomlId.equals(decl.legacyId)) continue;
                // a range the 1.12 @Mod declares must accept 1.12.2
                if (decl.acceptedMinecraftVersions != null && !decl.acceptedMinecraftVersions.isBlank() && !unfilledPlaceholder(decl.acceptedMinecraftVersions)
                        && !decl.acceptedMinecraftVersions.equals("1.12.2") && !rangeContains(decl.acceptedMinecraftVersions, new int[] {1, 12, 2})) return false;
                legacyMod = true;
            } catch (RuntimeException e) {
                return false;
            }
        }
        if (!legacyMod) return false;
        // the mod's mcmod.info entry, if any, must be for 1.12.2
        if (zip.getEntry("mcmod.info") != null) {
            Map<String, JsonObject> info = readMcModInfo(zip, new LegacyJar(path != null ? path : Path.of(zip.getName())));
            JsonObject item = info.get(tomlId);
            String version = item == null ? null : str(item, "mcversion", null);
            if (version != null && !version.isBlank() && !unfilledPlaceholder(version) && !version.startsWith("1.12")) return false;
        }
        return true;
    }

    /**
     * A build-template value the mod's build never filled in ({@code "${mcversion}"}): it names no version, so it counts as absent (MixinCompat
     * 0.8 ships {@code "mcversion": "${mcversion}"} beside Forge's example mods.toml; read as a version it made the jar a modern mod).
     */
    static boolean unfilledPlaceholder(String value) {
        return value.contains("${");
    }

    /** A pre-1.13 FML mod may include an early template TOML even though its actual entrypoint and mcmod.info
     * identify the same 1.12.2 mod. Require corroborating legacy evidence before disregarding the TOML. */
    static boolean mismatchedEarlyModsToml(ZipFile zip, Path path) throws IOException {
        ZipEntry toml = zip.getEntry("META-INF/mods.toml");
        if (toml == null || zip.getEntry("mcmod.info") == null || zip.getEntry("META-INF/neoforge.mods.toml") != null
                || zip.getEntry("fabric.mod.json") != null || zip.getEntry("quilt.mod.json") != null) return false;
        String metadata;
        try (InputStream in = zip.getInputStream(toml)) {
            metadata = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String tomlId = null;
        String minecraftRange = null;
        String dependencyOwner = null;
        var idPattern = java.util.regex.Pattern.compile("(?m)^\\s*modId\\s*=\\s*[\"']([^\"']+)[\"']");
        for (String block : metadata.split("(?m)^\\s*\\[\\[")) {
            if (block.startsWith("mods]]")) {
                var id = idPattern.matcher(block);
                if (!id.find() || tomlId != null) return false; // ambiguous multi-mod metadata
                tomlId = id.group(1);
            } else if (block.startsWith("dependencies.")) {
                var end = block.indexOf("]]");
                if (end < 0) return false;
                var id = idPattern.matcher(block);
                if (!id.find() || !"minecraft".equals(id.group(1))) continue;
                if (minecraftRange != null) return false;
                var version = java.util.regex.Pattern.compile("(?m)^\\s*versionRange\\s*=\\s*[\"']([^\"']*)[\"']").matcher(block);
                if (!version.find()) return false;
                minecraftRange = version.group(1);
                dependencyOwner = block.substring("dependencies.".length(), end);
            }
        }
        // Old jars sometimes ship an early template with no Minecraft dependency at all.
        // A declared modern range remains authoritative; only an absent range or the known
        // 1.13 template can be overridden by the corroborating 1.12 evidence below.
        if (tomlId == null || (minecraftRange != null && (!tomlId.equals(dependencyOwner)
                || !minecraftRange.matches("\\[1\\.13(?:\\.\\d+)?\\]")))) return false;
        Map<String, JsonObject> info = readMcModInfo(zip, new LegacyJar(path));
        boolean foundLegacy = false;
        for (var entries = zip.entries(); entries.hasMoreElements();) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory() || !entry.getName().endsWith(".class") || entry.getName().startsWith("META-INF/versions/")) continue;
            try (InputStream in = zip.getInputStream(entry)) {
                ClassReader reader = new ClassReader(in.readAllBytes());
                String pool = constantPoolText(reader);
                // A genuinely modern entrypoint or lifecycle API may coexist with a 1.12 entrypoint.
                // Such a dual-version jar belongs to the TOML loader, never to the legacy lane.
                if (pool.contains("net/minecraftforge/fml/javafmlmod/")
                        || pool.contains("net/minecraftforge/fml/event/lifecycle/")
                        || pool.contains("net/minecraftforge/fml/ModLoadingContext")) return false;
                if (!pool.contains(MOD_1_12)) continue;
                boolean[] modernMod = {false};
                reader.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        if (!descriptor.equals(MOD_1_12)) return null;
                        return new AnnotationVisitor(Opcodes.ASM9) {
                            @Override public void visit(String name, Object value) {
                                if ("value".equals(name) && value instanceof String s && !s.isBlank()) modernMod[0] = true;
                            }
                        };
                    }
                }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                if (modernMod[0]) return false;
                if (minecraftRange == null && !pool.contains("net/minecraftforge/fml/common/event/FML")) continue;
                LegacyModDecl decl = readModAnnotation(reader);
                if (decl == null || decl.legacyId == null || decl.acceptedMinecraftVersions == null
                        || !(decl.acceptedMinecraftVersions.equals("1.12.2")
                                || rangeContains(decl.acceptedMinecraftVersions, new int[] {1, 12, 2}))) continue;
                if (!tomlId.equals(decl.legacyId)) continue;
                JsonObject item = info.get(decl.legacyId);
                if (item == null || !"1.12.2".equals(str(item, "mcversion", null))) continue;
                foundLegacy = true;
            } catch (RuntimeException ignored) {
                // Do not classify a jar we cannot inspect safely.
                return false;
            }
        }
        return foundLegacy;
    }

    /**
     * A 1.7.x jar built from a 1.14+ template keeps the example {@code mods.toml} next to its {@code mcmod.info} (Overloaded Armor Bar 1.7.10): no
     * {@code minecraft} dependency in it, FML code of the 1.7 package and none of the 1.12+ one. Such a jar is a legacy mod, not a Forge 1.20.1 one.
     */
    static boolean strayTemplateModsToml(ZipFile zip) throws IOException {
        ZipEntry toml = zip.getEntry("META-INF/mods.toml");
        if (toml == null || zip.getEntry("mcmod.info") == null || zip.getEntry("META-INF/neoforge.mods.toml") != null || zip.getEntry("fabric.mod.json") != null) return false;
        try (InputStream in = zip.getInputStream(toml)) {
            if (dependencyRange(new String(in.readAllBytes(), StandardCharsets.UTF_8), "minecraft") != null) return false;
        }
        boolean fml17 = false;
        byte[] a = "cpw/mods/fml/".getBytes(StandardCharsets.ISO_8859_1), b = "net/minecraftforge/fml/".getBytes(StandardCharsets.ISO_8859_1);
        for (var en = zip.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory() || !e.getName().endsWith(".class") || e.getName().startsWith("META-INF/versions/")) continue;
            String text;
            try (InputStream in = zip.getInputStream(e)) {
                text = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            }
            if (text.contains(new String(b, StandardCharsets.ISO_8859_1))) return false;
            if (text.contains(new String(a, StandardCharsets.ISO_8859_1))) fml17 = true;
        }
        return fml17;
    }

    private static boolean legacyCorePlugin(ZipFile zip) throws IOException {
        ZipEntry manifest = zip.getEntry(JarFile.MANIFEST_NAME);
        if (manifest == null) return false;
        try (InputStream in = zip.getInputStream(manifest)) {
            return new Manifest(in).getMainAttributes().getValue("FMLCorePlugin") != null;
        }
    }

    /** NeoForge's own FML service files: a jar that registers one is a NeoForge library (see {@link #inspect}). */
    static final List<String> NEOFORGE_SPI_SERVICES = List.of(
            "META-INF/services/net.neoforged.neoforgespi.language.IModLanguageLoader",
            "META-INF/services/net.neoforged.neoforgespi.locating.IModFileCandidateLocator",
            "META-INF/services/net.neoforged.neoforgespi.locating.IModFileReader");

    static boolean neoForgeSpiServices(ZipFile zip) {
        for (String s : NEOFORGE_SPI_SERVICES) if (zip.getEntry(s) != null) return true;
        return false;
    }

    /** {@code Automatic-Module-Name}, else {@code Implementation-Title}, lower case: the id a service jar without mod metadata goes by. */
    private static String serviceId(ZipFile zip) {
        ZipEntry entry = zip.getEntry(JarFile.MANIFEST_NAME);
        if (entry == null) return null;
        try (InputStream in = zip.getInputStream(entry)) {
            Attributes attrs = new Manifest(in).getMainAttributes();
            String id = attrs.getValue("Automatic-Module-Name");
            if (id == null || id.isBlank()) id = attrs.getValue("Implementation-Title");
            return id == null || id.isBlank() ? null : id.strip().toLowerCase(java.util.Locale.ROOT);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static void readManifest(ZipFile zip, LegacyJar jar) throws IOException {
        ZipEntry entry = zip.getEntry(JarFile.MANIFEST_NAME);
        if (entry == null) return;
        try (InputStream in = zip.getInputStream(entry)) {
            Attributes attrs = new Manifest(in).getMainAttributes();
            jar.coreModClass = attrs.getValue("FMLCorePlugin");
            jar.coreModContainsMod = "true".equalsIgnoreCase(attrs.getValue("FMLCorePluginContainsFMLMod"));
            jar.tweakClass = attrs.getValue("TweakClass");
            jar.mixinConfigs = attrs.getValue("MixinConfigs");
            jar.accessTransformer = attrs.getValue("FMLAT");
        } catch (IOException | RuntimeException e) {
            jar.notes.add("Malformed manifest: " + e.getMessage());
        }
    }

    /** mcmod.info is either a bare array (v1) or {@code {"modListVersion":2,"modList":[...]}}. */
    private static Map<String, JsonObject> readMcModInfo(ZipFile zip, LegacyJar jar) {
        Map<String, JsonObject> out = new HashMap<>();
        ZipEntry entry = zip.getEntry("mcmod.info");
        if (entry == null) return out;
        try (InputStream in = zip.getInputStream(entry)) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonReader reader = new JsonReader(new StringReader(text));
            reader.setLenient(true); // plenty of legacy files have trailing commas or comments
            JsonElement root = JsonParser.parseReader(reader);
            JsonArray list = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("modList");
            if (list == null && root.isJsonObject()) list = root.getAsJsonObject().getAsJsonArray("modlist"); // TreeCapitator, ...
            if (list == null) return out;
            for (JsonElement e : list) {
                if (e.isJsonObject() && e.getAsJsonObject().has("modid")) {
                    out.put(e.getAsJsonObject().get("modid").getAsString(), e.getAsJsonObject());
                }
            }
        } catch (Exception e) {
            jar.notes.add("Could not parse mcmod.info: " + e.getMessage());
        }
        return out;
    }

    private static void applyMcModInfo(LegacyModDecl decl, JsonObject info) {
        decl.name = str(info, "name", decl.name);
        if (decl.version == null || decl.version.isBlank() || decl.version.contains("${")) decl.version = str(info, "version", decl.version);
        decl.description = str(info, "description", decl.description);
        decl.url = str(info, "url", decl.url);
        decl.logoFile = str(info, "logoFile", decl.logoFile);
        decl.credits = str(info, "credits", decl.credits);
        JsonElement authors = info.has("authorList") ? info.get("authorList") : info.get("authors");
        if (authors != null && authors.isJsonArray()) {
            for (JsonElement a : authors.getAsJsonArray()) decl.authors.add(a.getAsString());
        }
        if (decl.acceptedMinecraftVersions == null) decl.acceptedMinecraftVersions = str(info, "mcversion", null);
        // FML orders by the mcmod.info lists when the mod asks for it (useDependencyInformation).
        if (info.has("useDependencyInformation") && info.get("useDependencyInformation").isJsonPrimitive()
                && info.get("useDependencyInformation").getAsBoolean()) {
            StringBuilder extra = new StringBuilder();
            for (String key : new String[] {"requiredMods", "dependencies", "dependants"}) {
                JsonElement list = info.get(key);
                if (list == null || !list.isJsonArray()) continue;
                for (JsonElement id : list.getAsJsonArray()) {
                    if (!id.isJsonPrimitive()) continue;
                    extra.append(key.equals("dependants") ? ";before:" : key.equals("requiredMods") ? ";required-after:" : ";after:").append(id.getAsString());
                }
            }
            if (!extra.isEmpty()) decl.dependencies = (decl.dependencies == null ? "" : decl.dependencies) + extra;
        }
    }

    private static String str(JsonObject o, String key, String fallback) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && !e.getAsString().isBlank() ? e.getAsString() : fallback;
    }

    /** Fields annotated @SidedProxy, wherever they are in the jar: the runtime injects them for the jar's mods. */
    private static void collectSidedProxies(ClassReader reader, LegacyJar jar) {
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            String className;

            @Override
            public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                className = name;
            }

            @Override
            public org.objectweb.asm.FieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
                return new org.objectweb.asm.FieldVisitor(Opcodes.ASM9) {
                    @Override
                    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        // FML 2.x's ModLoader-era mods (Minecraft 1.2.x) wrote the annotation as the default-package class SidedProxy of net.minecraft.src
                        if (descriptor.equals("Lcpw/mods/fml/common/SidedProxy;")
                                || descriptor.equals("Lnet/minecraftforge/fml/common/SidedProxy;")
                                || descriptor.equals("LSidedProxy;")
                                || descriptor.equals("Lnet/minecraft/src/SidedProxy;")) {
                            jar.sidedProxies.add(new String[] {className.replace('/', '.'), name});
                        }
                        return null;
                    }
                };
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private static void collectApi(ClassReader reader, LegacyJar jar, String entryName) {
        String pkg = entryName.substring(0, entryName.length() - "/package-info.class".length()).replace('/', '.');
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                if (!descriptor.equals("Lcpw/mods/fml/common/API;") && !descriptor.equals("Lnet/minecraftforge/fml/common/API;")) return null;
                String[] found = new String[4];
                found[3] = pkg;
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String name, Object value) {
                        switch (name) {
                            case "provides" -> found[0] = String.valueOf(value);
                            case "apiVersion" -> found[1] = String.valueOf(value);
                            case "owner" -> found[2] = String.valueOf(value);
                            default -> { }
                        }
                    }

                    @Override
                    public void visitEnd() {
                        if (found[0] != null && !found[0].isBlank()) jar.apis.add(found);
                    }
                };
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private static LegacyModDecl readModAnnotation(ClassReader reader) {
        LegacyModDecl[] result = new LegacyModDecl[1];
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            String className;

            @Override
            public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                className = name;
            }

            /** The main class carries {@code @SideOnly(Side.CLIENT)}: a client mod (JourneyMap) that must not be constructed on a dedicated server. */
            boolean sideClient;

            @Override
            public void visitEnd() {
                if (sideClient && result[0] != null) result[0].clientSideOnly = true;
            }

            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                if (descriptor.equals("Lcpw/mods/fml/relauncher/SideOnly;") || descriptor.equals("Lnet/minecraftforge/fml/relauncher/SideOnly;")) {
                    return new AnnotationVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitEnum(String name, String enumDescriptor, String value) {
                            if ("CLIENT".equals(value)) sideClient = true;
                        }
                    };
                }
                if (!descriptor.equals(MOD_1_7) && !descriptor.equals(MOD_1_12)) return null;
                LegacyModDecl decl = new LegacyModDecl();
                decl.mainClass = className;
                decl.clientSideOnly = sideClient;
                result[0] = decl;
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String name, Object value) {
                        String s = String.valueOf(value);
                        switch (name) {
                            case "modid" -> decl.legacyId = s;
                            case "name" -> decl.name = s;
                            case "version" -> decl.version = s;
                            case "dependencies" -> decl.dependencies = s;
                            case "acceptedMinecraftVersions" -> decl.acceptedMinecraftVersions = s;
                            case "clientSideOnly" -> decl.clientSideOnly = Boolean.TRUE.equals(value);
                            case "serverSideOnly" -> decl.serverSideOnly = Boolean.TRUE.equals(value);
                            default -> { }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        LegacyModDecl decl = result[0];
        return decl == null || decl.legacyId == null ? null : decl;
    }

    /** Concatenates all UTF8 constant pool entries; good enough for substring evidence checks. */
    static String constantPoolText(ClassReader reader) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < reader.getItemCount(); i++) {
            int offset = reader.getItem(i); // points just past the tag byte; 0 for the 2nd slot of long/double
            if (offset > 0 && reader.b[offset - 1] == 1 /* CONSTANT_Utf8 */) {
                int length = reader.readUnsignedShort(offset);
                // Modified UTF-8 only differs from UTF-8 for NUL and supplementary chars, irrelevant for names.
                sb.append(new String(reader.b, offset + 2, length, StandardCharsets.UTF_8)).append('\n');
            }
        }
        return sb.toString();
    }
}
