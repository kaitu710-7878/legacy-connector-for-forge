package legacyconnector.v1_7_10.net.minecraft.client.renderer;

/** The world renderer; mods only ask it to redraw blocks after their tile entities changed. */
public class RenderGlobal {
    public RenderGlobal() {
    }

    /** 1.6.4 shape {@code new RenderGlobal(mc)}: the modern renderer is the game's own. */
    public RenderGlobal(legacyconnector.v1_7_10.net.minecraft.client.Minecraft mc) {
    }

    /** 1.5.2 shape {@code new RenderGlobal(mc, textureManager)}. */
    public RenderGlobal(legacyconnector.v1_7_10.net.minecraft.client.Minecraft mc, legacyconnector.v1_7_10.net.minecraft.client.renderer.texture.TextureManager textures) {
    }

    /**
     * Block-breaking progress by breaker id: a live view of the modern renderer's (mods find the 1.7.10 field by reflection and
     * read the cracking blocks from it).
     */
    private final java.util.Map damagedBlocks = new DamagedBlocks();
    /** Tile entities 1.7.10 rendered this frame (its chunk renderers filled it); the modern renderer keeps its own. */
    public java.util.List tileEntities = new java.util.ArrayList();

    /** The jukebox sounds playing, by position (1.7.10's {@code mapSoundPositions}; mods that play records of their own put theirs in). */
    public java.util.Map mapSoundPositions = new java.util.HashMap();
    /** The block renderer of the world renderer (1.4.7 {@code globalRenderBlocks}): tile entity renderers draw whole blocks with it (Xycraft's iron plate); its world is the tile entity's. */
    public RenderBlocks renderBlocksRg = new RenderBlocks();
    /** 1.7.10's chunk section renderers: the modern renderer has its own, so this is empty. */
    private WorldRenderer[] worldRenderers = new WorldRenderer[0];
    private java.util.List worldRenderersToUpdate = new java.util.ArrayList();
    /** The client world the renderer draws ({@code RenderGlobal.theWorld}): a phantom field read through the game's current level, so a {@code DrawBlockHighlightEvent} handler can use {@code event.context.theWorld}. */
    @Deprecated
    public legacyconnector.v1_7_10.net.minecraft.client.multiplayer.WorldClient theWorld;
    /** {@code RenderGlobal.mc}: the game instance, as with {@code Minecraft.getMinecraft()}. */
    @Deprecated
    public legacyconnector.v1_7_10.net.minecraft.client.Minecraft mc;

    /**
     * 1.7.10 drew the chunk display lists of a render pass here; the modern level renderer draws the sections itself, so nothing is left to do (a
     * coremod hook that stands in for this call runs at the modern pass, CoremodSitesRender.CHUNK_PASS, and then calls it).
     */
    public void renderAllRenderLists(int pass, double partialTicks) {
    }

    /** The world a mod bound to its own instance ({@code setWorldAndLoadRenderers}); null: the client's world. */
    private legacyconnector.v1_7_10.net.minecraft.client.multiplayer.WorldClient mcc$boundWorld;

    /**
     * 1.7.10's chunk pass: sorts the visible chunks and draws their lists of {@code pass} (0: solid and cutout, 1: translucent). The game's
     * own instance draws nothing (the modern renderer has drawn the frame). A mod's own instance bound to the client's world (a second view
     * of the world: a portal, a mirror, a camera screen) draws those layers under the camera the mod loaded, from the viewer's position
     * (see client/SecondWorldView).
     */
    /** 1.7.10 bound the renderer to a world and rebuilt its lists; the modern renderer's chunks follow the client level. */
    public void setWorldAndLoadRenderers(legacyconnector.v1_7_10.net.minecraft.client.multiplayer.WorldClient world) {
        mcc$set$theWorld(this, world);
    }

