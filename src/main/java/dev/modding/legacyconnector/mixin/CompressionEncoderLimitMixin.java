package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.network.CompressionEncoder;
import dev.modding.legacyconnector.core.PacketLimits;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Sends packets up to {@link PacketLimits#MAX_UNCOMPRESSED} bytes before compression instead of refusing anything over vanilla's 8 MiB
 * ("Attempted to send packet over maximum protocol size"). The receiver needs {@link CompressionDecoderLimitMixin}; this mod applies both.
 */
@Mixin(value = CompressionEncoder.class, priority = 1500)
public abstract class CompressionEncoderLimitMixin {
    @ModifyExpressionValue(method = "encode(Lio/netty/channel/ChannelHandlerContext;Lio/netty/buffer/ByteBuf;Lio/netty/buffer/ByteBuf;)V", at = @At(value = "CONSTANT", args = "intValue=8388608"), require = 0)
    private int legacyconnector$maxUncompressed(int max) {
        return PacketLimits.MAX_UNCOMPRESSED;
    }
}
