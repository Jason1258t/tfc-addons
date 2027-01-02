package frontier;

import frontier.FieldAccess.Plot;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;

/** Only the exact TFC growth call can join a new fruit block entity to a planted stem. */
public final class PumpkinFruit {
    private static final ResourceLocation STEM = ResourceLocation.parse("tfc:crop/pumpkin");
    private static final ResourceLocation FRUIT = ResourceLocation.parse("tfc:pumpkin");
    private static final String PLANT = "FrontierPumpkinStem", PAIR = "FrontierPumpkinFruit";
    private static final ThreadLocal<Birth> PLACING = new ThreadLocal<>();

    private PumpkinFruit() {}

    private static @Nullable BlockEntity live(ServerLevel level, BlockPos pos, ResourceLocation id) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4);
        if (chunk == null || !id.equals(BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(pos).getBlock()))) return null;
        var be = chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK);
        return be != null && !be.isRemoved() && be.getLevel() == level && be.getBlockPos().equals(pos) ? be : null;
    }

    // As with SownStrip, TFC 4.2.9 skips NeoForgeData. The component belongs only to the BE,
    // never to the perishable item that DecayingBlock.onRemove drops.
    private static void write(BlockEntity be, CompoundTag data) {
        var components = DataComponentMap.builder().addAll(be.components());
        if (data.isEmpty()) components.set(DataComponents.CUSTOM_DATA,null);
        else components.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
        be.setComponents(components.build());
        be.setChanged();
    }

    private static CompoundTag identity(Plot plot, ResourceLocation world, UUID plant) {
        var tag = new CompoundTag();
        tag.putUUID("Plant",plant);
        tag.putUUID("Order",plot.order());
        tag.putUUID("Farmer",plot.farmer());
        tag.putUUID("Town",plot.town());
        tag.putUUID("Owner",plot.owner());
        tag.putString("World",world.toString());
        tag.putLong("Core",plot.core().asLong());
        tag.putLong("Work",plot.work().asLong());
        tag.putLong("Stem",plot.plant().asLong());
        return tag;
    }

    static boolean markStem(ServerLevel level, Plot plot) {
        var stem = live(level,plot.plant(),STEM);
        return stem != null && stamp(stem,plot,level.dimension().location());
    }

    static boolean stamp(BlockEntity stem, Plot plot, ResourceLocation world) {
        var data = SownStrip.marker(stem);
        if (data.contains(PLANT) || !stem.getBlockPos().equals(plot.plant())) return false;
        data.put(PLANT,identity(plot,world,UUID.randomUUID()));
        write(stem,data);
        return true;
    }

    static boolean matches(CompoundTag plant, Plot plot, ResourceLocation world) {
        return plant.hasUUID("Plant") && identity(plot,world,plant.getUUID("Plant")).equals(plant);
    }

    static CompoundTag pair(CompoundTag plant, BlockPos pos) {
        var pair = plant.copy();
        pair.putLong("Fruit",pos.asLong());
        return pair;
    }

    static @Nullable BlockPos find(ServerLevel level, Plot plot) {
        var stem = live(level,plot.plant(),STEM);
        if (stem == null) return null;
        var plant = SownStrip.marker(stem).getCompound(PLANT);
        if (!matches(plant,plot,level.dimension().location())) return null;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var pos = plot.plant().relative(direction);
            var fruit = live(level,pos,FRUIT);
            if (fruit != null && paired(plant,fruit) && !stack(level,pos).isEmpty()) return pos;
        }
        return null;
    }

    static boolean paired(CompoundTag plant, BlockEntity fruit) {
        return plant.hasUUID("Plant") && pair(plant,fruit.getBlockPos()).equals(SownStrip.marker(fruit).get(PAIR));
    }

    static ItemStack stack(ServerLevel level, BlockPos pos) {
        var fruit = live(level,pos,FRUIT);
        if (fruit == null || !SownStrip.marker(fruit).contains(PAIR)) return ItemStack.EMPTY;
        try {
            var item = (ItemStack)DairyTfc.read(fruit,"getStack");
            if (item.getCount() == 1 && FRUIT.equals(BuiltInRegistries.ITEM.getKey(item.getItem())))
                return KitchenReadiness.detached(level,item);
        } catch (RuntimeException | LinkageError unavailable) {
            // An uninspectable fruit cannot be taken.
        }
        return ItemStack.EMPTY;
    }

    /** Scoped to the one setBlockAndUpdate inside postGrowthTick. A second construction at the
     * same position, including a synchronous neighbor replacement, invalidates the observation. */
    public static final class Birth {
        private final ServerLevel level;
        private final BlockEntity stem;
        private final CompoundTag plant;
        private final BlockPos target;
        private BlockEntity created;
        private boolean ambiguous;

        private Birth(ServerLevel level, BlockEntity stem, CompoundTag plant, BlockPos target) {
            this.level = level;
            this.stem = stem;
            this.plant = plant;
            this.target = target.immutable();
        }

        public void end() { PLACING.remove(); }

        public void confirm() {
            if (ambiguous || created == null || live(level,target,FRUIT) != created
                    || live(level,stem.getBlockPos(),STEM) != stem
                    || !plant.equals(SownStrip.marker(stem).get(PLANT))) return;
            bind(created,plant);
        }
    }

    public static @Nullable Birth begin(Level world, BlockPos stem, Object growing, BlockPos pos, BlockState fruit) {
        if (!(world instanceof ServerLevel level) || !FRUIT.equals(BuiltInRegistries.BLOCK.getKey(fruit.getBlock()))
                || PLACING.get() != null || stem.getY() != pos.getY() || stem.distManhattan(pos) != 1) return null;
        var be = live(level,stem,STEM);
        if (be == null || be != growing) return null;
        var plant = SownStrip.marker(be).getCompound(PLANT);
        if (!plant.hasUUID("Plant") || !plant.hasUUID("Order") || plant.getLong("Stem") != stem.asLong()
                || !level.dimension().location().toString().equals(plant.getString("World"))) return null;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4);
        if (chunk == null || !chunk.getBlockState(pos).canBeReplaced() || chunk.getBlockState(pos).hasBlockEntity()) return null;
        var birth = new Birth(level,be,plant,pos);
        PLACING.set(birth);
        return birth;
    }

    public static void constructed(BlockEntity be) {
        var birth = PLACING.get();
        if (birth == null || !birth.target.equals(be.getBlockPos())) return;
        if (birth.created != null) birth.ambiguous = true;
        birth.created = be;
    }

    static void bind(BlockEntity fruit, CompoundTag plant) {
        var data = SownStrip.marker(fruit);
        if (data.contains(PAIR)) return;
        data.put(PAIR,pair(plant,fruit.getBlockPos()));
        write(fruit,data);
    }

    /** setPlacedBy, carving and decay can replace the stored item without replacing the BE. */
    public static void invalidate(BlockEntity fruit) {
        if (!fruit.components().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).contains(PAIR)) return;
        var data = SownStrip.marker(fruit);
        data.remove(PAIR);
        write(fruit,data);
    }
}
