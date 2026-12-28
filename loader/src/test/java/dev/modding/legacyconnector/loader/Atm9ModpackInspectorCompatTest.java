package dev.modding.legacyconnector.loader;

import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * Verifies that native Forge 1.20.1 jars commonly present in large modpacks such as All The Mods 9 (ATM9)
 * — including KotlinForForge jars with low loaderVersion ranges, multi-release Java 21+ class entries under
 * {@code META-INF/versions/}, and jars with leftover manifest attributes — are never misclassified as legacy mods.
 */
class Atm9ModpackInspectorCompatTest {

    @TempDir
    Path tempDir;

    @Test
    void ignoresKotlinForForge1201JarWithLowLoaderVersionAndMultiReleaseClasses() throws IOException {
        Path kffMod = tempDir.resolve("SampleKotlinMod-1.20.1.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(kffMod))) {
            jos.putNextEntry(new JarEntry("META-INF/mods.toml"));
            jos.write("""
                    modLoader="kotlinforforge"
                    loaderVersion="[4,)"
                    license="MIT"
                    [[mods]]
                    modId="samplekff"
                    version="${file.jarVersion}"
                    displayName="Sample KFF 1.20.1 Mod"
                    """.getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();

            // Multi-release Java 21 class entry inside a shaded dependency
            ClassWriter cw21 = new ClassWriter(0);
            cw21.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "com/example/shaded/Helper21", null, "java/lang/Object", null);
            cw21.visitEnd();
            jos.putNextEntry(new JarEntry("META-INF/versions/21/com/example/shaded/Helper21.class"));
            jos.write(cw21.toByteArray());
            jos.closeEntry();
        }
        assertNull(LegacyJarInspector.inspect(kffMod), "KotlinForForge 1.20.1 mod must remain a native Forge mod");
    }

    @Test
    void ignoresNative1201JarEvenWithStrayManifestCorePluginAttribute() throws IOException {
        Path modernPort = tempDir.resolve("ModernPortWithLeftoverManifest-1.20.1.jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().putValue("FMLCorePlugin", "com.example.old.UnusedCorePlugin");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(modernPort), mf)) {
            jos.putNextEntry(new JarEntry("META-INF/mods.toml"));
            jos.write("""
                    modLoader="javafml"
                    loaderVersion="[47,)"
                    license="GPL-3.0"
                    [[mods]]
                    modId="modernport"
                    version="2.1.0"
                    displayName="Modern Port 1.20.1"
                    [[dependencies.modernport]]
                    modId="minecraft"
                    mandatory=true
                    versionRange="[1.20.1,1.21)"
                    """.getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();
        }
        assertNull(LegacyJarInspector.inspect(modernPort), "Explicit Forge 47 / MC 1.20.1 mods.toml must never be overridden by stray manifest keys");
    }
}
