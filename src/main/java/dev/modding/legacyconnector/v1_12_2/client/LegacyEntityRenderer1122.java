package dev.modding.legacyconnector.v1_12_2.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import legacyconnector.v1_12_2.net.minecraft.client.renderer.entity.Render;
import legacyconnector.v1_12_2.net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import dev.modding.legacyconnector.v1_12_2.bridge.EntityBridge1122;
import dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122;
import dev.modding.legacyconnector.v1_12_2.entity.Host1122;
import dev.modding.legacyconnector.v1_7_10.client.RenderContext;
import org.slf4j.LoggerFactory;

/**
 * Modern renderer of the 1.12.2 host entity types: runs the legacy {@link Render} the mod registered for the entity's class (through
 * {@link RenderManager}). Legacy renderers take camera-relative coordinates and translate by them, so the pose (at the entity) is moved
 * back to the camera first. The modern renderer draws the shadow (the legacy shadow size) and fire; name tags are the legacy renderer's.
 */
public class LegacyEntityRenderer1122 extends EntityRenderer<Entity> {
    private static final ResourceLocation NONE = new ResourceLocation("minecraft", "textures/misc/white.png");
    private static final Map<Class<?>, Integer> FAILURES = new ConcurrentHashMap<>();
    private static final int MAX_FAILURES = 20;
    private static final ThreadLocal<Entity> DRAWING = new ThreadLocal<>();

    public LegacyEntityRenderer1122(EntityRendererProvider.Context context) {
        super(context);
        this.shadowRadius = 0.0F;
    }

    @Override
    public ResourceLocation getTextureLocation(Entity entity) {
        return NONE;
    }

    /**
     * Sodium (and Embeddium) and Entity Culling cull entities by their bounding box against the sections they consider visible, and
     * Entity Culling also by occlusion queries. A legacy entity's box is the 1.12 collision size, often much smaller than what its
     * model draws (parasites, bosses), so with those mods installed legacy mobs were culled or half-drawn (#110). Their own
     * opt-out is the vanilla {@code noCulling} flag, which both read (Sodium's hook sits inside the frustum test that
     * {@code noCulling} skips; Entity Culling's {@code ignoresCulling} returns the flag). Without those mods nothing changes.
     */
    @Override
    public boolean shouldRender(Entity entity, net.minecraft.client.renderer.culling.Frustum frustum, double camX, double camY, double camZ) {
        if (entity instanceof Host1122 host) {
            if (dev.modding.legacyconnector.compat.CullingMods.ACTIVE) entity.noCulling = true;
            var legacy = host.mcc$legacy();
            if (legacy != null && dev.modding.legacyconnector.v1_12_2.compat.OrbBoomPasses1122.needed(RenderManager.mcc$instance().getEntityRenderObject(legacy))) return true;
            // isInRangeToRender3d is how a 1.12 entity hides itself (an invisible light helper answers false): without the question
            // its default renderer drew a white box, in front of the camera for one kept at the player's eyes
            if (legacy != null && dev.modding.legacyconnector.v1_12_2.entity.Hosts1122.overrides(legacy.getClass(), "isInRangeToRender3d",
                    double.class, double.class, double.class) && !legacy.isInRangeToRender3d(camX, camY, camZ)) return false;
        }
        return super.shouldRender(entity, frustum, camX, camY, camZ);
    }

    /**
     * 1.12's RenderManager lit an entity with its own getBrightnessForRender (same packing as the modern light): The Betweenlands' wall faces sit
     * inside a log, where the world light is 0, and light themselves from the block in front of them.
     */
    private static int lightOf(legacyconnector.v1_12_2.net.minecraft.entity.Entity legacy, int light) {
        try {
            if (legacy != null && dev.modding.legacyconnector.v1_12_2.entity.Hosts1122.overrides(legacy.getClass(), "getBrightnessForRender")) {
                return legacy.getBrightnessForRender();
            }
        } catch (RuntimeException | LinkageError e) {
            RenderErrors1122.report("asking a legacy entity for its brightness", e);
        }
        return light;
    }

    /** Name tags are drawn by the legacy renderer (Render.renderName). */
    @Override
    protected boolean shouldShowName(Entity entity) {
        return false;
    }

    @Override
    public void render(Entity entity, float yaw, float partialTicks, PoseStack pose, MultiBufferSource buffers, int light) {
        var legacy = entity instanceof Host1122 h ? h.mcc$legacy() : null;
        drawLegacy(legacy, entity, partialTicks, pose, buffers, lightOf(legacy, light));
        super.render(entity, yaw, partialTicks, pose, buffers, light);
    }

