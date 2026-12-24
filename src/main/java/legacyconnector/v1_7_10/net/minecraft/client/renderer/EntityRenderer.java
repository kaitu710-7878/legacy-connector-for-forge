package legacyconnector.v1_7_10.net.minecraft.client.renderer;

/** 1.7.10's world renderer object: mods set a couple of its debug fields; rendering itself is the modern game's. */
public class EntityRenderer implements legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManagerReloadListener {
    /** 3D anaglyph mode (gone from the modern game: always off). */
    public static boolean anaglyphEnable;
    public final ItemRenderer itemRenderer;
    public int debugViewDirection;
    public boolean debugView;
    public float farPlaneDistance;
    public int rendererUpdateCount;
    private final legacyconnector.v1_7_10.net.minecraft.client.gui.MapItemRenderer theMapItemRenderer;

    public EntityRenderer() {
        this(null, null);
    }

    /** 1.5.2/1.6.4 shape {@code new EntityRenderer(mc)} (renderer replacements such as Morph's and More Player Models'). */
    public EntityRenderer(legacyconnector.v1_7_10.net.minecraft.client.Minecraft mc) {
        this(mc, null);
    }

    /** Mods subclass it for alternative views (Witchery's entity viewer, Fisk's Heroes' camera); the modern game still renders. */
    public EntityRenderer(legacyconnector.v1_7_10.net.minecraft.client.Minecraft mc, legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManager manager) {
        this.itemRenderer = new ItemRenderer(mc);
        this.theMapItemRenderer = new legacyconnector.v1_7_10.net.minecraft.client.gui.MapItemRenderer(
                legacyconnector.v1_7_10.net.minecraft.client.renderer.texture.TextureManager.INSTANCE);
    }

    /** Draws legacy map data (mods' lecterns, atlases and wireless maps). */
    public legacyconnector.v1_7_10.net.minecraft.client.gui.MapItemRenderer getMapItemRenderer() {
        return theMapItemRenderer;
    }

    /** Finds what the crosshair is on (block or entity), from the current camera entity: the modern pick. */
    /** The field of view in degrees: the one the modern renderer projects the world with ({@code client/LegacyFov}). */
    public float getFOVModifier(float partialTicks, boolean useSetting) {
        return dev.modding.legacyconnector.client.LegacyFov.degrees(partialTicks, useSetting);
    }

