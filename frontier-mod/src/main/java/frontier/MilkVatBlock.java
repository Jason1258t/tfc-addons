package frontier;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class MilkVatBlock extends BaseEntityBlock {
    private static final MapCodec<MilkVatBlock> CODEC=simpleCodec(MilkVatBlock::new);
    private static final ResourceLocation BUCKET=ResourceLocation.parse("tfc:wooden_bucket");
    public MilkVatBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(HORIZONTAL_FACING,Direction.NORTH));
    }
    @Override public MapCodec<MilkVatBlock> codec() {return CODEC;}
    @Override protected RenderShape getRenderShape(BlockState state) {return RenderShape.MODEL;}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(HORIZONTAL_FACING);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext c) {
        // A picked-up block with copied BE data must never clone the inventory or the assignment.
        if (c.getItemInHand().has(DataComponents.BLOCK_ENTITY_DATA)) return null;
        return defaultBlockState().setValue(HORIZONTAL_FACING,c.getHorizontalDirection().getOpposite());
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {
        return state.setValue(HORIZONTAL_FACING,rotation.rotate(state.getValue(HORIZONTAL_FACING)));
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) {return new MilkVat(pos,state);}
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity placer,ItemStack stack) {
        if (placer instanceof ServerPlayer player && level.getBlockEntity(pos) instanceof MilkVat vat) vat.placed(player);
    }
    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
            Player player,InteractionHand hand,BlockHitResult hit) {
        if (!BUCKET.equals(BuiltInRegistries.ITEM.getKey(stack.getItem())))
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (hand!=InteractionHand.MAIN_HAND) return ItemInteractionResult.FAIL;
        if (player instanceof ServerPlayer actor) {
            if (!(level.getBlockEntity(pos) instanceof MilkVat vat) || !vat.use(actor)) {
                actor.displayClientMessage(Component.translatable("frontier.vat.refused"),false);
                return ItemInteractionResult.FAIL;
            }
            actor.displayClientMessage(vat.inspect(),true);
        }
        return ItemInteractionResult.SUCCESS;
    }
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,
            BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty()) return InteractionResult.PASS;
        if (player instanceof ServerPlayer actor && level.getBlockEntity(pos) instanceof MilkVat vat)
            actor.displayClientMessage(vat.inspect(),false);
        return InteractionResult.SUCCESS;
    }
    // Refuse before ServerPlayerGameMode damages the tool or acknowledges an apparent break.
    @SubscribeEvent public static void protect(BlockEvent.BreakEvent event) {
        if (event.getState().getBlock() instanceof MilkVatBlock && event.getLevel() instanceof ServerLevel world
                && event.getPlayer() instanceof ServerPlayer actor
                && (!(world.getBlockEntity(event.getPos()) instanceof MilkVat vat) || !vat.removable(world,actor))) {
            event.setCanceled(true);
            actor.displayClientMessage(Component.translatable("frontier.vat.locked"),false);
        }
    }
    @Override public boolean onDestroyedByPlayer(BlockState state,Level level,BlockPos pos,Player player,
            boolean willHarvest,FluidState fluid) {
        if (level instanceof ServerLevel world && (!(player instanceof ServerPlayer actor)
                || !(level.getBlockEntity(pos) instanceof MilkVat vat) || !vat.removable(world,actor))) return false;
        return super.onDestroyedByPlayer(state,level,pos,player,willHarvest,fluid);
    }
    @Override public boolean canEntityDestroy(BlockState state,BlockGetter world,BlockPos pos,Entity entity) {
        return false;
    }
    @Override public boolean canDropFromExplosion(BlockState state,BlockGetter level,BlockPos pos,Explosion explosion) {
        return false;
    }
    @Override public void onBlockExploded(BlockState state,Level level,BlockPos pos,Explosion explosion) {}
}
