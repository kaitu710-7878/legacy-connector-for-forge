package dev.modding.legacyconnector.mixin;

import java.util.ArrayList;
import java.util.List;
import org.apache.commons.lang3.mutable.MutableObject;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import dev.modding.legacyconnector.core.ExtraChunkTracking;
import dev.modding.legacyconnector.core.FarChunkSets;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ChunkMap.class, priority = 1500)
public abstract class ChunkMapExtraTrackingMixin implements ExtraChunkTracking.Holder {
    @Shadow @Final ServerLevel level;
    @Shadow int viewDistance;
    @Shadow protected abstract void updateChunkTracking(ServerPlayer player, ChunkPos pos,
            MutableObject<ClientboundLevelChunkWithLightPacket> packet, boolean wasLoaded, boolean load);

    @Unique private final FarChunkSets<ServerPlayer> legacyconnector$farChunks =
            new FarChunkSets<>(ExtraChunkTracking.game((ChunkMap) (Object) this));

    @Override public FarChunkSets<ServerPlayer> legacyconnector$farChunks() { return legacyconnector$farChunks; }
    @Override public void legacyconnector$send(ServerPlayer player, LevelChunk chunk) {
        updateChunkTracking(player, chunk.getPos(), new MutableObject<>(), false, true);
    }
    @Override public void legacyconnector$forget(ServerPlayer player, ChunkPos pos) {
        updateChunkTracking(player, pos, new MutableObject<>(), true, false);
    }
    @Override public int legacyconnector$legacyDistance(ChunkPos pos, ServerPlayer player) {
        SectionPos section = player.getLastSectionPos();
        return Math.max(Math.abs(pos.x - section.x()), Math.abs(pos.z - section.z()));
    }
    @Override public ServerLevel legacyconnector$level() { return level; }
    @Override public int legacyconnector$viewDistance(ServerPlayer player) { return viewDistance; }

    @Inject(method = "getPlayers(Lnet/minecraft/world/level/ChunkPos;Z)Ljava/util/List;", at = @At("RETURN"), cancellable = true, require = 0)
    private void legacyconnector$includeFarTrackers(ChunkPos pos, boolean boundary, CallbackInfoReturnable<List<ServerPlayer>> cir) {
        if (boundary || !legacyconnector$farChunks.hasWatched()) return;
        // prepareTickingChunk also uses this list. Sending again from playerLoadedChunk would recurse.
        List<ServerPlayer> result = cir.getReturnValue();
        List<ServerPlayer> expanded = legacyconnector$farChunks.appendWatchers(pos.toLong(), result);
        if (expanded != null) cir.setReturnValue(expanded);
    }

    @Inject(method = "updateChunkTracking", at = @At("HEAD"), require = 0)
    private void legacyconnector$viewChanged(ServerPlayer player, ChunkPos pos, MutableObject<ClientboundLevelChunkWithLightPacket> packet,
            boolean wasLoaded, boolean load, CallbackInfo ci) {
        if (player.level() != level) return;
        if (!load && wasLoaded) ExtraChunkTracking.keeps(player, pos);
    }

    @Inject(method = "updatePlayerStatus", at = @At("HEAD"), require = 0)
    private void legacyconnector$releaseOnLeave(ServerPlayer player, boolean track, CallbackInfo ci) {
        if (!track) ExtraChunkTracking.release((ChunkMap) (Object) this, player);
    }

}
