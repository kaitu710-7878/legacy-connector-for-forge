package dev.modding.legacyconnector.core.pack;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraftforge.event.AddPackFindersEvent;
import org.slf4j.LoggerFactory;

/**
 * An in-memory resource/data pack whose content is computed from the loaded legacy mods every time packs reload:
 * translated recipes, ore dictionary tags, mining tags, world generation hooks, and (client) block states, models
 * and code-registered translations.
 */
public final class GeneratedPack implements PackResources {
    /** Produces files for one pack type, keyed by full path ({@code data/ns/recipes/x.json}). */
    public interface Contributor {
        void contribute(PackType type, Map<String, Supplier<byte[]>> out);
    }

    private static final List<Contributor> CONTRIBUTORS = new CopyOnWriteArrayList<>();

    private final String id;
    private final PackType type;
    private final TreeMap<String, Supplier<byte[]>> files = new TagFileMap();

    /** The pack without its files, for reading its metadata. */
    private GeneratedPack(String id, PackType type) {
        this.id = id;
        this.type = type;
    }

    private GeneratedPack(String id, PackType type, boolean recipes) {
        this.id = id;
        this.type = type;
        if (type == PackType.CLIENT_RESOURCES) {
            GameResourcesFolderPack.setTranslatedBlockstates(Map.of());
            GeneratedTranslations.contribute(files);
        }
        List<Contributor> all = new java.util.ArrayList<>(recipes ? RECIPE_CONTRIBUTORS : CONTRIBUTORS);
        if (!recipes) all.addAll(LATE_CONTRIBUTORS);
        boolean clientPack = type == PackType.CLIENT_RESOURCES;
        int prevDepth = clientPack ? buildingDepth() : 0;
        if (clientPack) BUILDING.set(prevDepth + 1);
        StringBuilder slow = new StringBuilder();
        long started = System.nanoTime();
        try {
            for (Contributor c : all) {
                if (clientPack) dev.modding.legacyconnector.core.perf.WindowPulse.pulse();
                long t = System.nanoTime();
                try {
                    c.contribute(type, files);
                } catch (RuntimeException | LinkageError e) {
                    LoggerFactory.getLogger("LegacyConnector/Pack").error("Generated pack contributor {} failed", c, e);
                }
                if (clientPack) dev.modding.legacyconnector.core.perf.WindowPulse.pulse();
                long ms = (System.nanoTime() - t) / 1_000_000;
                if (ms >= 100) slow.append(' ').append(contributorName(c)).append('=').append(ms);
            }
        } finally {
            if (clientPack) {
                if (prevDepth == 0) BUILDING.remove();
                else BUILDING.set(prevDepth);
            }
        }
        if (type == PackType.CLIENT_RESOURCES && !recipes) {
            addLegacyAtlasFolders(files);
            addLateAtlasSprites(files);
        }
        LoggerFactory.getLogger("LegacyConnector/Pack").info("[LegacyConnector/Perf] {} pack built in {} ms; contributors over 100 ms:{}",
                type == PackType.SERVER_DATA ? "data" : "asset", (System.nanoTime() - started) / 1_000_000, slow.isEmpty() ? " none" : slow);
        dump();
        if (SPILL && !files.isEmpty()) {
            PackSpill spill = new PackSpill(id);
            spill.spillAll(files);
        }
        LoggerFactory.getLogger("LegacyConnector/Pack").info("Generated {} {} file(s) for legacy mods (opened by {})", files.size(),
                type == PackType.SERVER_DATA ? "data" : "asset", openedBy());
    }

    public interface LateAtlasSprites {
        java.util.Collection<ResourceLocation> sprites(ResourceLocation definition);
    }

    private static final List<LateAtlasSprites> LATE_ATLAS_SPRITES = new CopyOnWriteArrayList<>();
    private static final Set<ResourceLocation> LATE_ATLAS_DEFINITIONS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void addLateAtlasSprites(java.util.Collection<ResourceLocation> definitions, LateAtlasSprites provider) {
        LATE_ATLAS_DEFINITIONS.addAll(definitions);
        LATE_ATLAS_SPRITES.add(provider);
    }

    /** Set while the atlas loader itself reads an atlas definition ({@code SpriteSourceList.load}, {@code AtlasDefinitionReadMixin}). */
    private static final ThreadLocal<Boolean> ATLAS_LOADER_READ = new ThreadLocal<>();

