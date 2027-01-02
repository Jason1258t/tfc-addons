package frontier;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import java.util.UUID;

import net.minecraft.network.chat.Component;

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
public final class MailboxBlock extends BaseEntityBlock {
    private static final MapCodec<MailboxBlock> CODEC=simpleCodec(MailboxBlock::new);

    public MailboxBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(HORIZONTAL_FACING,Direction.NORTH));
    }
    @Override public MapCodec<MailboxBlock> codec() {return CODEC;}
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
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) {return new Box(pos,state);}
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity placer,ItemStack stack) {
        if (placer instanceof ServerPlayer player && level.getBlockEntity(pos) instanceof Box box) {
            box.owner=player.getUUID();
            box.seal=UUID.randomUUID();
            box.setChanged();
        }
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
            Player player,InteractionHand hand,BlockHitResult hit) {
        if (hand!=InteractionHand.MAIN_HAND) return ItemInteractionResult.FAIL;
        if (player instanceof ServerPlayer actor) MailMenu.open(actor,pos);
        return ItemInteractionResult.SUCCESS;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,
            BlockHitResult hit) {
        if (player instanceof ServerPlayer actor) MailMenu.open(actor,pos);
        return InteractionResult.SUCCESS;
    }

    // The address and both slots are written in one settlement file with the consignment.
    // The physical box provides the unique key. No hopper, menu inventory or droppable copy.
    public static final class Box extends BlockEntity {
        UUID owner,seal;
        Box(BlockPos p,BlockState s) {super(Frontier.MAILBOX_BE.get(),p,s);}
        @Override protected void saveAdditional(CompoundTag n,HolderLookup.Provider lookup) {
            super.saveAdditional(n,lookup);
            if (owner!=null && seal!=null) { n.putUUID("Owner",owner); n.putUUID("Seal",seal); }
        }
        @Override protected void loadAdditional(CompoundTag n,HolderLookup.Provider lookup) {
            super.loadAdditional(n,lookup);
            owner=n.hasUUID("Owner")?n.getUUID("Owner"):null;
            seal=n.hasUUID("Seal")?n.getUUID("Seal"):null;
        }
    }
    private static boolean removable(ServerLevel l,BlockPos p,Player actor) {
        return l.getBlockEntity(p) instanceof Box box && (box.owner==null || actor.getUUID().equals(box.owner))
                && MailRoutes.get(l).removable(p,box.seal);
    }
    @SubscribeEvent public static void protect(BlockEvent.BreakEvent event) {
        if (event.getState().getBlock() instanceof MailboxBlock && event.getLevel() instanceof ServerLevel l
                && !removable(l,event.getPos(),event.getPlayer())) {
            event.setCanceled(true);
            event.getPlayer().displayClientMessage(Component.literal("Сначала освободите и отключите свой ящик"),true);
        }
    }
    @Override public boolean onDestroyedByPlayer(BlockState state,Level l,BlockPos pos,Player player,
            boolean harvest,FluidState fluid) {
        if (l instanceof ServerLevel level && !removable(level,pos,player)) return false;
        return super.onDestroyedByPlayer(state,l,pos,player,harvest,fluid);
    }
    @Override public boolean canEntityDestroy(BlockState state,BlockGetter world,BlockPos pos,Entity entity) {return false;}
    @Override public boolean canDropFromExplosion(BlockState state,BlockGetter level,BlockPos pos,Explosion e) {return false;}
    @Override public void onBlockExploded(BlockState state,Level level,BlockPos pos,Explosion e) {}
}
