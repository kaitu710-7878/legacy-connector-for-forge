package dev.modding.legacyconnector.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Legacy mods (and {@code ModelLoaderRegistry1182}) may register resource reload listeners from parallel mod-loading
 * workers or re-entrantly while {@link ReloadableResourceManager#createReload} passes {@code this.listeners} to
 * {@code SimpleReloadInstance.create}, causing {@code ConcurrentModificationException} in {@code SimpleReloadInstance.<init>}.
 * Backing {@code listeners} with a {@link CopyOnWriteArrayList} and passing a snapshot copy into
 * {@code SimpleReloadInstance.create} makes concurrent registration thread-safe and keeps {@code listenerCount},
 * {@code preparingListeners}, and the reload loop consistent.
 */
@Mixin(value = ReloadableResourceManager.class, priority = 1500)
public abstract class ReloadableResourceManagerConcurrentMixin {
    @Shadow
    @Final
    @Mutable
    private List<PreparableReloadListener> listeners;

    @Inject(method = "<init>", at = @At("TAIL"), require = 0)
    private void legacyconnector$concurrentListeners(PackType type, CallbackInfo ci) {
        this.listeners = new CopyOnWriteArrayList<>(this.listeners);
    }

    @ModifyArg(
            method = "createReload",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/packs/resources/SimpleReloadInstance;create("
                            + "Lnet/minecraft/server/packs/resources/ResourceManager;"
                            + "Ljava/util/List;"
                            + "Ljava/util/concurrent/Executor;"
                            + "Ljava/util/concurrent/Executor;"
                            + "Ljava/util/concurrent/CompletableFuture;"
                            + "Z)Lnet/minecraft/server/packs/resources/ReloadInstance;"
            ),
            index = 1,
            require = 0
    )
    private List<PreparableReloadListener> legacyconnector$snapshotListeners(List<PreparableReloadListener> current) {
        return new ArrayList<>(current);
    }
}
