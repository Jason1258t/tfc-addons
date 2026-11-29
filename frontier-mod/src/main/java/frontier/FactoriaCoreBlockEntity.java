package frontier;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Проверка неподвижной схемы 3×3×3 и синхронное переключение визуального состояния всех частей. */
public class FactoriaCoreBlockEntity extends BlockEntity {
    private static final List<Part> PARTS = createParts();
    private int ticks;

    public FactoriaCoreBlockEntity(BlockPos pos, BlockState state) {
        super(Frontier.FACTORIA_CORE_BE.get(), pos, state);
    }

    public boolean refresh() {
        if (level == null || level.isClientSide) return false;
        return applyFormed(level, worldPosition, matches(level, worldPosition));
    }

    public static void tick(Level level, BlockPos pos, FactoriaCoreBlockEntity core) {
        if (level.isClientSide || ++core.ticks < 40) return;
        core.ticks = 0;
        core.refresh();
    }

    /** Возвращает результат проверки схемы; заодно применяет его к контроллеру и всем существующим частям. */
    static boolean applyFormed(Level level, BlockPos core, boolean formed) {
        for (Part part : PARTS) setFormed(level, core.offset(part.x, part.y, part.z), formed);
        return formed;
    }

    private static boolean matches(Level level, BlockPos core) {
        for (Part part : PARTS) {
            if (!level.getBlockState(core.offset(part.x, part.y, part.z)).is(part.block)) return false;
        }
        return true;
    }

    private static void setFormed(Level level, BlockPos pos, boolean formed) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof FormedBlock) && !(state.getBlock() instanceof FactoriaCoreBlock)) return;
        if (state.getValue(FormedBlock.FORMED) == formed) return;
        // Сами части не запускают повторную цепочку соседских проверок: контроллер уже пересчитывает всю схему.
        level.setBlock(pos, state.setValue(FormedBlock.FORMED, formed), Block.UPDATE_CLIENTS);
    }

    private static List<Part> createParts() {
        List<Part> parts = new ArrayList<>(23);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                parts.add(new Part(x, -1, z, Frontier.FACTORIA_FRAME.get()));
                parts.add(new Part(x, 1, z, Frontier.FACTORIA_ROOF.get()));
            }
        }
        for (int x : new int[] {-1, 1}) {
            for (int z : new int[] {-1, 1}) parts.add(new Part(x, 0, z, Frontier.FACTORIA_FRAME.get()));
        }
        parts.add(new Part(0, 0, 0, Frontier.FACTORIA_CORE.get()));
        return List.copyOf(parts);
    }

    private record Part(int x, int y, int z, Block block) {}
}
