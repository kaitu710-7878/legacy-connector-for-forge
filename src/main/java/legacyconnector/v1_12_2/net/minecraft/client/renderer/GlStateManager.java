package legacyconnector.v1_12_2.net.minecraft.client.renderer;

import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import legacyconnector.v1_12_2.org.lwjgl.opengl.GL11;
import legacyconnector.v1_12_2.org.lwjgl.util.vector.Quaternion;

/**
 * 1.12.2 GlStateManager. Vanilla cached GL state in front of the fixed-function calls; here every call goes straight to the
 * shim's emulated GL11 (the 1.7.10 emulation on top of the render context), which already tracks what the modern pipeline needs:
 * the matrix stack, current colour, bound texture and the blend, depth, lighting and texture switches. No cache is kept, so code
 * that mixes GlStateManager with raw GL11 calls stays consistent.
 */
public class GlStateManager {
    private static final FloatBuffer BUF_FLOAT_16 = GLAllocation.createDirectFloatBuffer(16);
    private static final FloatBuffer BUF_FLOAT_4 = GLAllocation.createDirectFloatBuffer(4);
    // The state vanilla cached. Kept up to date (mods read it, e.g. blendState.blend.currentState, to restore what they change), but
    // never used to skip a call.
    public static final AlphaState alphaState = new AlphaState();
    public static final BooleanState lightingState = new BooleanState(2896);
    public static final BooleanState[] lightState = new BooleanState[8];
    public static final ColorMaterialState colorMaterialState = new ColorMaterialState();
    public static final BlendState blendState = new BlendState();
    public static final DepthState depthState = new DepthState();
    public static final FogState fogState = new FogState();
    public static final CullState cullState = new CullState();
    public static final PolygonOffsetState polygonOffsetState = new PolygonOffsetState();
    public static final ColorLogicState colorLogicState = new ColorLogicState();
    public static final TexGenState texGenState = new TexGenState();
    public static final ClearState clearState = new ClearState();
    public static final StencilState stencilState = new StencilState();
    public static final BooleanState normalizeState = new BooleanState(2977);
    public static int activeTextureUnit;
    public static final TextureState[] textureState = new TextureState[8];
    public static int activeShadeModel = 7425;
    public static final BooleanState rescaleNormalState = new BooleanState(32826);
    public static final ColorMask colorMaskState = new ColorMask();
    public static final Color colorState = new Color();

    static {
        for (int i = 0; i < 8; ++i) lightState[i] = new BooleanState(16384 + i);
        for (int i = 0; i < 8; ++i) textureState[i] = new TextureState(i == 0);
    }

