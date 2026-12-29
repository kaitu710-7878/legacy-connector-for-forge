package dev.modding.legacyconnector.loader;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BundledLibrariesTest {

    @TempDir
    Path tempDir;

    private static byte[] jarOf(String... names) throws IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        try (JarOutputStream zip = new JarOutputStream(bytes)) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Test
    void jaxbIsWrittenAsAnAutomaticModule() throws IOException {
        Path jar = tempDir.resolve("jaxb-impl-2.3.9.jar");
        BundledLibraries.writeLibrary(jarOf("module-info.class", "META-INF/versions/9/module-info.class", "com/sun/xml/bind/A.class"), jar, Set.of(), true);
        try (var zip = new java.util.zip.ZipFile(jar.toFile())) {
            assertTrue(zip.stream().noneMatch(e -> e.getName().endsWith("module-info.class")));
            assertNotNull(zip.getEntry("com/sun/xml/bind/A.class"));
        }
    }

    // DatatypeConverter alone (Applied Energistics 2) is replaced by LegacyRemapper
    @Test
    void onlyRealJaxbUseLoadsJaxb() throws IOException {
        for (String used : new String[] {"javax/xml/bind/JAXBContext", "javax/xml/bind/DatatypeConverter"}) {
            Path jar = tempDir.resolve(used.substring(used.lastIndexOf('/') + 1) + ".jar");
            try (JarOutputStream zip = new JarOutputStream(Files.newOutputStream(jar))) {
                zip.putNextEntry(new ZipEntry("mod/Config.class"));
                zip.write(used.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                zip.closeEntry();
            }
            assertEquals(used.endsWith("JAXBContext"), BundledLibraries.scanUsage(jar).contains("jaxb"), used);
        }
    }

    // UniMixins (GTNH) shades MixinExtras; the translation drops that copy, so Legacy Connector must still load its own
    @Test
    void shadedMixinExtrasDoesNotCountAsCarried() throws IOException {
        Path jar = tempDir.resolve("unimixins-like.jar");
        try (OutputStream out = Files.newOutputStream(jar); JarOutputStream zip = new JarOutputStream(out)) {
            for (String name : new String[] {
                    "com/llamalad7/mixinextras/injector/wrapoperation/Operation.class",
                    "gnu/trove/map/TIntObjectMap.class"}) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE});
                zip.closeEntry();
            }
        }

        Set<String> usage = BundledLibraries.scanUsage(jar);

        assertFalse(usage.stream().anyMatch(u -> u.startsWith(BundledLibraries.OWN + "mixinextras:")), usage.toString());
        assertTrue(usage.contains(BundledLibraries.OWN + "trove:gnu/trove/map"), usage.toString());
    }

    // OpenComputers has one class of its own in com/typesafe/config/impl
    @Test
    void aLibraryPackageAModAddsToKeepsTheLibrarysClasses() throws IOException {
        String pkg = "com/typesafe/config/impl";
        byte[] library = jarOf("com/typesafe/config/Config.class", pkg + "/Parseable.class", pkg + "/Path.class");
        Path adds = Files.write(tempDir.resolve("adds.jar"), jarOf("li/cil/oc/Settings.class", pkg + "/Hook.class"));
        Path copy = Files.write(tempDir.resolve("copy.jar"), jarOf(pkg + "/Parseable.class", pkg + "/Hook.class"));
        assertTrue(BundledLibraries.onlyAdds(library, adds, pkg));
        assertFalse(BundledLibraries.onlyAdds(library, copy, pkg));

        Path rest = tempDir.resolve("rest.jar");
        BundledLibraries.writePackages(library, rest, Set.of(pkg));
        var merged = SplitPackageResolver.resolve(java.util.List.of(adds, rest), tempDir);
        java.util.Map<String, Integer> found = new java.util.TreeMap<>();
        java.util.List<Path> all = new java.util.ArrayList<>(merged.jars());
        if (merged.sharedLibrary() != null) all.add(merged.sharedLibrary());
        for (Path jar : all) {
            try (var zip = new java.util.zip.ZipFile(jar.toFile())) {
                zip.stream().map(ZipEntry::getName).filter(n -> n.startsWith(pkg) && n.endsWith(".class")).forEach(n -> found.merge(n, 1, Integer::sum));
            }
        }
        assertEquals(java.util.Map.of(pkg + "/Hook.class", 1, pkg + "/Parseable.class", 1, pkg + "/Path.class", 1), found);
    }
    // ModernFix nests MixinExtras two deep (jarjar wrapper -> META-INF/jars/); its packages are a second
    // exporter, so Legacy Connector's bundled copy must stand down (issue: crash with ModernFix + FerriteCore)
    @Test
    void wrappedNestedLibraryPackagesCountAsProvided() throws IOException {
        // outside the scanned folders: only the wrapper is seen as a jar of the pack
        Path build = tempDir.resolve("build");
        Files.createDirectories(build);
        Path deep = build.resolve("MixinExtras-0.4.1.jar");
        Files.write(deep, jarOf("com/llamalad7/mixinextras/sugar/Share.class"));
        var wrapperBytes = new java.io.ByteArrayOutputStream();
        try (JarOutputStream zip = new JarOutputStream(wrapperBytes)) {
            zip.putNextEntry(new ZipEntry("META-INF/jars/MixinExtras-0.4.1.jar"));
            zip.write(Files.readAllBytes(deep));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("com/llamalad7/mixinextras/platform/forge/ForgeMod.class"));
            zip.closeEntry();
        }
        Path wrapper = tempDir.resolve("wrapper.jar");
        Files.write(wrapper, wrapperBytes.toByteArray());
        Path legacyDir = tempDir.resolve("mods");
        Files.createDirectories(legacyDir);

        var providers = BundledLibraries.scanProviders(java.util.List.of(tempDir, legacyDir), java.util.Set.of());

        assertTrue(providers.containsKey("com/llamalad7/mixinextras/sugar"), providers.toString());
        assertTrue(providers.get("com/llamalad7/mixinextras/sugar").endsWith(" (nested MixinExtras-0.4.1.jar)"), providers.toString());
        assertEquals("wrapper.jar", providers.get("com/llamalad7/mixinextras/platform/forge"));
    }

    @Test
    void scanUsageIgnoresAccidentalScalaArraysImportAndStringSubstrings() throws IOException {
        // Real bytecode: references scala/actors/threadpool/Arrays (relocated to java/util/Arrays by LegacyRemapper)
        // and contains string literals with "zakka/" and "escala/" substrings, but no actual Scala runtime dependency.
        var cw = new org.objectweb.asm.ClassWriter(0);
        cw.visit(org.objectweb.asm.Opcodes.V1_8, org.objectweb.asm.Opcodes.ACC_PUBLIC, "jp/example/zakka/MaidHelper", null, "java/lang/Object", null);
        var mv = cw.visitMethod(org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_STATIC, "run", "([Ljava/lang/Object;)Ljava/util/List;", null, null);
        mv.visitCode();
        mv.visitLdcInsn("textures/zakka/maid.png");
        mv.visitInsn(org.objectweb.asm.Opcodes.POP);
        mv.visitLdcInsn("escala/config");
        mv.visitInsn(org.objectweb.asm.Opcodes.POP);
        mv.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 0);
        mv.visitMethodInsn(org.objectweb.asm.Opcodes.INVOKESTATIC, "scala/actors/threadpool/Arrays", "asList", "([Ljava/lang/Object;)Ljava/util/List;", false);
        mv.visitInsn(org.objectweb.asm.Opcodes.ARETURN);
        mv.visitMaxs(2, 1);
        mv.visitEnd();
        cw.visitEnd();

        Path benignJar = tempDir.resolve("maid-like.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(benignJar))) {
            jos.putNextEntry(new ZipEntry("jp/example/zakka/MaidHelper.class"));
            jos.write(cw.toByteArray());
            jos.closeEntry();
        }
        assertFalse(BundledLibraries.scanUsage(benignJar).contains("scala"), "Must not false-positive on scala/actors/threadpool/Arrays or string substrings");

        // Real Scala class referencing scala/Predef$ MUST still be detected as requiring Scala 2.11.
        var scalaCw = new org.objectweb.asm.ClassWriter(0);
        scalaCw.visit(org.objectweb.asm.Opcodes.V1_8, org.objectweb.asm.Opcodes.ACC_PUBLIC, "mod/RealScalaMod", null, "java/lang/Object", null);
        var smv = scalaCw.visitMethod(org.objectweb.asm.Opcodes.ACC_PUBLIC, "touch", "()Lscala/Predef$;", null, null);
        smv.visitCode();
        smv.visitFieldInsn(org.objectweb.asm.Opcodes.GETSTATIC, "scala/Predef$", "MODULE$", "Lscala/Predef$;");
        smv.visitInsn(org.objectweb.asm.Opcodes.ARETURN);
        smv.visitMaxs(1, 1);
        smv.visitEnd();
        scalaCw.visitEnd();

        Path realScalaJar = tempDir.resolve("real-scala.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(realScalaJar))) {
            jos.putNextEntry(new ZipEntry("mod/RealScalaMod.class"));
            jos.write(scalaCw.toByteArray());
            jos.closeEntry();
        }
        assertTrue(BundledLibraries.scanUsage(realScalaJar).contains("scala"), "Real scala/Predef$ reference must require scala");
    }

    @Test
    void writeRelocatedLibraryMovesScala211IntoPrivateNamespaceForScalableCatsForceCoexistence() throws IOException {
        var cw = new org.objectweb.asm.ClassWriter(0);
        cw.visit(org.objectweb.asm.Opcodes.V1_8, org.objectweb.asm.Opcodes.ACC_PUBLIC, "scala/Predef$", null, "java/lang/Object", null);
        var mv = cw.visitMethod(org.objectweb.asm.Opcodes.ACC_PUBLIC, "name", "()Ljava/lang/String;", null, null);
        mv.visitCode();
        mv.visitLdcInsn("scala.runtime.BoxedUnit");
        mv.visitInsn(org.objectweb.asm.Opcodes.ARETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();

        var rawJar = new java.io.ByteArrayOutputStream();
        var manifest = new java.util.jar.Manifest();
        manifest.getMainAttributes().put(java.util.jar.Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Automatic-Module-Name", "scala.library");
        try (JarOutputStream jos = new JarOutputStream(rawJar, manifest)) {
            jos.putNextEntry(new ZipEntry("scala/Predef$.class"));
            jos.write(cw.toByteArray());
            jos.closeEntry();
            jos.putNextEntry(new ZipEntry("META-INF/services/scala.example.Spi"));
            jos.write("scala.example.Impl\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jos.closeEntry();
            jos.putNextEntry(new ZipEntry("reference.conf"));
            jos.write("akka.actor.provider = \"akka.actor.LocalActorRefProvider\"\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jos.closeEntry();
        }

        Path out = tempDir.resolve("scala-library-2.11.1-reloc-scala211.jar");
        BundledLibraries.writeRelocatedLibrary(rawJar.toByteArray(), out, BundledLibraries.SCALA211_RELOCATIONS, "scala211");

        try (var zip = new java.util.zip.ZipFile(out.toFile())) {
            assertNull(zip.getEntry("scala/Predef$.class"), "Original scala/ package must not remain (would clash with ScalableCatsForce)");
            ZipEntry moved = zip.getEntry("legacyconnector/scala211/scala/Predef$.class");
            assertNotNull(moved, "Relocated Scala 2.11 class must exist under legacyconnector/scala211/scala/");
            byte[] movedBytes = zip.getInputStream(moved).readAllBytes();
            var node = new org.objectweb.asm.tree.ClassNode();
            new org.objectweb.asm.ClassReader(movedBytes).accept(node, 0);
            assertEquals("legacyconnector/scala211/scala/Predef$", node.name);
            boolean foundRelocatedString = false;
            for (var insn = node.methods.get(0).instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof org.objectweb.asm.tree.LdcInsnNode ldc && "legacyconnector.scala211.scala.runtime.BoxedUnit".equals(ldc.cst)) {
                    foundRelocatedString = true;
                }
            }
            assertTrue(foundRelocatedString, "Class-name string literal inside Scala library must be relocated");

            ZipEntry svc = zip.getEntry("META-INF/services/legacyconnector.scala211.scala.example.Spi");
            assertNotNull(svc);
            assertTrue(new String(zip.getInputStream(svc).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                    .contains("legacyconnector.scala211.scala.example.Impl"));

            ZipEntry conf = zip.getEntry("reference.conf");
            assertNotNull(conf);
            assertTrue(new String(zip.getInputStream(conf).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                    .contains("\"legacyconnector.scala211.akka.actor.LocalActorRefProvider\""));

            var outManifest = new java.util.jar.Manifest(zip.getInputStream(zip.getEntry("META-INF/MANIFEST.MF")));
            assertEquals("GAMELIBRARY", outManifest.getMainAttributes().getValue("FMLModType"));
            assertEquals("scala.library.scala211", outManifest.getMainAttributes().getValue("Automatic-Module-Name"));
        }
    }
}
