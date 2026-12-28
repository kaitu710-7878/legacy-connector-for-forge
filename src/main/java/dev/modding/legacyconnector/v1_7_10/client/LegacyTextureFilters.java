package dev.modding.legacyconnector.v1_7_10.client;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.texture.AbstractTexture;

/**
 * The minification and magnification filters legacy code set on a texture with {@code glTexParameteri}. A modern draw sets a texture's
 * filter from its render type ({@link AbstractTexture#setFilter}: nearest unless the type blurs), so a filter a mod chose (GL_LINEAR for a
 * smooth overlay, a linear ramp) was reset to nearest at its first draw. The texture keeps what the legacy code set until the code sets
 * another value, as a GL 1.x texture object did. Render thread only.
 */
public final class LegacyTextureFilters {
    private LegacyTextureFilters() {}

    private static final int MIN = 0x2801, MAG = 0x2800;
    /** [min, mag], 0 where the legacy code set none. Weak: a texture that is released is forgotten with it. */
    private static final Map<AbstractTexture, int[]> SET = java.util.Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean anySet;

    public static void record(AbstractTexture texture, int pname, int param) {
        if (texture == null || pname != MIN && pname != MAG) return;
        synchronized (SET) {
            SET.computeIfAbsent(texture, t -> new int[2])[pname == MIN ? 0 : 1] = param;
            anySet = true;
        }
    }

    /** After {@code setFilter} (the texture is bound): the legacy filters again. */
    public static void reapply(AbstractTexture texture) {
        if (!anySet) return;
        int[] f = SET.get(texture);
        if (f == null) return;
        if (f[0] != 0) com.mojang.blaze3d.platform.GlStateManager._texParameter(0x0DE1, MIN, f[0]);
        if (f[1] != 0) com.mojang.blaze3d.platform.GlStateManager._texParameter(0x0DE1, MAG, f[1]);
    }
}