    /** The atlas loader starts reading a definition on this thread; returns the previous mark for {@link #atlasLoaderReadDone}. */
    public static Boolean atlasLoaderReadStart() {
        Boolean previous = ATLAS_LOADER_READ.get();
        ATLAS_LOADER_READ.set(Boolean.TRUE);
        return previous;
    }

    public static void atlasLoaderReadDone(Boolean previous) {
        if (previous == null) ATLAS_LOADER_READ.remove();
        else ATLAS_LOADER_READ.set(previous);
    }

    /**
     * A late atlas definition: the providers are asked only when the atlas loader reads it. Any other reader (a mod scanning the atlas
     * definitions while its own resources generate inside the reload) gets the definition without the late sprites, at once: the providers
     * post legacy stitch events that wait for the mods' client setup. Never cached ({@link PackSpill}): each read is asked again, so the atlas
     * read after such an early one still gets the full set, and a later reload gets the sprites added since.
     */
    private record LateAtlasDefinition(String path, ResourceLocation definition, Supplier<byte[]> existing) implements PackSpill.Uncached {
        @Override
        public byte[] get() {
            if (ATLAS_LOADER_READ.get() == null) {
                byte[] base = existing == null ? null : existing.get();
                return base != null ? base : "{\"sources\":[]}".getBytes(StandardCharsets.UTF_8);
            }
            return lateAtlasDefinition(path, definition, existing);
        }
    }

    private static void addLateAtlasSprites(Map<String, Supplier<byte[]>> out) {
        if (LATE_ATLAS_SPRITES.isEmpty()) return;
        for (ResourceLocation definition : LATE_ATLAS_DEFINITIONS) {
            String path = "assets/" + definition.getNamespace() + "/atlases/" + definition.getPath() + ".json";
            out.put(path, new LateAtlasDefinition(path, definition, out.get(path)));
        }
    }

