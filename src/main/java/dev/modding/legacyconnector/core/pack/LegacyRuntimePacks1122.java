package dev.modding.legacyconnector.core.pack;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraftforge.event.AddPackFindersEvent;

/** Serves runtime resource packs registered by 1.12 mods through the normal modern resource stack. */
public final class LegacyRuntimePacks1122 extends AbstractPackResources {
    private LegacyRuntimePacks1122(String id) { super(id, true); }

    static void onAddPackFinders(AddPackFindersEvent event) {
        Pack pack = Pack.readMetaAndCreate("legacyconnector_runtime_packs_1122", Component.literal("Legacy 1.12 runtime packs"),
                true, LegacyRuntimePacks1122::new, PackType.CLIENT_RESOURCES, Pack.Position.TOP, PackSource.BUILT_IN);
        if (pack != null) event.addRepositorySource(consumer -> consumer.accept(pack));
    }

    @Override public IoSupplier<InputStream> getRootResource(String... elements) {
        if (elements.length != 1 || !elements[0].equals("pack.mcmeta")) return null;
        int format = SharedConstants.getCurrentVersion().getPackVersion(PackType.CLIENT_RESOURCES);
        byte[] bytes = ("{\"pack\":{\"pack_format\":" + format + ",\"description\":\"Legacy runtime packs\"}}").getBytes(StandardCharsets.UTF_8);
        return () -> new ByteArrayInputStream(bytes);
    }

    @Override public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
        if (type != PackType.CLIENT_RESOURCES) return null;
        var legacy = new legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation(location.getNamespace(), location.getPath());
        var mc = legacyconnector.v1_12_2.net.minecraft.client.Minecraft.getMinecraft();
        InputStream opened = null;
        try {
            opened = mc.mcc$runtimeExtraPackStream(legacy);
            if (opened == null && mc.mcc$runtimeExtraPackExists(legacy)) {
                // Some 1.12 runtime packs (e.g. LMLibrary's LMTextureResourcePack) match paths case-insensitively in
                // resourceExists() and then ask their ClassLoader for the original mixed-case path, which returns null
                // because Legacy Connector lowercased asset paths inside translated GAMELIBRARY model pack jars.
                opened = openTranslatedAssetFromClassLoader(location);
            }
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
        if (opened == null) return null;
        try (InputStream in = opened) {
            byte[] bytes = in.readAllBytes();
            return () -> new ByteArrayInputStream(bytes);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static InputStream openTranslatedAssetFromClassLoader(ResourceLocation location) {
        String assetPath = "assets/" + location.getNamespace() + "/" + location.getPath();
        ClassLoader primary = LegacyRuntimePacks1122.class.getClassLoader();
        if (primary != null) {
            InputStream in = primary.getResourceAsStream(assetPath);
            if (in != null) return in;
        }
        ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null && tccl != primary) {
            return tccl.getResourceAsStream(assetPath);
        }
        return null;
    }

    @Override public Set<String> getNamespaces(PackType type) {
        Set<String> result = new HashSet<>();
        if (type == PackType.CLIENT_RESOURCES) {
            result.add("minecraft");
            // Another mod (e.g. respackopts) can scan and open packs inside Minecraft.<init> before the client render target exists.
            // No 1.12.2 mod has registered runtime extra packs yet at that point; avoid initializing the 1.12.2 Minecraft shim early.
            net.minecraft.client.Minecraft modernMc = net.minecraft.client.Minecraft.getInstance();
            if (modernMc == null || modernMc.getMainRenderTarget() == null) return result;
            try {
                for (String domain : legacyconnector.v1_12_2.net.minecraft.client.Minecraft.getMinecraft().mcc$runtimeExtraPackDomains())
                    if (ResourceLocation.isValidNamespace(domain)) result.add(domain);
            } catch (RuntimeException | LinkageError ignored) { }
        }
        return result;
    }

    // The 1.12 IResourcePack interface has no listing operation; named lookups still work.
    @Override public void listResources(PackType type, String namespace, String path, ResourceOutput output) { }
    @Override public void close() { }
}
