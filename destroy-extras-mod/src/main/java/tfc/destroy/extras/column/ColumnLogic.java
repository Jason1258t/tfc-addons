package tfc.destroy.extras.column;

import blusunrize.immersiveengineering.api.multiblocks.blocks.component.IServerTickableComponent;
import blusunrize.immersiveengineering.api.multiblocks.blocks.env.IInitialMultiblockContext;
import blusunrize.immersiveengineering.api.multiblocks.blocks.env.IMultiblockContext;
import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockLogic;
import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockState;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.CapabilityPosition;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.MultiblockOrientation;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.RelativeBlockFace;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.ShapeType;
import blusunrize.immersiveengineering.common.fluids.ArrayFluidHandler;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.recipe.HeatCondition;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import tfc.destroy.extras.separation.SeparationRecipe;

/** Один мастер владеет всеми фракциями, выходы физически разнесены по ярусам. */
public final class ColumnLogic implements IMultiblockLogic<ColumnLogic.State>, IServerTickableComponent<ColumnLogic.State> {
    private static final int TRAYS = 5;

    @Override public State createInitialState(IInitialMultiblockContext<State> context) {
        return new State(context);
    }

    @Override public Function<BlockPos, VoxelShape> shapeGetter(ShapeType type) {
        return pos -> Shapes.block();
    }

    private static CapabilityPosition port(int x, int y, int z, Direction side) {
        var face = RelativeBlockFace.from(new MultiblockOrientation(Direction.NORTH, false), side);
        return new CapabilityPosition(x, y, z, face);
    }

    @Override public void registerCapabilities(CapabilityRegistrar<State> registrar) {
        registrar.registerAt(Capabilities.FluidHandler.BLOCK, port(1, 0, 2, Direction.SOUTH), s -> s.feedPort);
        for (int tray = 1; tray <= TRAYS; tray++) {
            int index = tray - 1;
            var face = tray % 2 == 1 ? Direction.EAST : Direction.WEST;
            registrar.registerAt(Capabilities.FluidHandler.BLOCK,
                port(1 + face.getStepX(), tray, 1, face), s -> s.outlets[index]);
        }
    }

