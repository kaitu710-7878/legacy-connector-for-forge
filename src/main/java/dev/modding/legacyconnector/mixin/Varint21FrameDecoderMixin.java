package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.network.Varint21FrameDecoder;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Network frames may be longer than 2 MiB: the length prefix is a plain VarInt, vanilla only refuses to read more than 3 of its bytes.
 * Legacy content makes some configuration-phase packets (registries, tags) larger than that; see {@link Varint21LengthFieldPrependerMixin}.
 */
@Mixin(value = Varint21FrameDecoder.class, priority = 1500)
public abstract class Varint21FrameDecoderMixin {
    @ModifyExpressionValue(method = "decode", at = @At(value = "CONSTANT", args = "intValue=3"), require = 0)
    private int legacyconnector$lengthBytes(int max) {
        return 5;
    }
}