    /** Whether an entity class answers its own brightness (the mod's class, not the shim's). */
    private static final ClassValue<Boolean> OWN_BRIGHTNESS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return !type.getMethod("getBrightnessForRender").getDeclaringClass().getName().startsWith("legacyconnector.");
            } catch (NoSuchMethodException | LinkageError e) {
                return false;
            }
        }
    };

    /**
     * 1.12's RenderManager lit an entity with its {@code getBrightnessForRender} (full when burning): glowing entities, and ones inside a
     * wall that sample the light in front of it. The packing (sky << 20 | block << 4) is the modern one.
     */
    private static int ownLight(legacyconnector.v1_12_2.net.minecraft.entity.Entity legacy, int light) {
        if (!OWN_BRIGHTNESS.get(legacy.getClass())) return light;
        try {
            return legacy.isBurning() ? 15728880 : legacy.getBrightnessForRender();
        } catch (RuntimeException | LinkageError e) {
            return light;
        }
    }

    /** Runs the legacy renderer of {@code legacy} (the view of {@code entity}); false when there is none or it failed (or is disabled). */
    protected boolean drawLegacy(legacyconnector.v1_12_2.net.minecraft.entity.Entity legacy, Entity entity, float partialTicks, PoseStack pose,
            MultiBufferSource buffers, int light) {
        boolean drawn = false;
        if (legacy != null) {
            RenderManager manager = RenderManager.mcc$instance();
            Render<legacyconnector.v1_12_2.net.minecraft.entity.Entity> renderer = manager.getEntityRenderObject(legacy);
            if (renderer != null && FAILURES.getOrDefault(renderer.getClass(), 0) < MAX_FAILURES) {
                this.shadowRadius = renderer.mcc$shadowSize();
                light = ownLight(legacy, light);
                Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
                updateView(manager, partialTicks);
                double x = Mth.lerp(partialTicks, entity.xOld, entity.getX()) - cam.x;
                double y = Mth.lerp(partialTicks, entity.yOld, entity.getY()) - cam.y;
                double z = Mth.lerp(partialTicks, entity.zOld, entity.getZ()) - cam.z;
                int overlay = entity instanceof LivingEntity l ? LivingEntityRenderer.getOverlayCoords(l, 0.0F) : OverlayTexture.NO_OVERLAY;
                RenderContext.beginWorld(pose, buffers, light, overlay, RenderContext.KIND_WORLD, dev.modding.legacyconnector.v1_12_2.compat.OrbBoomPasses1122.needed(renderer));
                pose.pushPose();
                try {
                    legacyconnector.v1_12_2.net.minecraft.client.renderer.Tessellator.mcc$reset();
                    pose.translate(-x, -y, -z);
                    renderer.setRenderOutlines(false);
                    float entityYaw = Mth.lerp(partialTicks, entity.yRotO, entity.getYRot());
                    // 1.12 drew entities in two passes, the solid one (0) and, for those whose shouldRenderInPass(1) asked for it, the
                    // translucent one, and renderers ask MinecraftForgeClient.getRenderPass() which one it is (a renderer that draws its
                    // body in pass 0 and its glow in pass 1 drew only the glow with no pass set)
                    for (int pass = 0; pass < 2; pass++) {
                        boolean inPass;
                        try {
                            inPass = legacy.shouldRenderInPass(pass);
                        } catch (RuntimeException | LinkageError e) {
                            inPass = pass == 0;
                        }
                        if (!inPass) continue;
                        legacyconnector.v1_12_2.net.minecraftforge.client.ForgeHooksClient.setRenderPass(pass);
                        if (pass > 0) legacyconnector.v1_12_2.net.minecraft.client.renderer.Tessellator.mcc$reset();
                        renderer.doRender(legacy, x, y, z, entityYaw, partialTicks);
                    }
                    FAILURES.remove(renderer.getClass());
                    drawn = true;
                } catch (RuntimeException | LinkageError e) {
                    int n = FAILURES.merge(renderer.getClass(), 1, Integer::sum);
                    RenderErrors1122.report("running the entity renderer " + renderer.getClass().getName(), e);
                    if (n == MAX_FAILURES) LoggerFactory.getLogger("LegacyConnector/Render1122").error("Legacy entity renderer {} keeps failing and is disabled", renderer.getClass().getName());
                } finally {
                    legacyconnector.v1_12_2.net.minecraftforge.client.ForgeHooksClient.setRenderPass(-1);
                    legacyconnector.v1_12_2.net.minecraft.client.renderer.Tessellator.mcc$reset();
                    pose.popPose();
                    RenderContext.end();
                }
                if (drawn && renderer.isMultipass()) {
                    int passLight = light;
                    dev.modding.legacyconnector.client.SecondPasses.add(entity, pose, (p, b) -> secondPass(renderer, legacy, entity, partialTicks, p, b, passLight, overlay));
                }
            }
        }
        return drawn;
    }

    /** {@code renderMultipass}, where 1.12's boats keep the water out and other mods draw see-through parts. */
    private static void secondPass(Render<legacyconnector.v1_12_2.net.minecraft.entity.Entity> renderer, legacyconnector.v1_12_2.net.minecraft.entity.Entity legacy, Entity entity,
            float partialTicks, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double x = Mth.lerp(partialTicks, entity.xOld, entity.getX()) - cam.x;
        double y = Mth.lerp(partialTicks, entity.yOld, entity.getY()) - cam.y;
        double z = Mth.lerp(partialTicks, entity.zOld, entity.getZ()) - cam.z;
        // the exact depth state: a pass that writes depth alone (colorMask off) is flushed with it
        RenderContext.beginWorld(pose, buffers, light, overlay, RenderContext.KIND_WORLD, true);
        pose.pushPose();
        try {
            legacyconnector.v1_12_2.net.minecraft.client.renderer.Tessellator.mcc$reset();
            pose.translate(-x, -y, -z);
            renderer.renderMultipass(legacy, x, y, z, Mth.lerp(partialTicks, entity.yRotO, entity.getYRot()), partialTicks);
        } catch (RuntimeException | LinkageError e) {
            RenderErrors1122.report("running the second pass of the entity renderer " + renderer.getClass().getName(), e);
        } finally {
            legacyconnector.v1_12_2.net.minecraft.client.renderer.Tessellator.mcc$reset();
            pose.popPose();
            RenderContext.end();
        }
    }

    /** RenderManager's view of the frame (1.12 cached it in cacheActiveRenderInfo): camera, angles, viewer, pointed entity, world. */
    public static void updateView(RenderManager manager, float partialTicks) {
        var mc = Minecraft.getInstance();
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 cam = camera.getPosition();
        manager.playerViewY = camera.getYRot();
        manager.playerViewX = camera.getXRot();
        if (mc.options.getCameraType() == net.minecraft.client.CameraType.THIRD_PERSON_FRONT) manager.playerViewY += 180.0F;
        manager.viewerPosX = cam.x;
        manager.viewerPosY = cam.y;
        manager.viewerPosZ = cam.z;
        manager.setRenderPosition(cam.x, cam.y, cam.z);
        if (mc.level != null && (manager.world == null || manager.world.mcc$level() != mc.level)) manager.world = WorldBridge1122.wrap(mc.level);
        manager.renderViewEntity = camera.getEntity() == null ? null : EntityBridge1122.wrap(camera.getEntity());
        manager.pointedEntity = mc.crosshairPickEntity == null ? null : EntityBridge1122.wrap(mc.crosshairPickEntity);
        if (manager.options == null) {
            manager.options = legacyconnector.v1_12_2.net.minecraft.client.Minecraft.mcc$get$gameSettings(legacyconnector.v1_12_2.net.minecraft.client.Minecraft.getMinecraft());
        }
    }

    /**
     * Draws a modern entity with its modern renderer at (x, y, z) of the legacy matrix (a vanilla entity, or an item a mod draws as an
     * EntityItem), with the light and buffers of the render context.
     */
    public static void drawModern(Entity modern, double x, double y, double z, float yaw, float partialTicks) {
        PoseStack pose = RenderContext.pose();
        MultiBufferSource buffers = RenderContext.buffers();
        if (pose == null || buffers == null || modern == null) return;
        // An entity whose modern renderer is this legacy renderer (a host drawn as its own "EntityItem", e.g. CodeChickenLib's
        // WrappedEntityItemRenderer) would re-enter doRender without end: StackOverflowError, then a client crash in the crash handler.
        if (DRAWING.get() == modern) return;
        DRAWING.set(modern);
        try {
            Minecraft.getInstance().getEntityRenderDispatcher().render(modern, x, y, z, yaw, partialTicks, pose, buffers, RenderContext.vertexLight());
        } catch (RuntimeException e) {
            RenderErrors1122.report("drawing the modern entity " + modern.getType(), e);
        } finally {
            DRAWING.remove();
        }
    }
}
