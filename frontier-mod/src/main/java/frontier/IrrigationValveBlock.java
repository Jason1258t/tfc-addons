package frontier;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class IrrigationValveBlock extends BaseEntityBlock {
    private static final MapCodec<IrrigationValveBlock> CODEC=simpleCodec(IrrigationValveBlock::new);
    private static final VoxelShape SHAPE=Block.box(1,0,1,15,14,15);
    @Override public MapCodec<IrrigationValveBlock> codec() { return CODEC; }
    public IrrigationValveBlock(Properties p) {
        super(p);
        registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH));
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter world,BlockPos pos,CollisionContext ctx) {
        return SHAPE;
    }
    @Override protected RenderShape getRenderShape(BlockState state) {return RenderShape.MODEL;}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext c) {
        var face=c.getClickedFace();
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                face.getAxis().isHorizontal()?face:c.getHorizontalDirection().getOpposite());
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {
        var facing=BlockStateProperties.HORIZONTAL_FACING;
        return state.setValue(facing,rotation.rotate(state.getValue(facing)));
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) {return new IrrigationValve(pos,state);}
    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
            Player player,InteractionHand hand,BlockHitResult hit) {
        if (hand==InteractionHand.MAIN_HAND) for (var crop:FieldCrop.values()) if (crop.seed(stack)) {
            if (player instanceof ServerPlayer actor && level.getBlockEntity(pos) instanceof IrrigationValve valve)
                actor.displayClientMessage(Component.literal(valve.use(actor,crop)),false);
            return ItemInteractionResult.SUCCESS;
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,
                                                           BlockHitResult hit) {
        if (player instanceof ServerPlayer actor && level.getBlockEntity(pos) instanceof IrrigationValve valve) {
            String message=actor.getMainHandItem().isEmpty()?valve.emptyHand(actor):null;
            actor.displayClientMessage(message==null?Component.translatable("frontier.irrigation.help"):Component.literal(message),false);
        }
        return InteractionResult.SUCCESS;
    }
}
