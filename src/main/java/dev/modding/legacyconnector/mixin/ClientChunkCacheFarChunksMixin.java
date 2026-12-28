package dev.modding.legacyconnector.mixin;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.ChunkEvent;
import dev.modding.legacyconnector.core.FarChunks;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ClientChunkCache.class, priority = 1500)
public abstract class ClientChunkCacheFarChunksMixin implements FarChunks.Keeper {
    @Shadow @Final ClientLevel level;
    @Unique private final Set<Long> legacyconnector$wanted = ConcurrentHashMap.newKeySet();
    @Unique private final Map<Long, LevelChunk> legacyconnector$far = new ConcurrentHashMap<>();

    @Override
    public void legacyconnector$keepFar(ChunkPos pos, boolean keep) {
        if (keep) legacyconnector$wanted.add(pos.toLong());
        else {
            long key = pos.toLong();
            legacyconnector$wanted.remove(key);
            legacyconnector$release(key);
        }
    }

    @Unique
    private void legacyconnector$release(long pos) {
        LevelChunk chunk = legacyconnector$far.remove(pos);
        if (chunk != null) {
            MinecraftForge.EVENT_BUS.post(new ChunkEvent.Unload(chunk));
            level.unload(chunk);
        }
    }

    @Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/LevelChunk;", at = @At("RETURN"), cancellable = true, require = 0)
    private void legacyconnector$farChunk(int x, int z, ChunkStatus status, boolean require, CallbackInfoReturnable<LevelChunk> cir) {
        if (cir.getReturnValue() == null || cir.getReturnValue().isEmpty()) {
            LevelChunk chunk = legacyconnector$far.get(ChunkPos.asLong(x, z));
            if (chunk != null) cir.setReturnValue(chunk);
        }
    }

    @Inject(method = "replaceWithPacketData", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$takeFar(int x, int z, FriendlyByteBuf buffer, CompoundTag tag,
            Consumer<ClientboundLevelChunkPacketData.BlockEntityTagOutput> consumer, CallbackInfoReturnable<LevelChunk> cir) {
        long key = ChunkPos.asLong(x, z);
        if (!legacyconnector$wanted.contains(key)) return;
        ChunkPos pos = new ChunkPos(x, z);
        LevelChunk chunk = legacyconnector$far.computeIfAbsent(key, k -> new LevelChunk(level, pos));
        chunk.replaceWithPacketData(buffer, tag, consumer);
        level.onChunkLoaded(pos);
        dev.modding.legacyconnector.compat.SodiumSecondView.chunkTaken(level, x, z);
        MinecraftForge.EVENT_BUS.post(new ChunkEvent.Load(chunk, false));
        cir.setReturnValue(chunk);
    }

    @Inject(method = "replaceBiomes", at = @At("HEAD"), cancellable = true, require = 0)
    private void legacyconnector$farBiomes(int x, int z, FriendlyByteBuf buffer, CallbackInfo ci) {
        LevelChunk chunk = legacyconnector$far.get(ChunkPos.asLong(x, z));
        if (chunk != null) {
            chunk.replaceBiomes(buffer);
            ci.cancel();
        }
    }

    @Inject(method = "drop", at = @At("HEAD"), require = 0)
    private void legacyconnector$dropFar(int x, int z, CallbackInfo ci) {
        legacyconnector$release(ChunkPos.asLong(x, z));
    }
}
