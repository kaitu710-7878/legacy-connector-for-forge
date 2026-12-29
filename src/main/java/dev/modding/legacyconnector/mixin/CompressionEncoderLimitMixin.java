package dev.modding.legacyconnector.mixin;

import net.minecraft.network.CompressionEncoder;
import dev.modding.legacyconnector.core.PacketLimits;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Sends packets up to {@link PacketLimits#MAX_UNCOMPRESSED} bytes before compression instead of refusing anything over vanilla's 8 MiB
 * ("Attempted to send packet over maximum protocol size"). The receiver needs {@link CompressionDecoderLimitMixin}; this mod applies both.
 */
@Mixin(value = CompressionEncoder.class, priority = 1500)
public abstract class CompressionEncoderLimitMixin {
    @ModifyConstant(method = "encode(Lio/netty/channel/ChannelHandlerContext;Lio/netty/buffer/ByteBuf;Lio/netty/buffer/ByteBuf;)V",
            constant = @Constant(intValue = PacketLimits.VANILLA_MAX_UNCOMPRESSED), require = 0)
    private int legacyconnector$maxUncompressed(int max) {
        return PacketLimits.MAX_UNCOMPRESSED;
    }
}
