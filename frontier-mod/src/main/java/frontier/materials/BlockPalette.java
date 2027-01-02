package frontier.materials;

import com.google.gson.Gson;
import frontier.materials.Materials.*;
import java.io.IOException;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/** Read the current server's datapack for each new request. Frozen plans retain concrete ids. */
public final class BlockPalette {
    private BlockPalette() {}

    public static Materials load(ServerLevel level) {
        try (var reader = level.getServer().getResourceManager().openAsReader(
                ResourceLocation.parse("frontier:materials/matrix.json"))) {
            var groups = new Gson().fromJson(reader,Group[].class);
            return new Materials(List.of(groups),BlockPalette::member);
        } catch (IOException e) {
            throw new IllegalStateException("Нет матрицы материалов",e);
        }
    }

    public static boolean member(String tag, String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id))
            .filter(b -> b.asItem() != Items.AIR)
            .filter(b -> b.defaultBlockState().is(TagKey.create(Registries.BLOCK,ResourceLocation.parse(tag))))
            .isPresent();
    }

    public static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id))
            .orElseThrow(() -> new IllegalArgumentException(id));
    }
    private static <T extends Comparable<T>> BlockState apply(BlockState state, Property<T> prop, String value) {
        return state.setValue(prop,prop.getValue(value).orElseThrow(() -> new IllegalArgumentException(prop+"="+value)));
    }
    public static BlockState state(State target) {
        var block = block(target.id());
        var result = block.defaultBlockState();
        for (var entry : target.properties().entrySet()) {
            var prop = block.getStateDefinition().getProperty(entry.getKey());
            if (prop == null) throw new IllegalArgumentException(target.toString());
            result = apply(result,prop,entry.getValue());
        }
        return result;
    }

    public static BlockPos at(BlockPos anchor, Pos p) { return anchor.offset(p.x(),p.y(),p.z()); }

    /** Compare the full serialized property set. The backing state maps may use identity semantics. */
    public static boolean compatible(BlockState original, BlockState target) {
        if (original == target) return true;
        if ((original.hasBlockEntity() || target.hasBlockEntity())
                && original.getBlock().getClass() != target.getBlock().getClass()) return false;
        return NbtUtils.writeBlockState(original).getCompound("Properties")
                .equals(NbtUtils.writeBlockState(target).getCompound("Properties"));
    }

    /** Check the intended support, including blocks which the same plan will install. */
    public static void validate(ServerLevel level, BlockPos anchor, Materials matrix, Plan plan) {
        var planned = new HashMap<BlockPos,BlockState>();
        for (var step : plan.layout()) {
            var p = at(anchor,step.cell().pos());
            var target = state(step.state());
            if (!level.hasChunkAt(p) || level.isOutsideBuildHeight(p) || !level.getWorldBorder().isWithinBounds(p))
                throw new IllegalStateException("Вне площадки " + p);
            if (step.keep() ? level.getBlockState(p) != target : !level.isEmptyBlock(p))
                throw new IllegalStateException("Участок изменён " + p);
            var original = state(step.cell().source());
            if (!compatible(original,target))
                throw new IllegalArgumentException("Несовместимое состояние " + original + " → " + target);
            planned.put(p,target);
        }
        for (var step : plan.layout()) {
            var p = at(anchor,step.cell().pos());
            var shape = matrix.group(step.state().id()).shape();
            Direction face = switch (shape) {
                case "cobble" -> Direction.UP;
                case "door" -> "lower".equals(step.state().properties().get("half")) ? Direction.UP : null;
                case "ladder" -> Objects.requireNonNull(Direction.byName(step.state().properties().get("facing")));
                default -> null;
            };
            if (face != null) {
                var base = p.relative(face.getOpposite());
                if (!planned.getOrDefault(base,level.getBlockState(base)).isFaceSturdy(level,base,face))
                    throw new IllegalStateException("Нет опоры " + base);
            }
            if (shape.equals("chest") && planned.getOrDefault(p.above(),level.getBlockState(p.above()))
                    .isRedstoneConductor(level,p.above())) throw new IllegalStateException("Закрыт сундук " + p);
        }
    }
}