    public int sortAndRender(legacyconnector.v1_7_10.net.minecraft.entity.EntityLivingBase viewer, int pass, double partialTicks) {
        var mc = legacyconnector.v1_7_10.net.minecraft.client.Minecraft.getMinecraft();
        if (viewer == null || mc == null || this == mc.renderGlobal) return 0;
        var world = legacyconnector.v1_7_10.net.minecraft.client.Minecraft.mcc$get$theWorld(mc);
        if (world == null || mcc$boundWorld != null && mcc$boundWorld != world) return 0;
        var camera = viewer.mcc$entity;
        if (pass == 0) {
            int n = dev.modding.legacyconnector.client.SecondWorldView.drawLayer(dev.modding.legacyconnector.client.SecondWorldView.SOLID, camera, partialTicks);
            n += dev.modding.legacyconnector.client.SecondWorldView.drawLayer(dev.modding.legacyconnector.client.SecondWorldView.CUTOUT_MIPPED, camera, partialTicks);
            return n + dev.modding.legacyconnector.client.SecondWorldView.drawLayer(dev.modding.legacyconnector.client.SecondWorldView.CUTOUT, camera, partialTicks);
        }
        return pass == 1 ? dev.modding.legacyconnector.client.SecondWorldView.drawLayer(dev.modding.legacyconnector.client.SecondWorldView.TRANSLUCENT, camera, partialTicks) : 0;
    }

    public static legacyconnector.v1_7_10.net.minecraft.client.multiplayer.WorldClient mcc$get$theWorld(RenderGlobal self) {
        return legacyconnector.v1_7_10.net.minecraft.client.Minecraft.mcc$get$theWorld(legacyconnector.v1_7_10.net.minecraft.client.Minecraft.getMinecraft());
    }

    public static void mcc$set$theWorld(RenderGlobal self, legacyconnector.v1_7_10.net.minecraft.client.multiplayer.WorldClient world) {
        // the game's instance draws the current level; a mod's own instance remembers its world (see sortAndRender)
        var mc = legacyconnector.v1_7_10.net.minecraft.client.Minecraft.getMinecraft();
        if (mc == null || self != mc.renderGlobal) self.mcc$boundWorld = world;
    }

    public static legacyconnector.v1_7_10.net.minecraft.client.Minecraft mcc$get$mc(RenderGlobal self) {
        return legacyconnector.v1_7_10.net.minecraft.client.Minecraft.getMinecraft();
    }

    public static void mcc$set$mc(RenderGlobal self, legacyconnector.v1_7_10.net.minecraft.client.Minecraft mc) {
    }

    public void markBlockForUpdate(int x, int y, int z) {
        markBlocksForUpdate(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1);
    }

    public void markBlockForRenderUpdate(int x, int y, int z) {
        markBlockForUpdate(x, y, z);
    }

    public void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {
        markBlocksForUpdate(x1 - 1, y1 - 1, z1 - 1, x2 + 1, y2 + 1, z2 + 1);
    }