    private static byte[] lateAtlasDefinition(String path, ResourceLocation definition, Supplier<byte[]> existing) {
        com.google.gson.JsonObject atlas;
        try {
            atlas = existing == null ? new com.google.gson.JsonObject()
                    : com.google.gson.JsonParser.parseString(new String(existing.get(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            LoggerFactory.getLogger("LegacyConnector/Pack").warn("The generated atlas configuration {} could not be read; the late sprites go into a new one", path, e);
            atlas = new com.google.gson.JsonObject();
        }
        com.google.gson.JsonArray sources = atlas.has("sources") ? atlas.getAsJsonArray("sources") : new com.google.gson.JsonArray();
        Set<String> seen = new HashSet<>();
        for (var source : sources) {
            if (source.isJsonObject() && source.getAsJsonObject().has("resource")) seen.add(source.getAsJsonObject().get("resource").getAsString());
        }
        for (LateAtlasSprites provider : LATE_ATLAS_SPRITES) {
            java.util.Collection<ResourceLocation> sprites;
            try {
                sprites = provider.sprites(definition);
            } catch (RuntimeException | LinkageError e) {
                LoggerFactory.getLogger("LegacyConnector/Pack").warn("Late atlas sprites of {} failed for {}: {}", provider, definition, e.toString());
                continue;
            }
            if (sprites == null) continue;
            for (ResourceLocation sprite : sprites) {
                if (!seen.add(sprite.toString())) continue;
                com.google.gson.JsonObject single = new com.google.gson.JsonObject();
                single.addProperty("type", "single");
                single.addProperty("resource", sprite.toString());
                sources.add(single);
            }
        }
        atlas.add("sources", sources);
        return atlas.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void addLegacyAtlasFolders(Map<String, Supplier<byte[]>> out) {
        String path = "assets/minecraft/atlases/blocks.json";
        Supplier<byte[]> existing = out.get(path);
        com.google.gson.JsonObject atlas;
        try {
            atlas = existing == null ? new com.google.gson.JsonObject()
                    : com.google.gson.JsonParser.parseString(new String(existing.get(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            LoggerFactory.getLogger("LegacyConnector/Pack").warn("The generated block atlas configuration could not be read; the legacy folders are added to a new one", e);
            atlas = new com.google.gson.JsonObject();
        }
        com.google.gson.JsonArray sources = atlas.has("sources") ? atlas.getAsJsonArray("sources") : new com.google.gson.JsonArray();
        com.google.gson.JsonArray merged = new com.google.gson.JsonArray();
        for (String folder : new String[] {"blocks", "items"}) {
            com.google.gson.JsonObject dir = new com.google.gson.JsonObject();
            dir.addProperty("type", "directory");
            dir.addProperty("source", folder);
            dir.addProperty("prefix", folder + "/");
            merged.add(dir);
        }
        for (var s : sources) if (!merged.contains(s)) merged.add(s);
        atlas.add("sources", merged);
        byte[] bytes = atlas.toString().getBytes(StandardCharsets.UTF_8);
        out.put(path, () -> bytes);
    }

    private static String contributorName(Contributor c) {
        String n = c.getClass().getName();
        int lambda = n.indexOf("$$Lambda");
        if (lambda >= 0) n = n.substring(0, lambda);
        return n.substring(n.lastIndexOf('.') + 1);
    }

    private static String openedBy() {
        try {
            return StackWalker.getInstance().walk(frames -> frames
                    .filter(f -> !f.getClassName().startsWith("dev.modding.legacyconnector.core.pack.")
                            && !f.getClassName().startsWith("net.minecraft.server.packs.")
                            && !f.getClassName().startsWith("java.") && !f.getClassName().startsWith("jdk."))
                    .limit(3)
                    .map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "." + f.getMethodName())
                    .collect(java.util.stream.Collectors.joining(" < ")));
        } catch (RuntimeException e) {
            return "?";
        }
    }

    private static final boolean SPILL = dev.modding.legacyconnector.core.LegacyConfig.perfPackSpill();
    /**
     * Nesting depth of client resource pack builds (and early {@code TextureStitchEvent.Pre} runs) on the current thread.
     * Scoped per-thread and to {@link PackType#CLIENT_RESOURCES} only, so a background server-thread or worker-thread data pack
     * reload (such as a post-join recipe reload) never causes the client render thread to drop legacy {@code bindTexture} calls.
     */
    private static final ThreadLocal<Integer> BUILDING = new ThreadLocal<>();

    public static boolean building() {
        Integer depth = BUILDING.get();
        return depth != null && depth > 0;
    }

    public static void whileBuilding(Runnable action) {
        int prev = buildingDepth();
        BUILDING.set(prev + 1);
        try {
            action.run();
        } finally {
            if (prev == 0) BUILDING.remove();
            else BUILDING.set(prev);
        }
    }

    private static int buildingDepth() {
        Integer depth = BUILDING.get();
        return depth == null ? 0 : depth;
    }

    public static void addContributor(Contributor c) {
        CONTRIBUTORS.add(c);
    }

    private static final List<Contributor> LATE_CONTRIBUTORS = new CopyOnWriteArrayList<>();
    private static final List<Contributor> RECIPE_CONTRIBUTORS = new CopyOnWriteArrayList<>();

    public static void addRecipeContributor(Contributor c) {
        RECIPE_CONTRIBUTORS.add(c);
    }

    public static void addLateContributor(Contributor c) {
        LATE_CONTRIBUTORS.add(c);
    }

    public static void onAddPackFinders(AddPackFindersEvent event) {
        PackType type = event.getPackType();
        String id = type == PackType.SERVER_DATA ? "legacyconnector_legacy_data" : "legacyconnector_legacy_assets";
        addPack(event, id, "Legacy Connector: legacy mod content", type, false, Pack.Position.TOP);
        if (type == PackType.CLIENT_RESOURCES) LegacyRuntimePacks1122.onAddPackFinders(event);
        if (type == PackType.SERVER_DATA) addPack(event, "legacyconnector_legacy_recipes", "Legacy Connector: legacy mod recipes", type, true, Pack.Position.BOTTOM);
    }

    private static void addPack(AddPackFindersEvent event, String id, String title, PackType type, boolean recipes, Pack.Position position) {
        // the game opens a found pack for its description only and again for its files; building the files both times cost GT New Horizons
        // over a minute at the start
        var described = new java.util.concurrent.atomic.AtomicBoolean();
        Pack pack = Pack.readMetaAndCreate(
                id,
                Component.literal(title),
                true,
                packId -> described.get() ? new GeneratedPack(packId, type, recipes) : new GeneratedPack(packId, type),
                type,
                position,
                PackSource.BUILT_IN);
        described.set(true);
        if (pack != null) event.addRepositorySource(consumer -> consumer.accept(pack));
    }

    private static IoSupplier<InputStream> stream(Supplier<byte[]> data) {
        return () -> {
            try {
                return new ByteArrayInputStream(data.get());
            } catch (java.io.UncheckedIOException e) {
                throw e.getCause();
            }
        };
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... elements) {
        if (elements.length == 1 && elements[0].equals(PACK_META)) {
            int format = SharedConstants.getCurrentVersion().getPackVersion(type);
            byte[] meta = ("{\"pack\":{\"pack_format\":" + format + ",\"description\":\"Legacy Connector legacy content\"}}").getBytes(StandardCharsets.UTF_8);
            return () -> new ByteArrayInputStream(meta);
        }
        return null;
    }

    @Override
    public IoSupplier<InputStream> getResource(PackType packType, ResourceLocation location) {
        if (packType != type) return null;
        Supplier<byte[]> data = files.get(packType.getDirectory() + "/" + location.getNamespace() + "/" + location.getPath());
        return data == null ? null : stream(data);
    }

    @Override
    public void listResources(PackType packType, String namespace, String path, ResourceOutput output) {
        if (packType != type) return;
        String prefix = packType.getDirectory() + "/" + namespace + "/" + path + "/";
        String root = packType.getDirectory() + "/" + namespace + "/";
        for (var e : files.tailMap(prefix, true).entrySet()) {
            if (!e.getKey().startsWith(prefix)) break;
            ResourceLocation rl = ResourceLocation.tryBuild(namespace, e.getKey().substring(root.length()));
            if (rl != null) output.accept(rl, stream(e.getValue()));
        }
    }

    @Override
    public Set<String> getNamespaces(PackType packType) {
        Set<String> out = new HashSet<>();
        if (packType != type) return out;
        String dir = packType.getDirectory() + "/";
        for (String k : files.keySet()) {
            int slash = k.indexOf('/', dir.length());
            if (k.startsWith(dir) && slash > 0) out.add(k.substring(dir.length(), slash));
        }
        return out;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getMetadataSection(MetadataSectionSerializer<T> serializer) {
        if (serializer.getMetadataSectionName().equals("pack")) {
            return (T) new PackMetadataSection(Component.literal("Legacy Connector legacy content"), SharedConstants.getCurrentVersion().getPackVersion(type));
        }
        if (serializer.getMetadataSectionName().equals(net.minecraft.server.packs.resources.ResourceFilterSection.TYPE.getMetadataSectionName())) {
            return (T) blockstateFilter();
        }
        return null;
    }

    private net.minecraft.server.packs.resources.ResourceFilterSection blockstateFilter() {
        if (type != PackType.CLIENT_RESOURCES) return null;
        Set<String> namespaces = new java.util.TreeSet<>();
        Set<String> names = new java.util.TreeSet<>();
        Map<String, StringBuilder> original = new TreeMap<>();
        String dir = type.getDirectory() + "/";
        for (String k : files.keySet()) {
            if (!k.startsWith(dir) || !k.endsWith(".json")) continue;
            int slash = k.indexOf('/', dir.length());
            if (slash < 0 || !k.startsWith("/blockstates/", slash) || k.indexOf('/', slash + "/blockstates/".length()) >= 0) continue;
            String namespace = k.substring(dir.length(), slash);
            if (namespace.equals("minecraft")) continue;
            String name = k.substring(slash + "/blockstates/".length(), k.length() - ".json".length());
            namespaces.add(namespace);
            names.add(name);
            StringBuilder sb = original.computeIfAbsent(namespace, n -> new StringBuilder());
            if (sb.length() > 0) sb.append('|');
            sb.append(java.util.regex.Pattern.quote(name));
        }
        if (names.isEmpty()) return null;
        com.google.gson.JsonArray block = new com.google.gson.JsonArray();
        String namespaceRegex = ExactRegexAlternation.of(namespaces);
        String pathRegex = ExactRegexAlternation.of(names);
        if (namespaceRegex != null && pathRegex != null) {
            com.google.gson.JsonObject pattern = new com.google.gson.JsonObject();
            pattern.addProperty("namespace", "^(?:" + namespaceRegex + ")$");
            pattern.addProperty("path", "^blockstates/(?:" + pathRegex + ")\\.json$");
            block.add(pattern);
        } else {
            for (var e : original.entrySet()) {
                com.google.gson.JsonObject pattern = new com.google.gson.JsonObject();
                pattern.addProperty("namespace", "^" + java.util.regex.Pattern.quote(e.getKey()) + "$");
                pattern.addProperty("path", "^blockstates/(?:" + e.getValue() + ")\\.json$");
                block.add(pattern);
            }
        }
        com.google.gson.JsonObject section = new com.google.gson.JsonObject();
        section.add("block", block);
        try {
            return net.minecraft.server.packs.resources.ResourceFilterSection.TYPE.fromJson(section);
        } catch (RuntimeException e) {
            LoggerFactory.getLogger("LegacyConnector/Pack").warn("Could not build the blockstate filter of the generated pack", e);
            return null;
        }
    }

    @Override
    public String packId() {
        return id;
    }

    @Override
    public void close() {
    }

    private void dump() {
        java.nio.file.Path root = dev.modding.legacyconnector.core.LegacyConfig.dumpPacksDir();
        if (root == null || files.isEmpty()) return;
        java.nio.file.Path dir = root.resolve(id.replaceAll("[^A-Za-z0-9._-]", "_") + (type == PackType.SERVER_DATA ? "_data" : "_assets"));
        int written = 0;
        try {
            if (java.nio.file.Files.isDirectory(dir)) {
                try (var walk = java.nio.file.Files.walk(dir)) {
                    for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) walk.sorted(java.util.Comparator.reverseOrder())::iterator) java.nio.file.Files.deleteIfExists(p);
                }
            }
            for (var e : files.entrySet()) {
                java.nio.file.Path out = dir.resolve(e.getKey()).normalize();
                if (!out.startsWith(dir)) continue;
                byte[] bytes;
                try {
                    bytes = e.getValue().get();
                } catch (RuntimeException ex) {
                    continue;
                }
                if (bytes == null) continue;
                java.nio.file.Files.createDirectories(out.getParent());
                java.nio.file.Files.write(out, bytes);
                written++;
            }
            LoggerFactory.getLogger("LegacyConnector/Pack").info("Dumped {} generated file(s) to {}", written, dir.toAbsolutePath());
        } catch (java.io.IOException | RuntimeException e) {
            LoggerFactory.getLogger("LegacyConnector/Pack").warn("Could not dump the generated pack to {}: {}", dir.toAbsolutePath(), e.toString());
        }
    }

    static final class TagFileMap extends TreeMap<String, Supplier<byte[]>> {
        static boolean isTag(String path) {
            return path.startsWith("data/") && path.contains("/tags/") && path.endsWith(".json");
        }

        @Override
        public Supplier<byte[]> put(String key, Supplier<byte[]> value) {
            Supplier<byte[]> old = super.get(key);
            if (old == null || value == null || !isTag(key)) return super.put(key, value);
            return super.put(key, union(old, value));
        }

        @Override
        public Supplier<byte[]> merge(String key, Supplier<byte[]> value, java.util.function.BiFunction<? super Supplier<byte[]>, ? super Supplier<byte[]>, ? extends Supplier<byte[]>> fn) {
            if (!isTag(key)) return super.merge(key, value, fn);
            Supplier<byte[]> old = super.get(key);
            Supplier<byte[]> merged = old == null ? value : union(old, value);
            super.put(key, merged);
            return merged;
        }

        static Supplier<byte[]> union(Supplier<byte[]> a, Supplier<byte[]> b) {
            return () -> {
                byte[] x = a.get(), y = b.get();
                try {
                    com.google.gson.JsonObject jx = com.google.gson.JsonParser.parseString(new String(x, StandardCharsets.UTF_8)).getAsJsonObject();
                    com.google.gson.JsonObject jy = com.google.gson.JsonParser.parseString(new String(y, StandardCharsets.UTF_8)).getAsJsonObject();
                    com.google.gson.JsonObject out = new com.google.gson.JsonObject();
                    boolean replace = (jx.has("replace") && jx.get("replace").getAsBoolean()) || (jy.has("replace") && jy.get("replace").getAsBoolean());
                    out.addProperty("replace", replace);
                    com.google.gson.JsonArray values = new com.google.gson.JsonArray();
                    Set<String> seen = new HashSet<>();
                    for (com.google.gson.JsonObject j : List.of(jx, jy)) {
                        if (!j.has("values")) continue;
                        for (com.google.gson.JsonElement v : j.getAsJsonArray("values")) {
                            String id = v.isJsonObject() ? v.getAsJsonObject().get("id").getAsString() : v.getAsString();
                            if (seen.add(id)) values.add(v);
                        }
                    }
                    out.add("values", values);
                    return out.toString().getBytes(StandardCharsets.UTF_8);
                } catch (RuntimeException e) {
                    return y;
                }
            };
        }
    }
}
