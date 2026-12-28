package dev.modding.legacyconnector.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A {@code ChunkEvent.Load} handler may read the chunk that is loading, as 1.7.10 mods do (GregTech walks its tile entities). Forge answers
 * {@code getChunkNow} with that chunk, but {@code getChunk} waits for a load that only finishes after the handler returns: the server
 * thread hung for good while a world was created. Only a call that would have waited like that is answered here.
 */
@Mixin(value = ServerChunkCache.class, priority = 1500)
public abstract class ServerChunkCacheLoadingChunkMixin {
    @Shadow
    protected abstract ChunkHolder getVisibleChunkIfPresent(long pos);

    @Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;getChunkFutureMainThread(IILnet/minecraft/world/level/chunk/ChunkStatus;Z)Ljava/util/concurrent/CompletableFuture;"),
            cancellable = true, require = 0)
    private void legacyconnector$loadingChunk(int x, int z, ChunkStatus status, boolean create, CallbackInfoReturnable<ChunkAccess> cir) {
        if (status != ChunkStatus.FULL) return;
        ChunkHolder holder = getVisibleChunkIfPresent(ChunkPos.asLong(x, z));
        if (holder == null) return;
        var loading = ((ChunkHolderLoadingAccess) holder).legacyconnector$currentlyLoading();
        if (loading != null) cir.setReturnValue(loading);
    }
}
