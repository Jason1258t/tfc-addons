package frontier;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

/** The TFC barrel did not retain NeoForgeData. The receipt and the tank share a chunk save. */
@EventBusSubscriber(modid=Frontier.MOD_ID, bus=EventBusSubscriber.Bus.MOD)
public final class DairyReceipt {
    private static final AttachmentType<CompoundTag> TYPE = AttachmentType.builder((Supplier<CompoundTag>)CompoundTag::new)
            .serialize(CompoundTag.CODEC).build();
    private DairyReceipt() {}

    @SubscribeEvent public static void register(RegisterEvent event) {
        event.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, helper ->
                helper.register(net.minecraft.resources.ResourceLocation.parse("frontier:dairy_receipt"), TYPE));
    }

    private static LevelChunk chunk(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    static boolean matches(ServerLevel level, BlockEntity barrel, UUID order, boolean poured, DairyTfc.Milk milk) {
        BlockPos pos = barrel.getBlockPos();
        var chunk = chunk(level, pos);
        var tag = chunk == null ? null : chunk.getExistingDataOrNull(TYPE);
        return tag != null && tag.hasUUID("Order") && order.equals(tag.getUUID("Order"))
                && tag.contains("Barrel", CompoundTag.TAG_LONG) && tag.getLong("Barrel") == pos.asLong()
                && (!tag.contains("Species") ? milk==DairyTfc.Milk.COW :
                    tag.contains("Species",CompoundTag.TAG_INT) && tag.getInt("Species")==milk.ordinal())
                && (DairyTfc.tank(barrel).getFluidInTank(0).isEmpty()
                    || DairyTfc.Milk.contents(DairyTfc.tank(barrel).getFluidInTank(0))==milk.ordinal())
                && tag.contains("Amount", CompoundTag.TAG_INT)
                && tag.getInt("Amount") == DairyTfc.tank(barrel).getFluidInTank(0).getAmount()
                && (!poured || DairyTfc.poured(DairyTfc.tank(barrel), tag.getInt("Amount") - DairyTfc.PORTION,milk)
                    && tag.getInt("Amount") >= DairyTfc.PORTION)
                && tag.getString("Step").equals(poured ? "POURED" : "RESERVED");
    }

    static void write(ServerLevel level, BlockEntity barrel, UUID order, boolean poured, DairyTfc.Milk milk) {
        BlockPos pos = barrel.getBlockPos();
        var chunk = chunk(level, pos);
        if (chunk == null) throw new IllegalStateException("unloaded dairy receiver");
        var tag = new CompoundTag();
        tag.putUUID("Order", order);
        tag.putInt("Species",milk.ordinal());
        tag.putLong("Barrel", pos.asLong());
        tag.putInt("Amount", DairyTfc.tank(barrel).getFluidInTank(0).getAmount());
        tag.putString("Step", poured ? "POURED" : "RESERVED");
        chunk.setData(TYPE, tag);
        chunk.setUnsaved(true);
    }
}
