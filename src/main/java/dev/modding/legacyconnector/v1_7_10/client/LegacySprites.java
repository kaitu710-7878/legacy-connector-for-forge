package dev.modding.legacyconnector.v1_7_10.client;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import legacyconnector.v1_7_10.net.minecraft.client.renderer.texture.TextureAtlasSprite;
import legacyconnector.v1_7_10.net.minecraft.client.renderer.texture.TextureMap;
import legacyconnector.v1_7_10.net.minecraft.client.resources.IResource;
import legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManager;
import legacyconnector.v1_7_10.net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.ModList;
import dev.modding.legacyconnector.core.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sprites that legacy mods build themselves (a {@code TextureAtlasSprite} with a custom loader registered through
 * {@code TextureMap.setTextureEntry}, as Railcraft's unstitched sprite sheets): when the resource pack is generated
 * their loader runs against the mods' own resources and the resulting pixels are written as ordinary textures that the
 * generated models reference. An animated result becomes a vertical strip with an animation description.
 */
public final class LegacySprites {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/Sprites");

    private LegacySprites() {}

    /** Mods' resources by legacy resource location (the generated pack is not readable while it is being built). */
    private static int reportedMissing;

    public static final class ModResources extends legacyconnector.v1_7_10.net.minecraft.client.resources.SimpleReloadableResourceManager {
        public ModResources() {
            var vanilla = new legacyconnector.v1_7_10.net.minecraft.client.resources.FallbackResourceManager(
                    legacyconnector.v1_7_10.net.minecraft.client.resources.ResourcePackRepository.INSTANCE.rprMetadataSerializer);
            vanilla.addResourcePack(legacyconnector.v1_7_10.net.minecraft.client.resources.DefaultResourcePack.mcc$INSTANCE);
            domainResourceManagers.put("minecraft", vanilla);
        }

        @Override
        public Set getResourceDomains() {
            return Set.of();
        }

        /** The game's listeners (shared: {@code Minecraft.getResourceManager()} is the one manager mods register with). */
        private static final java.util.List<legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManagerReloadListener> LISTENERS =
                new java.util.concurrent.CopyOnWriteArrayList<>();
        /** Listeners whose registration call is still queued for the render thread. */
        private static final Set<legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManagerReloadListener> PENDING =
                java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
        /** How many listeners were registered when the first atlas stitch ran (after preInit); -1 before it. */
        private static volatile int beforeFirstStitch = -1;

        /** As 1.7.10: a listener is told right away, and again whenever the game reloads. */
        @Override
        public void registerReloadListener(legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManagerReloadListener listener) {
            LISTENERS.add(listener);
            notify(listener);
        }

        @Override
        public void reloadResources(List resourcePacks) {
            for (var l : LISTENERS) notify(l);
        }

        /** The first legacy atlas stitch runs now (Assets1710.firstStitch): listeners registered so far came in preInit. */
        public static void mcc$firstStitch() {
            if (beforeFirstStitch < 0) beforeFirstStitch = LISTENERS.size();
        }

        /**
         * A 1.7.10 resource reload, which the generated pack's build stands for: the manager told its listeners in registration
         * order, and the texture manager (registered by startGame right after preInit) restitched the atlases among them. So a
         * listener registered in preInit ran before {@code TextureStitchEvent.Pre}, one registered later ran after it.
         * {@code beforeStitch} picks the half. LOTR's item renderer manager builds new large-item renderers on every reload and
         * registers their icons in its Pre handler: told after the stitch (its registration call queued for the render thread
         * ran after both stitches here) every LOTR large weapon kept a null icon and was invisible in hand.
         * Render thread only (listeners upload textures with raw GL); elsewhere the old behaviour stays.
         */
        public static void mcc$reload(boolean beforeStitch) {
            if (!com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()) return;
            ModResources manager = mcc$manager();
            if (manager == null) return;
            int split = beforeFirstStitch < 0 ? LISTENERS.size() : Math.min(beforeFirstStitch, LISTENERS.size());
            var all = List.copyOf(LISTENERS);
            for (int i = beforeStitch ? 0 : split, end = beforeStitch ? split : all.size(); i < end; i++) {
                var listener = all.get(i);
                PENDING.remove(listener); // this reload replaces its queued registration call
                manager.notifyNow(listener);
            }
        }

        private static ModResources mcc$manager() {
            var rm = legacyconnector.v1_7_10.net.minecraft.client.Minecraft.getMinecraft().getResourceManager();
            return rm instanceof ModResources m ? m : null;
        }

        /**
         * 1.7.10 loaded mods on the GL thread, so listeners upload textures with raw GL calls (Decocraft); here mods
         * register them from NeoForge's loading threads, which have no GL context (a driver call aborts the JVM). Off
         * the render thread the call is queued for it (and dropped if a reload told the listener first).
         */
        private void notify(legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManagerReloadListener listener) {
            if (com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()) {
                notifyNow(listener);
            } else {
                PENDING.add(listener);
                com.mojang.blaze3d.systems.RenderSystem.recordRenderCall(() -> {
                    if (PENDING.remove(listener)) notifyNow(listener);
                });
            }
        }

        private void notifyNow(legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManagerReloadListener listener) {
            try {
                listener.onResourceManagerReload(this);
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("A legacy resource reload listener failed", e);
            }
        }

        private static final ThreadLocal<Set<String>> BUILD_MISSES = new ThreadLocal<>();

        private static final class FastResourceNotFoundException extends java.io.FileNotFoundException {
            FastResourceNotFoundException(String s) {
                super(s);
            }

            @Override
            public Throwable fillInStackTrace() {
                return this;
            }
        }

        public static void mcc$clearBuildMisses() {
            BUILD_MISSES.remove();
        }

        @Override
        public IResource getResource(ResourceLocation location) throws IOException {
            String ns = Ids.namespace(location.getResourceDomain());
            String path = Ids.normalizePath(location.getResourcePath());
            String rawPath = location.getResourcePath();
            boolean mcmetaProbe = rawPath.endsWith(".mcmeta");
            boolean building = dev.modding.legacyconnector.core.pack.GeneratedPack.building();
            String missKey = null;
            Set<String> misses = null;
            if (building) {
                misses = BUILD_MISSES.get();
                if (misses == null) BUILD_MISSES.set(misses = new java.util.HashSet<>());
                missKey = ns + ":" + rawPath;
                if (misses.contains(missKey)) {
                    throw mcmetaProbe
                            ? new FastResourceNotFoundException(location.getResourceDomain() + ":" + rawPath)
                            : new java.io.FileNotFoundException(location.getResourceDomain() + ":" + rawPath);
                }
            }
            // packs mods added at run time come first (reloadResourcePack, defaultResourcePacks)
            IResource added = LegacyResourcePacks.find(location);
            if (added != null) return added;
            for (var file : filesWith(ns)) {
                // Legacy resource names are case sensitive (structures/ntmruinsA.nbt); the generated pack lower-cases.
                Path p = file.getFile().findResource("assets", ns, rawPath);
                if (p == null || !Files.isRegularFile(p)) p = file.getFile().findResource("assets", ns, path);
                if (p != null && Files.isRegularFile(p)) {
                    byte[] bytes = legacyFontPixels(ns, path, Files.readAllBytes(p));
                    String name = file.getFile().getFileName();
                    Path metaPath = p.resolveSibling(p.getFileName() + ".mcmeta");
                    byte[] meta = Files.isRegularFile(metaPath) ? Files.readAllBytes(metaPath) : null;
                    return new IResource() {
                        @Override
                        public InputStream getInputStream() {
                            return new java.io.ByteArrayInputStream(bytes);
                        }

                        @Override
                        public boolean hasMetadata() {
                            return meta != null;
                        }

                        /** The .mcmeta next to the file ("animation", "texture"), as mods read it to animate their own sprites. */
                        @Override
                        public legacyconnector.v1_7_10.net.minecraft.client.resources.data.IMetadataSection getMetadata(String section) {
                            return meta == null ? null : legacyconnector.v1_7_10.net.minecraft.client.resources.data.IMetadataSerializer.mcc$parse(meta, section);
                        }

                        @Override
                        public String getResourcePackName() {
                            return name;
                        }
                    };
                }
            }
            // a file only a mod's custom pack has (getCustomResourcePackClass: Fisk's Heroes serves its HeroPacks' renderers, models
            // and textures from it); 1.7.10 kept that pack among the game's packs
            var custom = dev.modding.legacyconnector.v1_7_10.LegacyModPacks.customPackWith(location);
            if (custom != null) return LegacyResourcePacks.resource(custom, location);
            // A name a mod derived from getIconName() carries the atlas folder twice here ("items/weedwoodsword" + the loader's own
            // "textures/items/"): 1.7.10 returned the registered name without it. Retry with the folder once.
            if (rawPath.startsWith("textures/items/items/") || rawPath.startsWith("textures/blocks/blocks/")) {
                String once = rawPath.replaceFirst("^textures/(items|blocks)/\\1/", "textures/$1/");
                if (!once.equals(rawPath)) return getResource(new ResourceLocation(location.getResourceDomain(), once));
            }
            byte[] fallback = modernResource(ns, path);
            if (fallback != null) {
                byte[] bytes = legacyFontPixels(ns, path, fallback);
                return new IResource() {
                    @Override
                    public InputStream getInputStream() {
                        return new java.io.ByteArrayInputStream(bytes);
                    }

                    @Override
                    public boolean hasMetadata() {
                        return false;
                    }

                    @Override
                    public String getResourcePackName() {
                        return "minecraft";
                    }
                };
            }
            if (misses != null && missKey != null) misses.add(missKey);
            // the first few real misses (optional .mcmeta probes are routine for static textures, not missing assets)
            if (!mcmetaProbe && reportedMissing < 10) {
                reportedMissing++;
                LOG.warn("Legacy resource {}:{} (assets/{}/{}) not found in {} mod files", location.getResourceDomain(),
                        location.getResourcePath(), ns, path, ModList.get().getModFiles().size());
            }
            throw mcmetaProbe
                    ? new FastResourceNotFoundException(location.getResourceDomain() + ":" + location.getResourcePath())
                    : new java.io.FileNotFoundException(location.getResourceDomain() + ":" + location.getResourcePath());
        }

        private static final java.util.Map<String, List<net.minecraftforge.forgespi.language.IModFileInfo>> FILES_WITH = new java.util.concurrent.ConcurrentHashMap<>();

        /**
         * The mod files with an assets folder for the namespace, in load order. GregTech asks for each of its thousands of textures; asking every
         * file of a large pack (several hundred) for each took most of the time of an icon pass.
         */
        private static List<net.minecraftforge.forgespi.language.IModFileInfo> filesWith(String ns) {
            return FILES_WITH.computeIfAbsent(ns, n -> {
                List<net.minecraftforge.forgespi.language.IModFileInfo> out = new java.util.ArrayList<>();
                for (var file : ModList.get().getModFiles()) {
                    Path dir = file.getFile().findResource("assets", n);
                    if (dir != null && Files.isDirectory(dir)) out.add(file);
                }
                return List.copyOf(out);
            });
        }

        private static final java.util.Map<String, byte[]> LEGACY_FONTS = new java.util.concurrent.ConcurrentHashMap<>();

        /**
         * 1.7.10's font textures were black where transparent; today's are transparent white. Mods with a copy of 1.7.10's
         * FontRenderer (Thaumcraft's Thaumonomicon) measure glyphs by the blue channel, so every glyph measured 9 pixels and
         * book text wrapped after a few words and ran off the page. Vanilla font textures are handed out the 1.7.10 way.
         */
        public static byte[] legacyFontPixels(String ns, String path, byte[] png) {
            if (!ns.equals("minecraft") || !path.startsWith("textures/font/") || !path.endsWith(".png")) return png;
            return LEGACY_FONTS.computeIfAbsent(path + "#" + png.length, k -> {
                try {
                    var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
                    if (image == null) return png;
                    var out = new java.awt.image.BufferedImage(image.getWidth(), image.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
                    for (int y = 0; y < image.getHeight(); y++) {
                        for (int x = 0; x < image.getWidth(); x++) {
                            int argb = image.getRGB(x, y);
                            out.setRGB(x, y, (argb >>> 24) == 0 ? 0 : argb);
                        }
                    }
                    var bytes = new java.io.ByteArrayOutputStream();
                    javax.imageio.ImageIO.write(out, "png", bytes);
                    return bytes.toByteArray();
                } catch (IOException | RuntimeException e) {
                    return png;
                }
            });
        }

        public static boolean vanillaTextureExists(String ns, String path) {
            return readModern(ns, path) != null;
        }

        static byte[] readModern(String ns, String path) {
            try {
                var mc = net.minecraft.client.Minecraft.getInstance();
                if (mc == null) return null;
                var id = new net.minecraft.resources.ResourceLocation(ns, path);
                if ("minecraft".equals(ns) || "realms".equals(ns)) {
                    // The vanilla pack is readable from the start of mod loading; the resource manager only after the first reload.
                    var vanilla = mc.getVanillaPackResources().getResource(net.minecraft.server.packs.PackType.CLIENT_RESOURCES, id);
                    if (vanilla != null) {
                        try (InputStream in = vanilla.get()) {
                            return in.readAllBytes();
                        }
                    }
                }
                var rm = mc.getResourceManager();
                if (rm == null || !rm.getNamespaces().contains(ns)) return null;
                var found = rm.getResource(id);
                if (found.isPresent()) {
                    try (InputStream in = found.get().open()) {
                        return in.readAllBytes();
                    }
                }
            } catch (Exception | LinkageError e) {
                // not available this early, or not a valid location
            }
            return null;
        }

        /** The game's own file at its 1.7.10 place under {@code assets/minecraft/}, as that version had it; null when there is none (or not this early). */
        public static byte[] vanilla(String path) {
            byte[] found = modernResource("minecraft", path);
            return found == null ? null : legacyFontPixels("minecraft", path, found);
        }

        /** Assets of the running game (vanilla textures and the like); 1.7.10's glyph widths, which 1.21 no longer ships. */
        private static byte[] modernResource(String ns, String path) {
            byte[] direct = readModern(ns, path);
            if (direct != null) return direct;
            if (ns.equals("minecraft")) {
                // Vanilla files that moved (textures/entity/steve.png): the fallback skin of downloaded player skins, which
                // Witchery's corpses, reflections and player copies show until the download is done.
                var moved = TextureLocations.modern(ns, path);
                if (!moved.getPath().equals(path)) {
                    byte[] renamed = readModern(moved.getNamespace(), moved.getPath());
                    if (renamed != null) return renamed;
                }
            }
            // Vanilla textures under their 1.7.10 names (textures/blocks/planks_oak.png) live under other names now.
            if (ns.equals("minecraft") && path.endsWith(".png")) {
                boolean block = path.startsWith("textures/blocks/");
                if (block || path.startsWith("textures/items/")) {
                    String legacyName = path.substring(path.indexOf('/', "textures/".length()) + 1, path.length() - 4);
                    String modern = dev.modding.legacyconnector.v1_7_10.Assets1710.texture((block ? "blocks/" : "items/") + legacyName, block);
                    int colon = modern.indexOf(':');
                    byte[] renamed = readModern(modern.substring(0, colon), "textures/" + modern.substring(colon + 1) + ".png");
                    if (renamed != null) return renamed;
                }
            }
            // Mantle's book font and others read these when they start, before the generated pack is loaded.
            if (ns.equals("minecraft") && path.equals("font/glyph_sizes.bin")) return LegacyFontPages.glyphSizes();
            if (ns.equals("minecraft") && path.matches("textures/font/unicode_page_[0-9a-f]{2}\\.png")) {
                return LegacyFontPages.page(Integer.parseInt(path.substring("textures/font/unicode_page_".length(), path.length() - 4), 16));
            }
            return null;
        }

        @Override
        public List getAllResources(ResourceLocation location) throws IOException {
            return List.of(getResource(location));
        }
    }

    private static final java.util.Set<String> FAILURES = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static final java.util.concurrent.atomic.AtomicInteger SKIPPED = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * The sprite a custom loader mapped this one onto instead of loading it: through {@code copyFrom}, or, as IC2 does,
     * a field of the sprite class holding another sprite.
     */
    private static TextureAtlasSprite aliasOf(TextureAtlasSprite sprite) {
        if (sprite.mcc$copySource != null) return sprite.mcc$copySource;
        for (Class<?> c = sprite.getClass(); c != null && c != TextureAtlasSprite.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (!TextureAtlasSprite.class.isAssignableFrom(f.getType()) || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    if (f.get(sprite) instanceof TextureAtlasSprite other && other != sprite) return other;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // not readable; try the next field
                }
            }
        }
        return null;
    }

    private record Built(byte[] png, byte[] meta) {}

    /** The bytes of a texture file in the mod files (e.g. {@code textures/blocks/oreCopper.png} of "IC2"), or null if there is none. */
    /** Whether a mod file has the legacy resource {@code assets/<domain>/<path>} (names as given, or normalised). */
    public static boolean modTextureExists(String domain, String path) {
        String ns = Ids.namespace(domain);
        String normalized = Ids.normalizePath(path);
        for (var file : ModList.get().getModFiles()) {
            Path p = file.getFile().findResource("assets", ns, path);
            if (p != null && Files.isRegularFile(p)) return true;
            p = file.getFile().findResource("assets", ns, normalized);
            if (p != null && Files.isRegularFile(p)) return true;
        }
        return false;
    }

    static byte[] modTexture(String domain, String path) {
        try (InputStream in = new ModResources().getResource(new ResourceLocation(domain, path)).getInputStream()) {
            return in.readAllBytes();
        } catch (IOException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** A texture of the running game (vanilla pack), or null. */
    static byte[] vanillaTexture(String path) {
        return ModResources.readModern("minecraft", path);
    }

    private static final ClassValue<Boolean> DECLARES_CHECK = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Class<?> k = type; k != null && k != TextureAtlasSprite.class; k = k.getSuperclass()) {
                try {
                    k.getDeclaredMethod("hasCustomLoader", legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManager.class, ResourceLocation.class);
                    return true;
                } catch (NoSuchMethodException ignored) {
                    // look further up
                } catch (LinkageError e) {
                    return true;
                }
            }
            return false;
        }
    };

    /** Whether the sprite class (a mod's) declares hasCustomLoader itself: a 1.7.10 loader. */
    private static boolean declaresCustomLoaderCheck(Class<?> type) {
        return DECLARES_CHECK.get(type);
    }

    public static void bake(TextureMap map, boolean block, Map<String, Supplier<byte[]>> out) {
        ModResources resources = new ModResources();
        String folder = block ? "blocks" : "items";
        int[] built = {0, 0};
        Map<TextureAtlasSprite, Built> done = new java.util.IdentityHashMap<>();
        for (var entry : map.mcc$sprites().entrySet()) {
            String name = entry.getKey();
            TextureAtlasSprite sprite = entry.getValue();
            try {
                int colon = name.indexOf(':');
                String domain = colon < 0 ? "minecraft" : name.substring(0, colon);
                String path = colon < 0 ? name : name.substring(colon + 1);
                // Forge hands custom loaders the plain name; they build the texture path themselves.
                ResourceLocation location = new ResourceLocation(domain, path);
                if (!sprite.hasCustomLoader(resources, location)) continue;
                built[1]++;
                // Forge: load() returning false means "loaded, stitch it"; true means the loader skipped the sprite.
                // 1.7.10's Forge reads true as "the loader handled it", 1.6.4's IC2 returns true for a sprite it loaded and false for one it
                // mapped onto another: what counts is whether frames came out.
                // 1.6.4's TextureMap handed loaders the complete path (IC2 cuts "name:2.png" at the colon and keeps the extension); sprites
                // with a hasCustomLoader of their own are 1.7.10 ones, which get the plain name.
                ResourceLocation handed = declaresCustomLoaderCheck(sprite.getClass()) ? location
                        : new ResourceLocation(domain, "textures/" + folder + "/" + path + ".png");
                boolean loaderResult = sprite.load(resources, handed);
                if (sprite.getFrameCount() == 0 && (loaderResult || aliasOf(sprite) != null)) {
                    // The loader found the same texture already loaded and aliased it (IC2 does for repeated sides): the model
                    // names this sprite, so it gets the same picture.
                    if (SKIPPED.incrementAndGet() <= 8) {
                        LOG.info("Custom loader skipped sprite {} (icon name {}, copied from {}, {} frames, {}x{})", name, sprite.getIconName(),
                                sprite.mcc$copySource == null ? null : sprite.mcc$copySource.getIconName(), sprite.getFrameCount(), sprite.getIconWidth0(), sprite.getIconHeight0());
                    }
                    Built source = done.get(aliasOf(sprite));
                    if (source != null) {
                        String aliasId = sprite.mcc$modernName();
                        int c = aliasId.indexOf(':');
                        String aliasFile = "assets/" + aliasId.substring(0, c) + "/textures/" + aliasId.substring(c + 1) + ".png";
                        out.putIfAbsent(aliasFile, () -> source.png());
                        if (source.meta() != null) out.putIfAbsent(aliasFile + ".mcmeta", () -> source.meta());
                        built[0]++;
                    }
                    continue;
                }
                if (sprite.getFrameCount() == 0) {
                    LOG.warn("Custom loader of sprite {} produced no frames", name);
                    continue;
                }
                int[][] first = sprite.getFrameTextureData(0);
                int w = Math.max(1, sprite.getIconWidth0()), h = Math.max(1, sprite.getIconHeight0());
                int frames = sprite.getFrameCount();
                BufferedImage image = new BufferedImage(w, h * frames, BufferedImage.TYPE_INT_ARGB);
                for (int f = 0; f < frames; f++) {
                    int[] pixels = sprite.getFrameTextureData(f)[0];
                    if (pixels.length >= w * h) image.setRGB(0, f * h, w, h, pixels, 0, w);
                }
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                javax.imageio.ImageIO.write(image, "png", png);
                byte[] bytes = png.toByteArray();
                String id = sprite.mcc$modernName(); // modern id "ns:blocks/name"
                int idColon = id.indexOf(':');
                String file = "assets/" + id.substring(0, idColon) + "/textures/" + id.substring(idColon + 1) + ".png";
                built[0]++;
                out.putIfAbsent(file, () -> bytes);
                byte[] meta = frames > 1 ? "{\"animation\":{\"frametime\":2}}".getBytes(java.nio.charset.StandardCharsets.UTF_8) : null;
                if (meta != null) out.putIfAbsent(file + ".mcmeta", () -> meta);
                done.put(sprite, new Built(bytes, meta));
            } catch (IOException | RuntimeException | LinkageError e) {
                // The first failure of each kind comes with its stack: the exception alone ("NullPointerException") hides the cause.
                if (FAILURES.add(e.getClass().getName() + ":" + String.valueOf(e.getCause()) + ":" + (e.getStackTrace().length > 0 ? e.getStackTrace()[0] : ""))) {
                    LOG.warn("Could not build sprite {} ({})", name, folder, e);
                } else {
                    LOG.warn("Could not build sprite {} ({}): {}", name, folder, e.toString());
                }
            }
        }
        if (built[1] > 0) LOG.info("Built {} of {} custom-loaded {} sprites", built[0], built[1], folder);
        int clear = 0;
        for (var entry : map.mcc$sprites().entrySet()) {
            try {
                if (clearIcon(entry.getKey(), entry.getValue(), folder, resources, out)) clear++;
            } catch (IOException | RuntimeException | LinkageError e) {
                // keeps the missing texture
            }
        }
        if (clear > 0) LOG.info("{} {} icon(s) named as see-through have no texture file: drawn fully transparent", clear, folder);
    }

    /** The last part of an icon name that says the icon is meant to show nothing (an invisible block's or a machine's particle icon). */
    private static final java.util.regex.Pattern CLEAR_NAME =
            java.util.regex.Pattern.compile("(?i)(transparent|transparency|invisible|invis|blank|blankicon|blank_?icon|empty|clear|nothing|fakeair|air)");

    private static volatile byte[] clearPng;

    /**
     * An icon whose name says it is see-through ("chromaticraft:transparent", Botania's "fakeair", "blankicon") but whose file the mod does not
     * ship (ChromatiCraft keeps its transparent.png under icons/, its machines register "chromaticraft:transparent" for particles) gets a fully
     * transparent picture instead of the missing-texture checkerboard: the name states what the mod meant to show.
     */
    private static boolean clearIcon(String name, TextureAtlasSprite sprite, String folder, ModResources resources, Map<String, Supplier<byte[]>> out)
            throws IOException {
        int colon = name.indexOf(':');
        String domain = colon < 0 ? "minecraft" : name.substring(0, colon);
        String path = colon < 0 ? name : name.substring(colon + 1);
        String last = path.substring(path.lastIndexOf('/') + 1);
        if (!CLEAR_NAME.matcher(last).matches()) return false;
        if (sprite.hasCustomLoader(resources, new ResourceLocation(domain, path))) return false;
        if (modTexture(domain, "textures/" + folder + "/" + path + ".png") != null) return false;
        String id = sprite.mcc$modernName();
        int idColon = id.indexOf(':');
        if (idColon < 0) return false;
        String file = "assets/" + id.substring(0, idColon) + "/textures/" + id.substring(idColon + 1) + ".png";
        if (clearPng == null) {
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", png);
            clearPng = png.toByteArray();
        }
        byte[] bytes = clearPng;
        return out.putIfAbsent(file, () -> bytes) == null;
    }
}
