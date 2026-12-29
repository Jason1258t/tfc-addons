package frontier;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.ChestType;

/** Identification only. The caller must authorize the target and distance before showing a card. */
public final class StorageSurvey {
    private StorageSurvey() {}

    /** Stage is advice for planning. No field certifies access, an assembled network or active cooling. */
    public record Device(ResourceLocation id,String name,String kind,String resource,String cooling,String stage,String hint) {}

    public static Optional<Device> at(ServerLevel level,BlockPos pos) {
        if (!level.getServer().isSameThread() || !level.isInWorldBounds(pos)
                || !level.getWorldBorder().isWithinBounds(pos)) return Optional.empty();
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        return chunk==null ? Optional.empty() : describe(chunk.getBlockState(pos));
    }

    static Optional<Device> describe(BlockState state) {
        var id=BuiltInRegistries.BLOCK.getKey(state.getBlock());
        // Optional equipment outside the base pack snapshot. Never infer cooling history from LIT.
        if (PizzaKeeping.FRIDGE_ID.equals(id.toString()))
            return Optional.of(new Device(id,"Пищевой холодильник","9 ячеек","Еда TFC",
                    "При питании срок расходуется вчетверо медленнее","II · кухня",
                    "Для заказов поставьте пустой холодильник вплотную к прилавку. Питание 120 В, 1 А. Выдача по чеку через меню кухни."));
        var type=StorageCatalog.find(id.toString());
        if (type==null) return Optional.empty();
        String kind=type.kind, hint=type.hint;
        if ((type==StorageCatalog.CHEST || type==StorageCatalog.TRAP) && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
            kind="Половина двойного сундука";
            hint="Проверьте вторую половину и права на обе. Собранный сундук учитывайте один раз.";
        }
        if ((type==StorageCatalog.VESSEL || type==StorageCatalog.BARREL || type==StorageCatalog.KEG)
                && state.getBlock().getStateDefinition().getProperty("sealed") instanceof BooleanProperty sealed) {
            hint=(state.getValue(sealed) ? "Сейчас запечатано. " : "Сейчас открыто. ")+hint;
        }
        return Optional.of(new Device(id,type.title,kind,type.resource,type.cooling,type.stage,hint));
    }
}
