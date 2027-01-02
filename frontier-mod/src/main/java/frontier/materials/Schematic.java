package frontier.materials;

import frontier.materials.Materials.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.core.BlockPos;

/** Sparse structure. No world NBT, entities, air, inventory or ownership. */
public final class Schematic {
    private Schematic() {}
    public record Export(Pos offset, CompoundTag structure) {}
    private static ListTag xyz(int x, int y, int z) {
        var tag = new ListTag();
        for (int i : new int[]{x,y,z}) tag.add(IntTag.valueOf(i));
        return tag;
    }
    public static Export export(ServerLevel level, Plan plan, Map<String,Integer> stock) {
        var steps = plan.confirm(stock).layout().stream().filter(p -> !p.keep()).toList();
        var xs = new IntSummaryStatistics();
        var ys = new IntSummaryStatistics();
        var zs = new IntSummaryStatistics();
        for (var step : steps) {
            var p = step.cell().pos();
            xs.accept(p.x()); ys.accept(p.y()); zs.accept(p.z());
        }
        if (steps.isEmpty()) throw new IllegalArgumentException("Нет добавлений");
        var root = new CompoundTag();
        var blocks = new ListTag();
        var palette = new ListTag();
        root.putInt("DataVersion",SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        root.put("size",xyz(xs.getMax()-xs.getMin()+1,ys.getMax()-ys.getMin()+1,zs.getMax()-zs.getMin()+1));
        for (var step : steps) {
            var p = step.cell().pos();
            var state = BlockPalette.state(step.state());
            var serialized = NbtUtils.writeBlockState(state);
            if (!palette.contains(serialized)) palette.add(serialized);
            var row = new CompoundTag();
            row.putInt("state",palette.indexOf(serialized));
            row.put("pos",xyz(p.x()-xs.getMin(),p.y()-ys.getMin(),p.z()-zs.getMin()));
            if (step.state().fill() != null) {
                String fill = step.state().fill();
                if (!step.state().id().equals("copycats:copycat_block")
                        || !Set.of("tfc:wood/planks/oak","tfc:wood/planks/maple","tfc:wood/planks/birch").contains(fill))
                    throw new IllegalArgumentException("Нет адаптера облицовки " + step);
                var entity = Objects.requireNonNull(((EntityBlock)state.getBlock()).newBlockEntity(BlockPos.ZERO,state));
                var skin = new CompoundTag();
                var material = BlockPalette.block(fill);
                skin.putString("id",BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()).toString());
                skin.put("Item",new ItemStack(material).save(level.registryAccess()));
                skin.put("Material",NbtUtils.writeBlockState(material.defaultBlockState()));
                skin.putBoolean("EnableCT",true);
                row.put("nbt",skin);
            }
            blocks.add(row);
        }
        root.put("blocks",blocks);
        root.put("palette",palette);
        root.put("entities",new ListTag());
        return new Export(new Pos(xs.getMin(),ys.getMin(),zs.getMin()),root);
    }
}
