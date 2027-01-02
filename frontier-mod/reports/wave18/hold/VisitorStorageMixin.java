package frontier.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import frontier.VisitorHold;
import frontier.VisitorRecoveryRegistry;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.neoforged.fml.ModList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Isolated prototype. Do not register before a separate storage review. */
@Mixin(EntityStorage.class)
abstract class VisitorStorageMixin implements VisitorHold.Lifetime {
    @Shadow @Final private ServerLevel level;
    @Shadow @Final private LongSet emptyChunks;
    @Unique private final VisitorHold frontier$hold=ModList.get().isLoaded("easy_npc")?null:new VisitorHold();

    @WrapOperation(method="loadEntities",require=1,allow=1,at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/chunk/storage/SimpleRegionStorage;read(Lnet/minecraft/world/level/ChunkPos;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Optional<CompoundTag>> frontier$read(SimpleRegionStorage storage,ChunkPos pos,
            Operation<CompletableFuture<Optional<CompoundTag>>> read) {
        var result=read.call(storage,pos);
        if (frontier$hold==null) return result;
        int version=SharedConstants.getCurrentVersion().getDataVersion().getVersion();
        return result.thenApply(value->{
            frontier$hold.capture(pos,value.orElse(null),version);
            return value;
        });
    }

    @WrapOperation(method="storeEntities",require=2,allow=2,at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/chunk/storage/SimpleRegionStorage;write(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> frontier$store(SimpleRegionStorage storage,ChunkPos pos,CompoundTag next,
            Operation<CompletableFuture<Void>> write) {
        if (frontier$hold==null || !frontier$hold.has(pos.toLong())) return write.call(storage,pos,next);
        if (!level.getServer().isSameThread())
            return CompletableFuture.failedFuture(new IllegalStateException("Off-thread visitor storage"));
        var registry=VisitorRecoveryRegistry.get(level);
        var merged=frontier$hold.merge(pos,next,SharedConstants.getCurrentVersion().getDataVersion().getVersion(),
                level.dimension().location().toString(),id->{
                    var intent=registry.get(id);
                    return intent==null || level.getEntity(id)!=null?null:intent.id();
                });
        // Vanilla already marked an empty save before invoking write(pos, null).
        if (next==null && merged!=null) emptyChunks.remove(pos.toLong());
        return write.call(storage,pos,merged);
    }

    @Override public void frontier$unloaded(long chunk) {
        if (frontier$hold!=null) frontier$hold.unload(chunk);
    }
}
