package frontier;

import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The controller assigns visual sections. Neither structure matching nor collision uses them. */
public abstract class FormedBlock extends Block {
    public static final BooleanProperty FORMED = BooleanProperty.create("formed");

    protected FormedBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FORMED, false));
    }

    abstract BlockState section(BlockState state, int x, int y, int z);

    // Recesses must expose neighbouring faces without changing the original full-block light barrier.
    @Override
    protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        return level.getMaxLightLevel();
    }

    public static final class Frame extends FormedBlock {
        public enum Part implements StringRepresentable {
            DECK, FOOT, POST;

            @Override
            public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
        }

        public static final EnumProperty<Part> SECTION = EnumProperty.create("section", Part.class);
        private static final VoxelShape COLUMN = Block.box(3, 0, 3, 13, 16, 13);

        public Frame(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(SECTION, Part.DECK));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FORMED, SECTION);
        }

        @Override
        BlockState section(BlockState state, int x, int y, int z) {
            Part part = y == 0 ? Part.POST : x != 0 && z != 0 ? Part.FOOT : Part.DECK;
            return state.setValue(SECTION, state.getValue(FORMED) ? part : Part.DECK);
        }

        @Override
        protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
            return state.getValue(FORMED) && state.getValue(SECTION) == Part.POST
                    ? COLUMN : super.getOcclusionShape(state, level, pos);
        }
    }

    public static final class Roof extends FormedBlock {
        public enum Part implements StringRepresentable {
            CENTER, NORTH, EAST, SOUTH, WEST, NORTH_WEST, NORTH_EAST, SOUTH_EAST, SOUTH_WEST;

            @Override
            public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
        }

        public static final EnumProperty<Part> SECTION = EnumProperty.create("section", Part.class);
        public static final BooleanProperty SNOWY = BlockStateProperties.SNOWY;
        private static final Part[][] PLAN = {
            {Part.NORTH_WEST, Part.NORTH, Part.NORTH_EAST},
            {Part.WEST, Part.CENTER, Part.EAST},
            {Part.SOUTH_WEST, Part.SOUTH, Part.SOUTH_EAST}
        };
        private static final VoxelShape EAVES = Block.box(0, 0, 0, 16, 6, 16);

        public Roof(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(SECTION, Part.CENTER).setValue(SNOWY, false));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FORMED, SECTION, SNOWY);
        }

        // Snow layers sit at y=16 on the original full collision shape. Fill the visible gap only.
        static BlockState snowCover(BlockState state, BlockState above) {
            return state.setValue(SNOWY, state.getValue(FORMED) && above.is(BlockTags.SNOW));
        }

        @Override
        protected BlockState updateShape(BlockState state, Direction side, BlockState neighbour,
                                         LevelAccessor level, BlockPos pos, BlockPos neighbourPos) {
            return side == Direction.UP ? snowCover(state, neighbour)
                    : super.updateShape(state, side, neighbour, level, pos, neighbourPos);
        }

        @Override
        BlockState section(BlockState state, int x, int y, int z) {
            return state.setValue(SECTION, state.getValue(FORMED) ? PLAN[z + 1][x + 1] : Part.CENTER);
        }

        @Override
        protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
            return state.getValue(FORMED) ? EAVES : super.getOcclusionShape(state, level, pos);
        }
    }
}
