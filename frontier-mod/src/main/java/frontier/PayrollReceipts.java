package frontier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.jetbrains.annotations.Nullable;

/** The payroll snapshot kept in the treasury chunk: it is saved in one chunk NBT together with the chest itself. */
public final class PayrollReceipts {
    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS=DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,Frontier.MOD_ID);
    public static final DeferredHolder<AttachmentType<?>,AttachmentType<CompoundTag>> RECEIPT=ATTACHMENTS.register("payroll_receipt",
        ()->AttachmentType.builder((java.util.function.Supplier<CompoundTag>)CompoundTag::new).serialize(CompoundTag.CODEC).build());
    private PayrollReceipts(){}
    private static @Nullable LevelChunk chunk(ServerLevel level,BlockPos pos){return level.hasChunkAt(pos)?level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4):null;}
    /** Only an already loaded chunk; null means unknown, never loaded on demand. */
    public static @Nullable CompoundTag read(ServerLevel level,BlockPos pos){LevelChunk chunk=chunk(level,pos);CompoundTag tag=chunk==null?null:chunk.getExistingDataOrNull(RECEIPT.get());return tag==null||tag.isEmpty()?null:tag.copy();}
    public static void write(ServerLevel level,BlockPos pos,long core,CompoundTag tag){
        LevelChunk chunk=chunk(level,pos);if(chunk==null)throw new IllegalStateException("treasury chunk not loaded");
        var updated=TreasuryReceipts.replace(chunk.getExistingDataOrNull(RECEIPT.get()),core,tag);
        chunk.setData(RECEIPT.get(),updated);chunk.setUnsaved(true);
    }
}