    public void getMouseOver(float partialTicks) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.gameRenderer != null && mc.level != null && mc.getCameraEntity() != null) mc.gameRenderer.pick(partialTicks);
    }

    /** Render-tick handlers can temporarily switch from HUD coordinates back to the world camera. */
    public void setupCameraTransform(float partialTicks, int pass) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.options != null) farPlaneDistance = mc.options.getEffectiveRenderDistance() * 16;
        var camera = mc.gameRenderer == null ? null : mc.gameRenderer.getMainCamera();
        if (camera != null && camera.isInitialized()) {
            ActiveRenderInfo.mcc$update(camera.getYRot(), camera.getXRot());
            if (dev.modding.legacyconnector.v1_7_10.client.RenderContext.gui() != null) ActiveRenderInfo.applyCamera(partialTicks, camera);
        }
    }

    /** One tick of rain splashes and the rain sound around the camera (the modern level renderer's rain tick, which 1.7.10's did). */
    public void addRainParticles() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null || mc.levelRenderer == null || mc.gameRenderer == null) return;
        var camera = mc.gameRenderer.getMainCamera();
        if (camera != null && camera.isInitialized()) mc.levelRenderer.tickRain(camera);
    }

    /** How far behind the player the third person camera sits (mods set it by reflection: Legends' giant characters). */
    public float thirdPersonDistance = 4.0F;
    public float thirdPersonDistanceTemp = 4.0F;
    /** Projection zoom factor (1.0 = normal; mods set it by reflection for scopes, binoculars and vehicle cameras). */
    public double cameraZoom = 1.0D;
    /** Camera roll angle in degrees (mods set it by reflection for vehicle banking). */
    public float camRoll;
    public float prevCamRoll;

    /**
     * The frame. A mod's subclass overrides this to set things up, calls {@code super} and undoes them afterwards: the call to here is the point where the
     * modern frame is drawn (see {@code LegacyRendererOverrides}).
     */
    public void updateCameraAndRender(float partialTicks) {
        if (theShaderGroup != null) theShaderGroup.loadShaderGroup(partialTicks);
        dev.modding.legacyconnector.v1_7_10.client.LegacyRendererOverrides.yieldToModernFrame();
    }

    private legacyconnector.v1_7_10.net.minecraft.client.shader.ShaderGroup theShaderGroup;

    /** The post-processing chain the legacy code switched on (null when none). */
    public legacyconnector.v1_7_10.net.minecraft.client.shader.ShaderGroup getShaderGroup() {
        return theShaderGroup;
    }

    /** Whether a post-processing chain is on. */
    public boolean isShaderActive() {
        return theShaderGroup != null;
    }

    /** Switches the post-processing chain off and frees it. */
    /**
     * Draws the world: the modern renderer has drawn it already when legacy code gets here (a coremod hook that stands in for this call from
     * {@code updateCameraAndRender} runs after the modern world draw, see CoremodSitesShader.RENDER_WORLD), so nothing is left to do.
     */
    public void renderWorld(float partialTicks, long finishTimeNano) {
    }

    public void deactivateShader() {
        if (theShaderGroup != null) {
            theShaderGroup.deleteShaderGroup();
            theShaderGroup = null;
        }
    }

    /** Switches a post-processing chain ({@code shaders/post/<name>.json}) on, replacing the current one. */
    public void func_147705_c(legacyconnector.v1_7_10.net.minecraft.util.ResourceLocation location) {
        deactivateShader();
        theShaderGroup = new legacyconnector.v1_7_10.net.minecraft.client.shader.ShaderGroup(
                legacyconnector.v1_7_10.net.minecraft.client.renderer.texture.TextureManager.INSTANCE, null, null, location);
    }

    /** How bright night vision makes the world, 0 to 1 (flashes when the effect is about to end). */
    public float getNightVisionBrightness(legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player, float partialTicks) {
        return player != null && player.mcc$entity instanceof net.minecraft.world.entity.LivingEntity living
                ? net.minecraft.client.renderer.GameRenderer.getNightVisionScale(living, partialTicks) : 0.0F;
    }

    /** The per-tick update of the renderer (the modern renderer's tick: light, item in hand, rain). */
    public void updateRenderer() {
        var gameRenderer = net.minecraft.client.Minecraft.getInstance().gameRenderer;
        if (gameRenderer != null) gameRenderer.tick();
        rendererUpdateCount++;
    }

    /** The camera shake of a hit: tilts the current matrix as the player's damage animation does. */
    public void hurtCameraEffect(float partialTicks) {
        var pose = dev.modding.legacyconnector.v1_7_10.client.RenderContext.pose();
        if (pose != null) net.minecraft.client.Minecraft.getInstance().gameRenderer.bobHurt(pose, partialTicks);
    }

    /** The walking sway of the camera: rotates and offsets the current matrix as the view bobbing option does (nothing when it is off). */
    public void setupViewBobbing(float partialTicks) {
        var pose = dev.modding.legacyconnector.v1_7_10.client.RenderContext.pose();
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (pose != null && mc.options.bobView().get()) mc.gameRenderer.bobView(pose, partialTicks);
    }

    public void disableLightmap(double partialTicks) {
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.disableLightmap();
    }

    public void enableLightmap(double partialTicks) {
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.enableLightmap();
    }

    public void func_78483_a(double partialTicks) {
    }

    public void func_78463_b(double partialTicks) {
    }

    public void setupOverlayRendering() {
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.restoreOverlay();
    }

    /**
     * 1.7.10's EntityRenderer is a resource reload listener (it reloaded its post shaders); mods that replace it register their
     * subclass with the resource manager, so the interface must be there. The modern game reloads its own shaders.
     */
    @Override
    public void onResourceManagerReload(legacyconnector.v1_7_10.net.minecraft.client.resources.IResourceManager manager) {
    }
}
