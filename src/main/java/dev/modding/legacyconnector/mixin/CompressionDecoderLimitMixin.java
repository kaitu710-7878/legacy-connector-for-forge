package dev.modding.legacyconnector.mixin;

import net.minecraft.network.CompressionDecoder;
import dev.modding.legacyconnector.core.PacketLimits;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Reads packets up to {@link PacketLimits#MAX_UNCOMPRESSED} bytes before compression instead of vanilla's 8 MiB: a pack's recipe sync
 * packet with legacy content went past it ("Badly compressed packet"). The sender needs {@link CompressionEncoderLimitMixin}.
 */
@Mixin(value = CompressionDecoder.class, priority = 1500)
public abstract class CompressionDecoderLimitMixin {
    @ModifyConstant(method = "decode(Lio/netty/channel/ChannelHandlerContext;Lio/netty/buffer/ByteBuf;Ljava/util/List;)V",
            constant = @Constant(intValue = PacketLimits.VANILLA_MAX_UNCOMPRESSED), require = 0)
    private int legacyconnector$maxUncompressed(int max) {
        return PacketLimits.MAX_UNCOMPRESSED;
    }
}