    /** Client side of World.markBlockForUpdate / markBlockRangeForRenderUpdate. */
    public static void mcc$dirty(int x1, int y1, int z1, int x2, int y2, int z2) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        // the integrated server's thread runs legacy code that marks blocks too: the renderer is for the render thread
        if (!mc.isSameThread()) {
            // queued ranges are merged and marked once per frame (mcc$flushDirty): a mod that marks a chunk column per
            // biome cell queued hundreds of full-range walks behind one frame and froze the client for seconds
            PENDING.add(new int[] {x1, y1, z1, x2, y2, z2});
            return;
        }
        mcc$setDirty(x1, y1, z1, x2, y2, z2);
    }

    /**
     * Ranges queued from other threads, merged into one mark per frame. A mod that marks a chunk column per biome cell (HBM's biome
     * sync marks the same 16x16x256 range once per column: 256 queued walks of the range) froze the client for seconds on one packet;
     * merged, the union marks exactly the same sections in one walk. Flushed from ClientEvents1710 at RenderTickEvent.END.
     */
    private static final java.util.concurrent.ConcurrentLinkedQueue<int[]> PENDING = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** Marks the union of the queued ranges (the render thread only). */
    public static void mcc$flushDirty() {
        if (PENDING.isEmpty()) return;
        var mc = net.minecraft.client.Minecraft.getInstance();
        var renderer = mc.levelRenderer;
        if (renderer == null) { PENDING.clear(); return; }
        var level = mc.level;
        if (level == null) { PENDING.clear(); return; }
        int[] r;
        if (PENDING.size() == 1) {
            r = PENDING.poll();
            mcc$setDirty(r[0], r[1], r[2], r[3], r[4], r[5]);
            return;
        }
        // ponytail: a bounding box of the queued ranges; sub-ranges that cover nothing new cost only the sections they share
        var cam = mc.gameRenderer.getMainCamera().getBlockPosition();
        int reach = (mc.options.getEffectiveRenderDistance() + 1) * 16;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        while ((r = PENDING.poll()) != null) {
            int ax1 = Math.max(r[0], cam.getX() - reach), ax2 = Math.min(r[3], cam.getX() + reach);
            int ay1 = Math.max(r[1], level.getMinBuildHeight()), ay2 = Math.min(r[4], level.getMaxBuildHeight() - 1);
            int az1 = Math.max(r[2], cam.getZ() - reach), az2 = Math.min(r[5], cam.getZ() + reach);
            if (ax1 > ax2 || ay1 > ay2 || az1 > az2) continue;
            minX = Math.min(minX, ax1); maxX = Math.max(maxX, ax2);
            minY = Math.min(minY, ay1); maxY = Math.max(maxY, ay2);
            minZ = Math.min(minZ, az1); maxZ = Math.max(maxZ, az2);
        }
        if (minX > maxX) return;
        mcc$setDirty(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public void markBlocksForUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {
        mcc$setDirty(x1, y1, z1, x2, y2, z2);
    }

    /**
     * Marks the range dirty, cut to the rendered area: 1.7.10 only had renderers inside the view distance, so a range wider than that
     * (DragonAPI's rerenderAllChunksLazily marks 512 blocks around the player, about 65,000 sections, on every ChromatiCraft progression
     * packet) touched only those. The modern view area wraps coordinates outside it onto the same sections, so the whole range froze the
     * client for seconds while dirtying the same sections again and again; the cut range rebuilds exactly the sections that change.
     */
    private static void mcc$setDirty(int x1, int y1, int z1, int x2, int y2, int z2) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        var renderer = mc.levelRenderer;
        if (renderer == null) return;
        var level = mc.level;
        if (level != null) {
            var cam = mc.gameRenderer.getMainCamera().getBlockPosition();
            int reach = (mc.options.getEffectiveRenderDistance() + 1) * 16;
            x1 = Math.max(x1, cam.getX() - reach);
            x2 = Math.min(x2, cam.getX() + reach);
            z1 = Math.max(z1, cam.getZ() - reach);
            z2 = Math.min(z2, cam.getZ() + reach);
            y1 = Math.max(y1, level.getMinBuildHeight());
            y2 = Math.min(y2, level.getMaxBuildHeight() - 1);
            if (x1 > x2 || y1 > y2 || z1 > z2) return;
        }
        renderer.setBlocksDirty(x1, y1, z1, x2, y2, z2);
    }

    /** Rebuilds every chunk's geometry (mods call it after changing how their blocks draw, e.g. a config toggle). */
    public void loadRenderers() {
        var renderer = net.minecraft.client.Minecraft.getInstance().levelRenderer;
        if (renderer != null) renderer.allChanged();
    }

    public legacyconnector.v1_7_10.net.minecraft.client.particle.EntityFX doSpawnParticle(String name, double x, double y, double z, double vx, double vy, double vz) {
        return null;
    }

    public void spawnParticle(String name, double x, double y, double z, double vx, double vy, double vz) {
        doSpawnParticle(name, x, y, z, vx, vy, vz);
    }

    /** Shows (stage 0-9) or clears (any other stage) the cracks of a block being broken by {@code breakerId}. */
    public void destroyBlockPartially(int breakerId, int x, int y, int z, int stage) {
        var renderer = net.minecraft.client.Minecraft.getInstance().levelRenderer;
        if (renderer != null) renderer.destroyBlockProgress(breakerId, new net.minecraft.core.BlockPos(x, y, z), stage);
    }

    /**
     * 1.2.5 {@code RenderGlobal.updateClouds()}: one tick of cloud drift ({@code cloudTickCounter++}). The modern renderer drifts its clouds with its own tick counter, which is advanced
     * here, so a mod that ticks the world faster (sleeping) moves the clouds with it.
     */
    public void updateClouds() {
        Clouds.advance();
    }

    private static final class Clouds {
        private static final java.lang.reflect.Field TICKS = find();

        private static java.lang.reflect.Field find() {
            try {
                return net.minecraftforge.fml.util.ObfuscationReflectionHelper.findField(net.minecraft.client.renderer.LevelRenderer.class, "ticks");
            } catch (RuntimeException e) {
                return null;
            }
        }

        static void advance() {
            var renderer = net.minecraft.client.Minecraft.getInstance().levelRenderer;
            if (renderer == null || TICKS == null) return;
            try {
                TICKS.setInt(renderer, TICKS.getInt(renderer) + 1);
            } catch (IllegalAccessException ignored) {
                // the cloud drift stays as it was
            }
        }
    }

    /** The modern renderer tracks block entities and entities itself. */
    public void onStaticEntitiesChanged() {
    }

    /** Chunk sections are rebuilt by the modern renderer; nothing is left waiting here. */
    public boolean updateRenderers(legacyconnector.v1_7_10.net.minecraft.entity.EntityLivingBase viewer, boolean force) {
        return true;
    }

    /**
     * Draws the vanilla sky (mods' sky renderers call it before or after their own layers): the modern renderer draws it when no
     * legacy sky replaces it, so there is nothing to add here.
     */
    public void renderSky(float partialTicks) {
    }

    /** Draws the 12 edges of a box with the Tessellator ({@code color} RGB, or -1 to keep the current colour). */
    public static void drawOutlinedBoundingBox(legacyconnector.v1_7_10.net.minecraft.util.AxisAlignedBB box, int color) {
        Tessellator t = Tessellator.mcc$get$instance();
        t.startDrawing(3);
        if (color != -1) t.setColorOpaque_I(color);
        t.addVertex(box.minX, box.minY, box.minZ);
        t.addVertex(box.maxX, box.minY, box.minZ);
        t.addVertex(box.maxX, box.minY, box.maxZ);
        t.addVertex(box.minX, box.minY, box.maxZ);
        t.addVertex(box.minX, box.minY, box.minZ);
        t.draw();
        t.startDrawing(3);
        if (color != -1) t.setColorOpaque_I(color);
        t.addVertex(box.minX, box.maxY, box.minZ);
        t.addVertex(box.maxX, box.maxY, box.minZ);
        t.addVertex(box.maxX, box.maxY, box.maxZ);
        t.addVertex(box.minX, box.maxY, box.maxZ);
        t.addVertex(box.minX, box.maxY, box.minZ);
        t.draw();
        t.startDrawing(1);
        if (color != -1) t.setColorOpaque_I(color);
        t.addVertex(box.minX, box.minY, box.minZ);
        t.addVertex(box.minX, box.maxY, box.minZ);
        t.addVertex(box.maxX, box.minY, box.minZ);
        t.addVertex(box.maxX, box.maxY, box.minZ);
        t.addVertex(box.maxX, box.minY, box.maxZ);
        t.addVertex(box.maxX, box.maxY, box.maxZ);
        t.addVertex(box.minX, box.minY, box.maxZ);
        t.addVertex(box.minX, box.maxY, box.maxZ);
        t.draw();
    }

    /** The outline of the block the player looks at (pass 0 only), in translucent black, relative to the player's eye position. */
    public void drawSelectionBox(legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player,
            legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition hit, int pass, float partialTicks) {
        if (pass != 0 || hit == null || hit.typeOfHit != legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition.MovingObjectType.BLOCK) return;
        var world = legacyconnector.v1_7_10.net.minecraft.client.Minecraft.mcc$get$theWorld(legacyconnector.v1_7_10.net.minecraft.client.Minecraft.getMinecraft());
        if (world == null) return;
        var block = world.getBlock(hit.blockX, hit.blockY, hit.blockZ);
        if (block.getMaterial() == legacyconnector.v1_7_10.net.minecraft.block.material.Material.air) return;
        legacyconnector.v1_7_10.org.lwjgl.opengl.GL11.glColor4f(0.0F, 0.0F, 0.0F, 0.4F);
        block.setBlockBoundsBasedOnState(world, hit.blockX, hit.blockY, hit.blockZ);
        var e = (legacyconnector.v1_7_10.net.minecraft.entity.Entity) player;
        double x = legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$lastTickPosX(e)
                + (legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$posX(e) - legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$lastTickPosX(e)) * partialTicks;
        double y = legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$lastTickPosY(e)
                + (legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$posY(e) - legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$lastTickPosY(e)) * partialTicks;
        double z = legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$lastTickPosZ(e)
                + (legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$posZ(e) - legacyconnector.v1_7_10.net.minecraft.entity.Entity.mcc$get$lastTickPosZ(e)) * partialTicks;
        var box = block.getSelectedBoundingBoxFromPool(world, hit.blockX, hit.blockY, hit.blockZ);
        if (box != null) drawOutlinedBoundingBox(box.expand(0.002D, 0.002D, 0.002D).getOffsetBoundingBox(-x, -y, -z), -1);
    }

    /** {@link #damagedBlocks}: the modern renderer's blocks being broken, as 1.7.10 progress entries (read only). */
    private static final class DamagedBlocks extends java.util.AbstractMap<Integer, DestroyBlockProgress> {
        private static java.lang.reflect.Field field;
        private static boolean failed;

        @SuppressWarnings("unchecked")
        private static it.unimi.dsi.fastutil.ints.Int2ObjectMap<net.minecraft.server.level.BlockDestructionProgress> modern() {
            var renderer = net.minecraft.client.Minecraft.getInstance().levelRenderer;
            if (renderer == null || failed) return null;
            try {
                if (field == null) {
                    field = dev.modding.legacyconnector.core.util.SrgReflect.field(net.minecraft.client.renderer.LevelRenderer.class, "destroyingBlocks");
                    field.setAccessible(true);
                }
                return (it.unimi.dsi.fastutil.ints.Int2ObjectMap<net.minecraft.server.level.BlockDestructionProgress>) field.get(renderer);
            } catch (ReflectiveOperationException | RuntimeException e) {
                failed = true;
                return null;
            }
        }

        private static DestroyBlockProgress legacy(net.minecraft.server.level.BlockDestructionProgress p) {
            var pos = p.getPos();
            DestroyBlockProgress out = new DestroyBlockProgress(p.getId(), pos.getX(), pos.getY(), pos.getZ());
            out.setPartialBlockDamage(p.getProgress());
            out.setCloudUpdateTick(p.getUpdatedRenderTick());
            return out;
        }

        @Override
        public java.util.Set<Entry<Integer, DestroyBlockProgress>> entrySet() {
            var modern = modern();
            java.util.Map<Integer, DestroyBlockProgress> out = new java.util.LinkedHashMap<>();
            if (modern != null) {
                for (var p : new java.util.ArrayList<>(modern.values())) out.put(p.getId(), legacy(p));
            }
            return out.entrySet();
        }

        @Override
        public DestroyBlockProgress get(Object key) {
            var modern = modern();
            if (modern == null || !(key instanceof Integer id)) return null;
            var p = modern.get(id.intValue());
            return p == null ? null : legacy(p);
        }

        @Override
        public DestroyBlockProgress put(Integer key, DestroyBlockProgress value) {
            if (value != null) {
                var renderer = net.minecraft.client.Minecraft.getInstance().levelRenderer;
                if (renderer != null) {
                    renderer.destroyBlockProgress(key, new net.minecraft.core.BlockPos(value.getPartialBlockX(), value.getPartialBlockY(), value.getPartialBlockZ()),
                            value.getPartialBlockDamage());
                }
            }
            return null;
        }

        @Override
        public DestroyBlockProgress remove(Object key) {
            var renderer = net.minecraft.client.Minecraft.getInstance().levelRenderer;
            if (renderer != null && key instanceof Integer id) renderer.destroyBlockProgress(id, net.minecraft.core.BlockPos.ZERO, -1);
            return null;
        }
    }
}