    public static void pushAttrib() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.pushAttrib");
        GL11.glPushAttrib(8256);
    }

    public static void popAttrib() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.popAttrib");
        GL11.glPopAttrib();
    }

    public static void disableAlpha() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableAlpha");
        alphaState.alphaTest.setDisabled();
    }

    public static void enableAlpha() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableAlpha");
        if (dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.ALPHA_ON.listed()) dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.glSwitch(dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.ALPHA_ON); // coremod hook site (no-op unless listed)
        alphaState.alphaTest.setEnabled();
    }

    public static void alphaFunc(int func, float ref) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.alphaFunc", func, ref);
        alphaState.func = func;
        alphaState.ref = ref;
        GL11.glAlphaFunc(func, ref);
    }

    public static void enableLighting() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableLighting");
        if (dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.LIGHTING_ON.listed()) dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.glSwitch(dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.LIGHTING_ON); // coremod hook site (no-op unless listed)
        lightingState.setEnabled();
    }

    public static void disableLighting() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableLighting");
        if (dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.LIGHTING_OFF.listed()) dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.glSwitch(dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.LIGHTING_OFF); // coremod hook site (no-op unless listed)
        lightingState.setDisabled();
    }

    public static void enableLight(int light) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableLight", light);
        lightState[light & 7].setEnabled();
    }

    public static void disableLight(int light) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableLight", light);
        lightState[light & 7].setDisabled();
    }

    public static void enableColorMaterial() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableColorMaterial");
        colorMaterialState.colorMaterial.setEnabled();
    }

    public static void disableColorMaterial() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableColorMaterial");
        colorMaterialState.colorMaterial.setDisabled();
    }

    public static void colorMaterial(int face, int mode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.colorMaterial", face, mode);
        colorMaterialState.face = face;
        colorMaterialState.mode = mode;
        GL11.glColorMaterial(face, mode);
    }

    public static void glLight(int light, int pname, FloatBuffer params) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glLight", light, pname, params);
        GL11.glLight(light, pname, params);
    }

    public static void glLightModel(int pname, FloatBuffer params) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glLightModel", pname, params);
        GL11.glLightModel(pname, params);
    }

    public static void glNormal3f(float nx, float ny, float nz) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glNormal3f", nx, ny, nz);
        GL11.glNormal3f(nx, ny, nz);
    }

    public static void disableDepth() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableDepth");
        depthState.depthTest.setDisabled();
    }

    public static void enableDepth() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableDepth");
        depthState.depthTest.setEnabled();
    }

    public static void depthFunc(int depthFunc) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.depthFunc", depthFunc);
        depthState.depthFunc = depthFunc;
        // through the shared emulation: a screen's batched geometry carries the legacy depth function (RenderContext.stated), so
        // depth-buffer clipping (OpenComputers' manual draws a depth-only frame around its text) works as in 1.12.2
        GL11.glDepthFunc(depthFunc);
    }

    public static void depthMask(boolean flagIn) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.depthMask", flagIn);
        depthState.maskEnabled = flagIn;
        GL11.glDepthMask(flagIn);
    }

    public static void disableBlend() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableBlend");
        blendState.blend.setDisabled();
    }

    public static void enableBlend() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableBlend");
        blendState.blend.setEnabled();
    }

    public static void blendFunc(SourceFactor srcFactor, DestFactor dstFactor) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.blendFunc", srcFactor, dstFactor);
        blendFunc(srcFactor.factor, dstFactor.factor);
    }

    public static void blendFunc(int srcFactor, int dstFactor) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.blendFunc", srcFactor, dstFactor);
        blendState.srcFactor = srcFactor;
        blendState.dstFactor = dstFactor;
        GL11.glBlendFunc(srcFactor, dstFactor);
    }

    public static void tryBlendFuncSeparate(SourceFactor srcFactor, DestFactor dstFactor, SourceFactor srcFactorAlpha, DestFactor dstFactorAlpha) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.tryBlendFuncSeparate", srcFactor, dstFactor, srcFactorAlpha, dstFactorAlpha);
        tryBlendFuncSeparate(srcFactor.factor, dstFactor.factor, srcFactorAlpha.factor, dstFactorAlpha.factor);
    }

    public static void tryBlendFuncSeparate(int srcFactor, int dstFactor, int srcFactorAlpha, int dstFactorAlpha) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.tryBlendFuncSeparate", srcFactor, dstFactor, srcFactorAlpha, dstFactorAlpha);
        blendState.srcFactor = srcFactor;
        blendState.dstFactor = dstFactor;
        blendState.srcFactorAlpha = srcFactorAlpha;
        blendState.dstFactorAlpha = dstFactorAlpha;
        if (!RenderSystem.isOnRenderThread()) return;
        OpenGlHelper.glBlendFunc(srcFactor, dstFactor, srcFactorAlpha, dstFactorAlpha);
    }

    public static void glBlendEquation(int blendEquation) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glBlendEquation", blendEquation);
        if (!RenderSystem.isOnRenderThread()) return;
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.mcc$beforeGlChange(0x8009); // GL_BLEND_EQUATION
        RenderSystem.blendEquation(blendEquation);
    }

    /** Outline (glowing entity) pass colour: the modern outline pass colours entities itself. */
    public static void enableOutlineMode(int color) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableOutlineMode", color);
    }

    public static void disableOutlineMode() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableOutlineMode");
    }

    public static void enableFog() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableFog");
        fogState.fog.setEnabled();
    }

    public static void disableFog() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableFog");
        fogState.fog.setDisabled();
    }

    public static void setFog(FogMode fogMode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.setFog", fogMode);
        setFog(fogMode.capabilityId);
    }

    private static void setFog(int param) {
        fogState.mode = param;
        GL11.glFogi(GL11.GL_FOG_MODE, param);
    }

    public static void setFogDensity(float param) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.setFogDensity", param);
        fogState.density = param;
        GL11.glFogf(GL11.GL_FOG_DENSITY, param);
    }

    public static void setFogStart(float param) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.setFogStart", param);
        fogState.start = param;
        GL11.glFogf(GL11.GL_FOG_START, param);
    }

    public static void setFogEnd(float param) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.setFogEnd", param);
        fogState.end = param;
        GL11.glFogf(GL11.GL_FOG_END, param);
    }

    public static void glFog(int pname, FloatBuffer param) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glFog", pname, param);
        GL11.glFog(pname, param);
    }

    public static void glFogi(int pname, int param) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glFogi", pname, param);
        GL11.glFogi(pname, param);
    }

    public static void enableCull() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableCull");
        cullState.cullFace.setEnabled();
    }

    public static void disableCull() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableCull");
        cullState.cullFace.setDisabled();
    }

    public static void cullFace(CullFace cullFace) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.cullFace", cullFace);
        cullFace(cullFace.mode);
    }

    /** Integer overload exposed to legacy callers through Forge access transformers. */
    public static void cullFace(int mode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.cullFace", mode);
        cullState.mode = mode;
        GL11.glCullFace(mode);
    }

    public static void glPolygonMode(int face, int mode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glPolygonMode", face, mode);
        GL11.glPolygonMode(face, mode);
    }

    public static void enablePolygonOffset() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enablePolygonOffset");
        polygonOffsetState.polygonOffsetFill.setEnabled();
    }

    public static void disablePolygonOffset() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disablePolygonOffset");
        polygonOffsetState.polygonOffsetFill.setDisabled();
    }

    public static void doPolygonOffset(float factor, float units) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.doPolygonOffset", factor, units);
        polygonOffsetState.factor = factor;
        polygonOffsetState.units = units;
        if (RenderSystem.isOnRenderThread()) RenderSystem.polygonOffset(factor, units);
    }

    public static void enableColorLogic() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableColorLogic");
        colorLogicState.colorLogicOp.setEnabled();
    }

    public static void disableColorLogic() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableColorLogic");
        colorLogicState.colorLogicOp.setDisabled();
    }

    public static void colorLogicOp(LogicOp logicOperation) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.colorLogicOp", logicOperation);
        colorLogicOp(logicOperation.opcode);
    }

    public static void colorLogicOp(int opcode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.colorLogicOp", opcode);
        colorLogicState.opcode = opcode;
        GL11.glLogicOp(opcode);
    }

    /**
     * Texture coordinate generation (the End portal's effect, The Betweenlands' sky rifts: a sky drawn offscreen, sampled in screen space
     * through eye-linear coordinates and the texture matrix) goes to the render context's texgen emulation, as the GL11 calls do: it was
     * dropped here, so such a texture was drawn with the quad's own coordinates (a rift's overworld sky covered the whole sky).
     */
    public static void enableTexGenCoord(TexGen texGen) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableTexGenCoord", texGen);
        texGenCoord(texGen).textureGen.setEnabled();
    }

    public static void disableTexGenCoord(TexGen texGen) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableTexGenCoord", texGen);
        texGenCoord(texGen).textureGen.setDisabled();
    }

    public static void texGen(TexGen texGen, int param) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.texGen", texGen, param);
        TexGenCoord coord = texGenCoord(texGen);
        if (coord.param == param) return;
        coord.param = param;
        GL11.glTexGeni(coord.coord, 9472, param); // GL_TEXTURE_GEN_MODE
    }

    public static void texGen(TexGen texGen, int pname, FloatBuffer params) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.texGen", texGen, pname, params);
        GL11.glTexGen(texGenCoord(texGen).coord, pname, params);
    }

    private static TexGenCoord texGenCoord(TexGen texGen) {
        return switch (texGen) {
            case S -> texGenState.s;
            case T -> texGenState.t;
            case R -> texGenState.r;
            case Q -> texGenState.q;
        };
    }

    public static void setActiveTexture(int texture) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.setActiveTexture", texture);
        activeTextureUnit = Math.max(0, Math.min(7, texture - OpenGlHelper.defaultTexUnit));
        OpenGlHelper.setActiveTexture(texture);
    }

    /**
     * The emulation tracks texturing for the default unit only: switching texturing on the lightmap unit (code that brackets a
     * draw with lightmap off/on) must not turn the main texture off.
     */
    public static void enableTexture2D() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableTexture2D");
        textureState[activeTextureUnit].texture2DState.setEnabled();
    }

    public static void disableTexture2D() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableTexture2D");
        textureState[activeTextureUnit].texture2DState.setDisabled();
    }

    public static void glTexEnv(int target, int parameterName, FloatBuffer parameters) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glTexEnv", target, parameterName, parameters);
        // GL_TEXTURE_ENV (0x2300 = 8960), GL_TEXTURE_ENV_COLOR (0x2201 = 8705): used by 1.12.2 RenderLivingBase.setBrightness overrides (e.g. SRP adaptation flash)
        if (target == 8960 && parameterName == 8705 && parameters != null && parameters.remaining() >= 4) {
            int pos = parameters.position();
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.beginTexEnvTint(
                    parameters.get(pos), parameters.get(pos + 1), parameters.get(pos + 2), parameters.get(pos + 3));
            return;
        }
        GL11.glTexEnv(target, parameterName, parameters);
    }

    public static void glTexEnvi(int target, int parameterName, int parameter) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glTexEnvi", target, parameterName, parameter);
        // GL_TEXTURE_ENV (8960), GL_TEXTURE_ENV_MODE (8704), GL_MODULATE (8448): RenderLivingBase.unsetBrightness restores modulate mode
        if (target == 8960 && parameterName == 8704 && parameter == 8448) {
            dev.modding.legacyconnector.v1_7_10.client.RenderContext.endTint();
            return;
        }
        GL11.glTexEnvi(target, parameterName, parameter);
    }

    public static void glTexEnvf(int target, int parameterName, float parameter) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glTexEnvf", target, parameterName, parameter);
        GL11.glTexEnvf(target, parameterName, parameter);
    }

    public static void glTexParameterf(int target, int parameterName, float parameter) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glTexParameterf", target, parameterName, parameter);
        GL11.glTexParameterf(target, parameterName, parameter);
    }

    public static void glTexParameteri(int target, int parameterName, int parameter) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glTexParameteri", target, parameterName, parameter);
        GL11.glTexParameteri(target, parameterName, parameter);
    }

    public static int glGetTexLevelParameteri(int target, int level, int parameterName) {
        return GL11.glGetTexLevelParameteri(target, level, parameterName);
    }

    public static int generateTexture() {
        return GL11.glGenTextures();
    }

    public static void deleteTexture(int texture) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.deleteTexture", texture);
        GL11.glDeleteTextures(texture);
    }

    public static void bindTexture(int texture) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.bindTexture", texture);
        textureState[activeTextureUnit].textureName = texture;
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
    }

    public static void glTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glTexImage2D", target, level, internalFormat, width, height, border, format, type, pixels);
        GL11.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    public static void glTexSubImage2D(int target, int level, int xOffset, int yOffset, int width, int height, int format, int type, IntBuffer pixels) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glTexSubImage2D", target, level, xOffset, yOffset, width, height, format, type, pixels);
        GL11.glTexSubImage2D(target, level, xOffset, yOffset, width, height, format, type, pixels);
    }

    public static void glCopyTexSubImage2D(int target, int level, int xOffset, int yOffset, int x, int y, int width, int height) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glCopyTexSubImage2D", target, level, xOffset, yOffset, x, y, width, height);
        GL11.glCopyTexSubImage2D(target, level, xOffset, yOffset, x, y, width, height);
    }

    public static void glGetTexImage(int tex, int level, int format, int type, IntBuffer pixels) {
        GL11.glGetTexImage(tex, level, format, type, pixels);
    }

    public static void enableNormalize() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableNormalize");
        normalizeState.setEnabled();
    }

    public static void disableNormalize() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableNormalize");
        normalizeState.setDisabled();
    }

    public static void shadeModel(int mode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.shadeModel", mode);
        activeShadeModel = mode;
        GL11.glShadeModel(mode);
    }

    public static void enableRescaleNormal() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableRescaleNormal");
        rescaleNormalState.setEnabled();
    }

    public static void disableRescaleNormal() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableRescaleNormal");
        rescaleNormalState.setDisabled();
    }

    public static void viewport(int x, int y, int width, int height) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.viewport", x, y, width, height);
        GL11.glViewport(x, y, width, height);
    }

    public static void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.colorMask", red, green, blue, alpha);
        colorMaskState.red = red;
        colorMaskState.green = green;
        colorMaskState.blue = blue;
        colorMaskState.alpha = alpha;
        GL11.glColorMask(red, green, blue, alpha); // see depthFunc: the batch must know the mask
    }

    public static void clearDepth(double depth) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.clearDepth", depth);
        clearState.depth = depth;
        GL11.glClearDepth(depth);
    }

    public static void clearColor(float red, float green, float blue, float alpha) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.clearColor", red, green, blue, alpha);
        clearState.color.red = red;
        clearState.color.green = green;
        clearState.color.blue = blue;
        clearState.color.alpha = alpha;
        GL11.glClearColor(red, green, blue, alpha);
    }

    public static void clear(int mask) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.clear", mask);
        GL11.glClear(mask);
    }

    public static void matrixMode(int mode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.matrixMode", mode);
        GL11.glMatrixMode(mode);
    }

    public static void loadIdentity() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.loadIdentity");
        GL11.glLoadIdentity();
    }

    public static void pushMatrix() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.pushMatrix");
        GL11.glPushMatrix();
    }

    public static void popMatrix() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.popMatrix");
        GL11.glPopMatrix();
    }

    public static void getFloat(int pname, FloatBuffer params) {
        GL11.glGetFloat(pname, params);
    }

    public static void ortho(double left, double right, double bottom, double top, double zNear, double zFar) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.ortho", left, right, bottom, top, zNear, zFar);
        GL11.glOrtho(left, right, bottom, top, zNear, zFar);
    }

    public static void rotate(float angle, float x, float y, float z) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.rotate", angle, x, y, z);
        GL11.glRotatef(angle, x, y, z);
    }

    public static void scale(float x, float y, float z) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.scale", x, y, z);
        GL11.glScalef(x, y, z);
    }

    public static void scale(double x, double y, double z) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.scale", x, y, z);
        GL11.glScaled(x, y, z);
    }

    public static void translate(float x, float y, float z) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.translate", x, y, z);
        GL11.glTranslatef(x, y, z);
    }

    public static void translate(double x, double y, double z) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.translate", x, y, z);
        GL11.glTranslated(x, y, z);
    }

    public static void multMatrix(FloatBuffer matrix) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.multMatrix", matrix);
        GL11.glMultMatrix(matrix);
    }

    public static void rotate(Quaternion quaternionIn) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.rotate", quaternionIn);
        multMatrix(quatToGlMatrix(BUF_FLOAT_16, quaternionIn));
    }

    public static FloatBuffer quatToGlMatrix(FloatBuffer buffer, Quaternion quaternionIn) {
        buffer.clear();
        float x = quaternionIn.x, y = quaternionIn.y, z = quaternionIn.z, w = quaternionIn.w;
        float f = x * x, f1 = x * y, f2 = x * z, f3 = x * w, f4 = y * y, f5 = y * z, f6 = y * w, f7 = z * z, f8 = z * w;
        buffer.put(1.0F - 2.0F * (f4 + f7));
        buffer.put(2.0F * (f1 + f8));
        buffer.put(2.0F * (f2 - f6));
        buffer.put(0.0F);
        buffer.put(2.0F * (f1 - f8));
        buffer.put(1.0F - 2.0F * (f + f7));
        buffer.put(2.0F * (f5 + f3));
        buffer.put(0.0F);
        buffer.put(2.0F * (f2 + f6));
        buffer.put(2.0F * (f5 - f3));
        buffer.put(1.0F - 2.0F * (f + f4));
        buffer.put(0.0F);
        buffer.put(0.0F);
        buffer.put(0.0F);
        buffer.put(0.0F);
        buffer.put(1.0F);
        buffer.rewind();
        return buffer;
    }

    public static void color(float colorRed, float colorGreen, float colorBlue, float colorAlpha) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.color", colorRed, colorGreen, colorBlue, colorAlpha);
        if (dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.COLOR_ALPHA.listed()) colorAlpha = dev.modding.legacyconnector.v1_12_2.client.CoremodSitesRender1122b.colorAlpha(colorAlpha); // coremod hook site (no-op unless listed)
        colorState.red = colorRed;
        colorState.green = colorGreen;
        colorState.blue = colorBlue;
        colorState.alpha = colorAlpha;
        GL11.glColor4f(colorRed, colorGreen, colorBlue, colorAlpha);
    }

    public static void color(float colorRed, float colorGreen, float colorBlue) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.color", colorRed, colorGreen, colorBlue);
        color(colorRed, colorGreen, colorBlue, 1.0F);
    }

    /** The last colour set, {r, g, b, a}. */
    public static float[] mcc$color() {
        return new float[] {colorState.red, colorState.green, colorState.blue, colorState.alpha};
    }

    public static void glTexCoord2f(float sCoord, float tCoord) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glTexCoord2f", sCoord, tCoord);
        GL11.glTexCoord2f(sCoord, tCoord);
    }

    public static void glVertex3f(float x, float y, float z) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glVertex3f", x, y, z);
        GL11.glVertex3f(x, y, z);
    }

    /** Vanilla only invalidated its colour cache here; the GL colour stays what it was. */
    public static void resetColor() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.resetColor");
    }

    public static void glNormalPointer(int type, int stride, ByteBuffer buffer) {
        GL11.glNormalPointer(type, stride, buffer);
    }

    public static void glTexCoordPointer(int size, int type, int stride, int bufferOffset) {
        GL11.glTexCoordPointer(size, type, stride, (long) bufferOffset);
    }

    public static void glTexCoordPointer(int size, int type, int stride, ByteBuffer buffer) {
        GL11.glTexCoordPointer(size, type, stride, buffer);
    }

    public static void glVertexPointer(int size, int type, int stride, int bufferOffset) {
        GL11.glVertexPointer(size, type, stride, (long) bufferOffset);
    }

    public static void glVertexPointer(int size, int type, int stride, ByteBuffer buffer) {
        GL11.glVertexPointer(size, type, stride, buffer);
    }

    public static void glColorPointer(int size, int type, int stride, int bufferOffset) {
        GL11.glColorPointer(size, type, stride, (long) bufferOffset);
    }

    public static void glColorPointer(int size, int type, int stride, ByteBuffer buffer) {
        GL11.glColorPointer(size, type, stride, buffer);
    }

    public static void glDisableClientState(int cap) {
        GL11.glDisableClientState(cap);
    }

    public static void glEnableClientState(int cap) {
        GL11.glEnableClientState(cap);
    }

    public static void glBegin(int mode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glBegin", mode);
        GL11.glBegin(mode);
    }

    public static void glEnd() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glEnd");
        GL11.glEnd();
    }

    public static void glDrawArrays(int mode, int first, int count) {
        GL11.glDrawArrays(mode, first, count);
    }

    /** Through the modern state (a core profile rejects widths above 1 when set directly). */
    public static void glLineWidth(float width) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glLineWidth", width);
        // the same state GL11.glLineWidth sets: lines are drawn through buffers, whose width comes from the render context
        dev.modding.legacyconnector.v1_7_10.client.RenderContext.setLineWidth(width);
    }

    public static void callList(int list) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.callList", list);
        GL11.glCallList(list);
    }

    public static void glDeleteLists(int list, int range) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glDeleteLists", list, range);
        GL11.glDeleteLists(list, range);
    }

    public static void glNewList(int list, int mode) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glNewList", list, mode);
        GL11.glNewList(list, mode);
    }

    public static void glEndList() {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.glEndList");
        GL11.glEndList();
    }

    public static int glGenLists(int range) {
        return GL11.glGenLists(range);
    }

    public static void glPixelStorei(int parameterName, int param) {
        GL11.glPixelStorei(parameterName, param);
    }

    public static void glReadPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        GL11.glReadPixels(x, y, width, height, format, type, pixels);
    }

    public static int glGetError() {
        return GL11.glGetError();
    }

    public static String glGetString(int name) {
        return GL11.glGetString(name);
    }

    public static void glGetInteger(int parameterName, IntBuffer parameters) {
        GL11.glGetInteger(parameterName, parameters);
    }

    public static int glGetInteger(int parameterName) {
        return GL11.glGetInteger(parameterName);
    }

    public static void enableBlendProfile(Profile profile) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.enableBlendProfile", profile);
        profile.apply();
    }

    public static void disableBlendProfile(Profile profile) {
        if (dev.modding.legacyconnector.client.renderoracle.RenderTrace.on) dev.modding.legacyconnector.client.renderoracle.RenderTrace.op("GSM.disableBlendProfile", profile);
        profile.clean();
    }

    /** Forge: the current colour as a float buffer (some mods save it around their own colour changes). */
    public static FloatBuffer mcc$colorBuffer() {
        BUF_FLOAT_4.clear();
        BUF_FLOAT_4.put(colorState.red).put(colorState.green).put(colorState.blue).put(colorState.alpha).flip();
        return BUF_FLOAT_4;
    }

    /** A GL capability switch; changing it changes the emulated GL state (vanilla's semantics). */
    public static class BooleanState {
        public final int capability;
        public boolean currentState;
        /** Texture units other than the default one: texturing there must not switch off the emulated main texture. */
        private final boolean applies;

        public BooleanState(int capabilityIn) {
            this(capabilityIn, true);
        }

        BooleanState(int capabilityIn, boolean applies) {
            capability = capabilityIn;
            this.applies = applies;
        }

        public void setDisabled() {
            setState(false);
        }

        public void setEnabled() {
            setState(true);
        }

        public void setState(boolean state) {
            currentState = state;
            if (!applies) return;
            if (state) GL11.glEnable(capability);
            else GL11.glDisable(capability);
        }
    }

    public static class AlphaState {
        public BooleanState alphaTest = new BooleanState(3008);
        public int func = 519;
        public float ref = -1.0F;
    }

    public static class BlendState {
        public BooleanState blend = new BooleanState(3042);
        public int srcFactor = 1;
        public int dstFactor = 0;
        public int srcFactorAlpha = 1;
        public int dstFactorAlpha = 0;
    }

    public static class ClearState {
        public double depth = 1.0D;
        public Color color = new Color(0.0F, 0.0F, 0.0F, 0.0F);
    }

    public static class Color {
        public float red;
        public float green;
        public float blue;
        public float alpha;

        public Color() {
            this(1.0F, 1.0F, 1.0F, 1.0F);
        }

        public Color(float redIn, float greenIn, float blueIn, float alphaIn) {
            red = redIn;
            green = greenIn;
            blue = blueIn;
            alpha = alphaIn;
        }
    }

    public static class ColorLogicState {
        public BooleanState colorLogicOp = new BooleanState(3058);
        public int opcode = 5379;
    }

    public static class ColorMask {
        public boolean red = true;
        public boolean green = true;
        public boolean blue = true;
        public boolean alpha = true;
    }

    public static class ColorMaterialState {
        public BooleanState colorMaterial = new BooleanState(2903);
        public int face = 1032;
        public int mode = 5634;
    }

    public static class CullState {
        public BooleanState cullFace = new BooleanState(2884);
        public int mode = 1029;
    }

    public static class DepthState {
        public BooleanState depthTest = new BooleanState(2929);
        public boolean maskEnabled = true;
        public int depthFunc = 513;
    }

    public static class FogState {
        public BooleanState fog = new BooleanState(2912);
        public int mode = 2048;
        public float density = 1.0F;
        public float start;
        public float end = 1.0F;
    }

    public static class PolygonOffsetState {
        public BooleanState polygonOffsetFill = new BooleanState(32823);
        public BooleanState polygonOffsetLine = new BooleanState(10754);
        public float factor;
        public float units;
    }

    public static class StencilFunc {
        public int func = 519;
        public int mask = -1;
    }

    public static class StencilState {
        public StencilFunc func = new StencilFunc();
        public int mask = -1;
        public int fail = 7680;
        public int zfail = 7680;
        public int zpass = 7680;
    }

    public static class TexGenCoord {
        public BooleanState textureGen;
        public int coord;
        public int param = -1;

        public TexGenCoord(int coordIn, int capabilityIn) {
            coord = coordIn;
            // GL_TEXTURE_GEN_S..Q: applied through GL11, which hands them to the render context's texgen emulation
            textureGen = new BooleanState(capabilityIn);
        }
    }

    public static class TexGenState {
        public TexGenCoord s = new TexGenCoord(8192, 3168);
        public TexGenCoord t = new TexGenCoord(8193, 3169);
        public TexGenCoord r = new TexGenCoord(8194, 3170);
        public TexGenCoord q = new TexGenCoord(8195, 3171);
    }

    public static class TextureState {
        public BooleanState texture2DState;
        public int textureName;

        public TextureState() {
            this(true);
        }

        TextureState(boolean defaultUnit) {
            texture2DState = new BooleanState(3553, defaultUnit);
        }
    }

    public enum CullFace {
        FRONT(1028),
        BACK(1029),
        FRONT_AND_BACK(1032);

        public final int mode;

        CullFace(int modeIn) {
            mode = modeIn;
        }
    }

    public enum DestFactor {
        CONSTANT_ALPHA(32771),
        CONSTANT_COLOR(32769),
        DST_ALPHA(772),
        DST_COLOR(774),
        ONE(1),
        ONE_MINUS_CONSTANT_ALPHA(32772),
        ONE_MINUS_CONSTANT_COLOR(32770),
        ONE_MINUS_DST_ALPHA(773),
        ONE_MINUS_DST_COLOR(775),
        ONE_MINUS_SRC_ALPHA(771),
        ONE_MINUS_SRC_COLOR(769),
        SRC_ALPHA(770),
        SRC_COLOR(768),
        ZERO(0);

        public final int factor;

        DestFactor(int factorIn) {
            factor = factorIn;
        }
    }

    public enum SourceFactor {
        CONSTANT_ALPHA(32771),
        CONSTANT_COLOR(32769),
        DST_ALPHA(772),
        DST_COLOR(774),
        ONE(1),
        ONE_MINUS_CONSTANT_ALPHA(32772),
        ONE_MINUS_CONSTANT_COLOR(32770),
        ONE_MINUS_DST_ALPHA(773),
        ONE_MINUS_DST_COLOR(775),
        ONE_MINUS_SRC_ALPHA(771),
        ONE_MINUS_SRC_COLOR(769),
        SRC_ALPHA(770),
        SRC_ALPHA_SATURATE(776),
        SRC_COLOR(768),
        ZERO(0);

        public final int factor;

        SourceFactor(int factorIn) {
            factor = factorIn;
        }
    }

    public enum FogMode {
        LINEAR(9729),
        EXP(2048),
        EXP2(2049);

        public final int capabilityId;

        FogMode(int capabilityIn) {
            capabilityId = capabilityIn;
        }
    }

    public enum LogicOp {
        AND(5377),
        AND_INVERTED(5380),
        AND_REVERSE(5378),
        CLEAR(5376),
        COPY(5379),
        COPY_INVERTED(5388),
        EQUIV(5385),
        INVERT(5386),
        NAND(5390),
        NOOP(5381),
        NOR(5384),
        OR(5383),
        OR_INVERTED(5389),
        OR_REVERSE(5387),
        SET(5391),
        XOR(5382);

        public final int opcode;

        LogicOp(int opcodeIn) {
            opcode = opcodeIn;
        }
    }

    public enum TexGen {
        S,
        T,
        R,
        Q
    }

    public enum Profile {
        DEFAULT {
            @Override
            public void apply() {
                disableAlpha();
                alphaFunc(519, 0.0F);
                disableLighting();
                glLightModel(2899, RenderHelper.setColorBuffer(0.2F, 0.2F, 0.2F, 1.0F));
                for (int i = 0; i < 8; ++i) disableLight(i);
                disableColorMaterial();
                enableBlend();
                tryBlendFuncSeparate(SourceFactor.SRC_ALPHA, DestFactor.ONE_MINUS_SRC_ALPHA, SourceFactor.ONE, DestFactor.ZERO);
                enableDepth();
                depthFunc(513);
                depthMask(true);
                disableCull();
                enableTexture2D();
                resetColor();
                color(1.0F, 1.0F, 1.0F, 1.0F);
            }

            @Override
            public void clean() {
            }
        },
        PLAYER_SKIN {
            @Override
            public void apply() {
                enableBlend();
                tryBlendFuncSeparate(770, 771, 1, 0);
            }

            @Override
            public void clean() {
                disableBlend();
            }
        },
        TRANSPARENT_MODEL {
            @Override
            public void apply() {
                color(1.0F, 1.0F, 1.0F, 0.15F);
                depthMask(false);
                enableBlend();
                blendFunc(SourceFactor.SRC_ALPHA, DestFactor.ONE_MINUS_SRC_ALPHA);
                alphaFunc(516, 0.003921569F);
            }

            @Override
            public void clean() {
                disableBlend();
                alphaFunc(516, 0.1F);
                depthMask(true);
            }
        };

        public abstract void apply();

        public abstract void clean();
    }
}