    @Override public ItemInteractionResult click(IMultiblockContext<State> context, BlockPos pos, Player player,
                                                InteractionHand hand, BlockHitResult hit, boolean client) {
        if (!player.getItemInHand(hand).isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (!client) player.displayClientMessage(context.getState().message(pos.getY()), true);
        return ItemInteractionResult.SUCCESS;
    }

    @Override public void tickServer(IMultiblockContext<State> context) {
        var mb = context.getLevel();
        var level = mb.getRawLevel();
        var heat = mb.toAbsolute(Column.HEATER);
        if (!level.hasChunkAt(heat)) return;
        context.getState().tick(level, heat, mb.toAbsolute(Column.CELL));
    }

    public static final class State implements IMultiblockState {
        private final Runnable dirty;
        private final FluidTank feed;
        private final FluidTank[] trays = new FluidTank[TRAYS];
        private final ArrayFluidHandler feedPort;
        private final ArrayFluidHandler[] outlets = new ArrayFluidHandler[TRAYS];
        private int progress, batches, blocked, duration;
        private String status = "empty";
        private BlockPos master;
        private SeparationRecipe lastRecipe;
        private FluidStack portion = FluidStack.EMPTY;
        private List<FluidStack> products = List.of();

        State(IInitialMultiblockContext<State> context) {
            dirty = context.getMarkDirtyRunnable();
            var level = context.levelSupplier();
            feed = new FluidTank(4000, stack -> level.get() != null && (master == null
                ? SeparationRecipe.accepts(level.get(), "column", stack)
                : SeparationRecipe.accepts(level.get(), "column", stack, master)));
            feedPort = ArrayFluidHandler.fillOnly(feed, dirty);
            for (int i = 0; i < TRAYS; i++) {
                trays[i] = new FluidTank(1000);
                outlets[i] = ArrayFluidHandler.drainOnly(trays[i], dirty);
            }
        }

        public int progress() { return progress; }
        public int batches() { return batches; }
        public String status() { return status; }
        public int blockedTray() { return blocked; }
        public FluidStack input() { return feed.getFluid().copy(); }
        public FluidStack output(int tray) { return trays[tray - 1].getFluid().copy(); }

        private Component message(int tray) {
            if (tray > 0) {
                FluidStack product = output(tray);
                return Component.translatable("column.destroy_extras.tray", tray,
                    product.isEmpty() ? Component.literal("—") : product.getHoverName(), product.getAmount());
            }
            return Component.translatable("column.destroy_extras.info",
                Component.translatable("column.destroy_extras." + status, blocked),
                progress, duration, feed.getFluidAmount(), batches);
        }

        // Дополнение той же жидкостью сохраняет ход партии. Смена рецепта при /reload
        // или после загрузки мира не переносит оплаченные тики на другие продукты.
        private boolean sameBatch(FluidStack next, int time, List<FluidStack> results) {
            if (duration != time || !FluidStack.matches(next, portion) || results.size() != products.size()) return false;
            for (int i = 0; i < results.size(); i++)
                if (!FluidStack.matches(results.get(i), products.get(i))) return false;
            return true;
        }

        private void reset() {
            if (progress != 0) dirty.run();
            progress = 0;
            duration = 0;
            lastRecipe = null;
            portion = FluidStack.EMPTY;
            products = List.of();
        }

        // Разборку выполняет IE. Перед списанием исключаем частично выгруженный
        // мультиблок и оставшийся после принудительной замены одиночный мастер.
        private boolean complete(Level level, BlockPos center) {
            var block = Column.TOWER.registration.block().get();
            for (var pos : BlockPos.betweenClosed(center.offset(-1, 0, -1), center.offset(1, 5, 1))) {
                if (!level.hasChunkAt(pos) || !level.getBlockState(pos).is(block)) return false;
            }
            return true;
        }

        private void tick(Level level, BlockPos heat, BlockPos controller) {
            master = controller;
            blocked = 0;
            var recipe = feed.isEmpty() ? null : SeparationRecipe.find(level, "column", feed.getFluid(), master,
                progress > 0 ? portion : FluidStack.EMPTY, lastRecipe);
            if (recipe == null) {
                status = feed.isEmpty() || SeparationRecipe.accepts(level, "column", feed.getFluid(), master)
                    ? "empty" : "invalid";
                reset();
                return;
            }
            if (lastRecipe != recipe) {
                var next = feed.getFluid().copyWithAmount(recipe.inputAmount());
                var results = recipe.outputs();
                if (results.isEmpty() || results.size() > TRAYS || results.stream().anyMatch(FluidStack::isEmpty)) {
                    status = "invalid";
                    reset();
                    return;
                }
                if (!sameBatch(next, recipe.duration(), results)) reset();
                lastRecipe = recipe;
                portion = next;
                duration = recipe.duration();
                products = results;
            }
            if (!HeatCondition.HEATED.testBlazeBurner(BasinBlockEntity.getHeatLevelOf(level.getBlockState(heat)))) {
                status = "heat";
                return;
            }
            for (int i = 0; i < products.size(); i++) {
                FluidStack product = products.get(i);
                if (product.isEmpty() || trays[i].fill(product, FluidAction.SIMULATE) != product.getAmount()) {
                    status = "blocked";
                    blocked = i + 1;
                    return;
                }
            }
            if ((progress == 0 || progress + 1 >= duration) && !complete(level, heat.above())) {
                status = "incomplete";
                return;
            }
            status = "running";
            if (++progress >= duration) {
                // Проверили все нужные баки в этом же тике. Никаких внешних обработчиков между проверкой и записью.
                feed.drain(recipe.inputAmount(), FluidAction.EXECUTE);
                for (int i = 0; i < products.size(); i++) trays[i].fill(products.get(i), FluidAction.EXECUTE);
                reset();
                batches++;
            }
            dirty.run();
        }

        @Override public void writeSaveNBT(CompoundTag tag, HolderLookup.Provider reg) {
            tag.put("Feed", feed.writeToNBT(reg, new CompoundTag()));
            for (int i = 0; i < TRAYS; i++) tag.put("Tray" + (i + 1), trays[i].writeToNBT(reg, new CompoundTag()));
            if (progress > 0) {
                tag.put("Portion", portion.saveOptional(reg));
                tag.putInt("Duration", duration);
                tag.putInt("Count", products.size());
                for (int i = 0; i < products.size(); i++) tag.put("Product" + i, products.get(i).saveOptional(reg));
            }
            tag.putInt("Progress", progress);
            tag.putInt("Batches", batches);
        }

        @Override public void readSaveNBT(CompoundTag tag, HolderLookup.Provider reg) {
            feed.readFromNBT(reg, tag.getCompound("Feed"));
            for (int i = 0; i < TRAYS; i++) trays[i].readFromNBT(reg, tag.getCompound("Tray" + (i + 1)));
            lastRecipe = null;
            duration = Math.max(0, tag.getInt("Duration"));
            progress = Math.clamp(tag.getInt("Progress"), 0, Math.max(0, duration - 1));
            portion = FluidStack.parseOptional(reg, tag.getCompound("Portion"));
            products = new ArrayList<>();
            for (int i = 0; i < Math.min(tag.getInt("Count"), TRAYS); i++)
                products.add(FluidStack.parseOptional(reg, tag.getCompound("Product" + i)));
            batches = Math.max(0, tag.getInt("Batches"));
        }
    }
}
