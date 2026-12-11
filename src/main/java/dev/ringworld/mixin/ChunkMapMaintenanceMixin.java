package dev.ringworld.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.ringworld.api.RingWorldApi;
import dev.ringworld.server.RingChunkMaintenanceBudget;
import dev.ringworld.server.RingChunkWorkContext;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Bound ordinary RingWorld chunk snapshot work; explicit save/flush paths stay vanilla.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMaintenanceMixin {
    @Shadow
    @Final
    private ServerLevel level;
    @Shadow
    private volatile Long2ObjectLinkedOpenHashMap<ChunkHolder> visibleChunkMap;
    @Shadow
    @Final
    private Long2LongMap nextChunkSaveTime;
    @Shadow
    @Final
    private AtomicInteger activeChunkWrites;
    @Shadow
    @Final
    private LongSet toDrop;
    @Shadow
    @Final
    private Queue<Runnable> unloadQueue;

    @Shadow
    private boolean saveChunkIfNeeded(ChunkHolder holder, long now) {
        throw new AssertionError();
    }

    @Unique
    private long[] saveKeys;
    @Unique
    private int saveCursor;
    @Unique
    private boolean saveAgain;
    @Unique
    private boolean ordinaryTick;
    @Unique
    private long start;
    @Unique
    private int tasks;
    @Unique
    private int saves;
    @Unique
    private RingChunkMaintenanceBudget budget;

    @Inject(method = "saveAllChunks", at = @At("HEAD"), cancellable = true)
    private void queueAutosave(boolean flushStorage, CallbackInfo ci) {
        if (flushStorage || !RingChunkWorkContext.periodicSave() || !RingWorldApi.isRingWorld(level)) return;
        if (saveKeys == null) {
            // Coordinates only: no retained holder/chunk graph and no worker reads of live chunks.
            saveKeys = visibleChunkMap.keySet().toLongArray();
            saveCursor = 0;
        } else saveAgain = true;
        ci.cancel();
    }

    @Shadow
    private void processUnloads(BooleanSupplier haveTime) {
        throw new AssertionError();
    }

    @Redirect(method = "saveAllChunks", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap;processUnloads(Ljava/util/function/BooleanSupplier;)V"))
    private void flushUnloads(ChunkMap map, BooleanSupplier haveTime) {
        boolean ordinary = ordinaryTick;
        ordinaryTick = false;
        try {
            processUnloads(haveTime);
        } finally {
            ordinaryTick = ordinary;
        }
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;)V", at = @At("HEAD"))
    private void begin(BooleanSupplier haveTime, CallbackInfo ci) {
        // Also clear an interrupted ordinary tick before the shutdown drain starts.
        ordinaryTick = false;
        if (!RingWorldApi.isRingWorld(level) || level.getServer().isCurrentlySaving()) return;
        ordinaryTick = true;
        start = System.nanoTime();
        tasks = 0;
        saves = 0;
        Runtime runtime = Runtime.getRuntime();
        budget = RingChunkMaintenanceBudget.select((long) toDrop.size() + unloadQueue.size(), Math.max(0, runtime.totalMemory() - runtime.freeMemory()), runtime.maxMemory());
        // Reserve a little progress for the sweep, then share the remainder with unload/eager work.
        int examined = 0;
        while (saveKeys != null && saveCursor < saveKeys.length && examined < 128 && saves < 4 && allowsWork()) {
            long key = saveKeys[saveCursor++];
            examined++;
            tasks++;
            ChunkHolder holder = visibleChunkMap.get(key);
            if (holder == null) continue; // Removed chunks use vanilla's pending-unload save path.
            nextChunkSaveTime.remove(key);
            saveChunkIfNeeded(holder, Util.getMillis());
        }
        if (saveKeys != null && saveCursor == saveKeys.length) {
            saveKeys = null;
            if (saveAgain) {
                saveAgain = false;
                saveKeys = visibleChunkMap.keySet().toLongArray();
                saveCursor = 0;
            }
        }
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;)V", at = @At("RETURN"))
    private void end(BooleanSupplier haveTime, CallbackInfo ci) {
        ordinaryTick = false;
    }

    @Unique
    private boolean allowsWork() {
        return saves < budget.saves() && tasks < budget.tasks() && activeChunkWrites.get() < 128 && (tasks == 0 || System.nanoTime() - start < budget.nanos());
    }

    @ModifyExpressionValue(method = "processUnloads", at = @At(value = "INVOKE", target = "Ljava/util/Queue;size()I"))
    private int boundedMandatoryDrain(int size) {
        return ordinaryTick ? Math.min(size, 2000) : size;
    }

    @Redirect(method = "processUnloads", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongIterator;hasNext()Z"))
    private boolean boundedDropScheduling(LongIterator iterator) {
        return (!ordinaryTick || allowsWork()) && iterator.hasNext();
    }

    @Redirect(method = {"processUnloads", "saveChunksEagerly"}, at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongIterator;nextLong()J"))
    private long countScan(LongIterator iterator) {
        if (ordinaryTick) tasks++;
        return iterator.nextLong();
    }

    @Redirect(method = {"processUnloads", "saveChunksEagerly"}, at = @At(value = "INVOKE", target = "Ljava/util/function/BooleanSupplier;getAsBoolean()Z"))
    private boolean deadline(BooleanSupplier haveTime) {
        if (!ordinaryTick) return haveTime.getAsBoolean();
        // One indivisible operation may exceed the soft budget; never starve cleanup on a busy tick.
        return allowsWork() && (tasks == 0 || haveTime.getAsBoolean());
    }

    @Redirect(method = "processUnloads", at = @At(value = "INVOKE", target = "Ljava/lang/Runnable;run()V"))
    private void unload(Runnable task) {
        if (ordinaryTick) tasks++;
        task.run();
    }

    @Inject(method = "save", at = @At("HEAD"))
    private void saveAttempt(ChunkAccess chunk, CallbackInfoReturnable<Boolean> cir) {
        if (ordinaryTick) saves++;
    }
}
