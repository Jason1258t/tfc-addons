package tfc.destroy.extras.devtest;

import static net.minecraft.core.Direction.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.fluids.pump.PumpBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import java.util.List;
import java.util.Objects;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.column.Column;
import tfc.destroy.extras.column.ColumnLogic;
import tfc.destroy.extras.separation.SeparationRecipe;

/** Только одноразовый стенд. После подачи нефти до контрольной чаши никаких командных переливов. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class ColumnLineTest {
    private record Run(String name, String fluid, int amount, List<Integer> volumes) {
        FluidStack input() {
            return new FluidStack(BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(fluid)).orElseThrow(), amount);
        }
    }

    private static final Run OIL = new Run("crude_oil", "createdieselgenerators:crude_oil", 400, List.of(9,24,14,53,1000));
    private static final List<Run> RUNS = List.of(
        new Run("brine", "minecraft:water", 1000, List.of(500,500)),
        new Run("borax", "minecraft:water", 1000, List.of(500,500)),
        new Run("reject", "minecraft:water", 1000, List.of()),
        new Run("moonshine", "destroy:undistilled_moonshine", 1000, List.of(200,800)),
        new Run("ethanol_from_moonshine", "destroy:moonshine", 400, List.of(200,200)),
        new Run("cinnabar", "destroy:molten_cinnabar", 1000, List.of(516,614)),
        new Run("urine", "destroy:urine", 500, List.of(500)), OIL);
    private static final List<String> STAGES = List.of("build", "feed", "blocked", "release", "collect", "finish");
    private static final ResourceLocation SAVE = DestroyExtras.rl("test/column_line");
    private final ServerLevel level;

    private ColumnLineTest(ServerLevel level) { this.level = level; }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("industryline").requires(s -> s.hasPermission(2));
        for (String stage : STAGES)
            root.then(Commands.literal(stage).executes(c -> run(c.getSource(), stage)));
        event.getDispatcher().register(root);
    }

    private static int run(CommandSourceStack source, String stage) {
        try {
            var level = source.getLevel();
            var storage = level.getServer().getCommandStorage();
            var tag = storage.get(SAVE).copy();
            int index = STAGES.indexOf(stage);
            require(level == level.getServer().overworld() && index == tag.getInt("Step"), "stage " + index);
            if (stage.equals("release")) require(level.getGameTime() - tag.getLong("Blocked") >= 200, "short pause");
            var test = new ColumnLineTest(level);
            for (int i = 0; i < RUNS.size(); i++) {
                var job = RUNS.get(i);
                if (index >= 3 && job != OIL) continue;
                var base = new BlockPos(7 + 12 * (i % 3), -55, 8 + 14 * (i / 3));
                var detail = test.inspect(base, job, stage);
                source.sendSystemMessage(Component.literal("LINE " + stage + " " + job.name + " " + detail));
            }
            if (stage.equals("blocked")) tag.putLong("Blocked", level.getGameTime());
            tag.putInt("Step", index + 1);
            storage.set(SAVE, tag);
            source.sendSystemMessage(Component.literal("LINE END " + stage + " tick=" + level.getGameTime() + " passed=1"));
            return 1;
        } catch (Exception | LinkageError error) {
            source.sendSystemMessage(Component.literal("LINE ASSERTFAIL " + stage + " " + error));
            error.printStackTrace();
            return 0;
        }
    }

    private static void require(boolean value, String detail) {
        if (!value) throw new IllegalStateException(detail);
    }

    private IFluidHandler port(BlockPos pos, Direction dir) {
        return Objects.requireNonNull(level.getCapability(Capabilities.FluidHandler.BLOCK, pos, dir), pos + " " + dir);
    }

    private static Direction side(int tray) { return tray % 2 == 1 ? EAST : WEST; }

    private static BlockPos pump(BlockPos base, int tray) {
        return base.north().above(tray).relative(side(tray), 3);
    }

    private IFluidHandler tank(BlockPos base, int tray) {
        return port(pump(base, tray).relative(side(tray)), side(tray).getOpposite());
    }

    private void connect(BlockPos base, int tray) {
        var face = side(tray);
        var pump = pump(base, tray);
        var gear = pump.north();
        var motor = gear.relative(face);
        var pipe = pump.relative(face.getOpposite());
        var tank = pump.relative(face);
        for (var pos : List.of(pipe, pump, tank, gear, motor)) require(level.isEmptyBlock(pos), "occupied " + pos);
        level.setBlockAndUpdate(tank, AllBlocks.FLUID_TANK.getDefaultState());
        level.setBlockAndUpdate(pipe, AllBlocks.FLUID_PIPE.getDefaultState());
        level.setBlockAndUpdate(pump, AllBlocks.MECHANICAL_PUMP.getDefaultState().setValue(BlockStateProperties.FACING, face));
        level.setBlockAndUpdate(gear, AllBlocks.COGWHEEL.getDefaultState().setValue(BlockStateProperties.AXIS, face.getAxis()));
        level.setBlockAndUpdate(motor, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, face.getOpposite()));
        ((CreativeMotorBlockEntity) level.getBlockEntity(motor)).generatedSpeed.setValue(128);
    }

    private String inspect(BlockPos base, Run job, String stage) {
        var biome = level.getBiome(base).unwrapKey().orElseThrow().location().toString();
        if (job.fluid.equals("minecraft:water")) {
            var requiredBiome = switch (job.name) {
                case "brine" -> "tfc:shore";
                case "borax" -> "tfc:badlands";
                default -> "minecraft:plains";
            };
            require(biome.equals(requiredBiome), job.name + " biome=" + biome);
        }
        var feed = job.input();
        boolean reject = job.volumes.isEmpty();
        var recipe = SeparationRecipe.find(level, "column", feed, base);
        if (reject) require(recipe == null, "unexpected water recipe " + biome);
        else {
            var holder = level.getRecipeManager().byKey(DestroyExtras.rl("separation/" + job.name)).orElseThrow();
            require(recipe != null && holder.value() == recipe && recipe.duration() == 100
                && recipe.inputAmount() == (job == OIL ? 100 : job.amount)
                && recipe.outputs().stream().map(FluidStack::getAmount).toList().equals(job.volumes), job.name + " " + biome);
        }
        if (stage.equals("build")) {
            for (var b : Column.TOWER.getStructure(level)) {
                var pos = base.offset(b.pos().subtract(Column.CELL));
                require(level.isEmptyBlock(pos), "occupied " + pos);
                level.setBlockAndUpdate(pos, b.state());
            }
            require(Column.TOWER.createStructure(level, base, SOUTH, null), "formation " + base);
            var input = port(base, SOUTH);
            if (job.fluid.equals("minecraft:water"))
                require(input.fill(feed, SIMULATE) == 0 && input.fill(feed, EXECUTE) == 0, "early water " + biome);
            if (job == OIL) for (int tray = 1; tray <= 4; tray++) connect(base, tray);
            return "biome=" + biome + " early=" + input.getFluidInTank(0).getAmount();
        }
        var state = (ColumnLogic.State)((IMultiblockBE<?>)level.getBlockEntity(base)).getHelper().getState();
        if (stage.equals("feed")) {
            var input = port(base, SOUTH);
            int amount = reject ? 0 : job.amount;
            require(input.fill(feed, SIMULATE) == amount && state.input().isEmpty()
                && input.fill(feed, EXECUTE) == amount && (reject ? state.input().isEmpty() : FluidStack.matches(feed, state.input())), job.name);
            var fire = base.north().below();
            require(level.isEmptyBlock(fire), "heater site");
            level.setBlockAndUpdate(fire, AllBlocks.BLAZE_BURNER.getDefaultState()
                .setValue(BlazeBurnerBlock.HEAT_LEVEL, BlazeBurnerBlock.HeatLevel.SMOULDERING));
            var fuel = BlazeBurnerBlock.tryInsert(level.getBlockState(fire), level, fire, new ItemStack(Items.COAL), false, false, false);
            require(fuel.getResult().consumesAction(), "burner");
            return "biome=" + biome + " accepted=" + amount;
        }
        int count = reject ? 0 : (job == OIL && List.of("collect", "finish").contains(stage) ? 4 : 1);
        boolean paused = job == OIL && count == 1;
        String report = "n=" + state.batches() + " feed=" + state.input().getAmount() + " blocked=" + state.blockedTray();
        require(state.batches() == count && state.progress() == 0 && (paused
            ? state.blockedTray() == 5 && FluidStack.matches(state.input(), feed.copyWithAmount(300))
            : state.input().isEmpty()), job.name + " " + report);
        var products = reject ? List.<FluidStack>of() : recipe.outputs();
        for (int i = 1; i <= 5; i++) {
            var actual = state.output(i);
            boolean pumped = job == OIL && !(paused && i == 5);
            if (pumped) {
                var drive = (PumpBlockEntity)level.getBlockEntity(pump(base, i));
                require(Math.abs(drive.getSpeed()) == 128 && actual.isEmpty(), "pump " + i + " rpm=" + drive.getSpeed() + " held=" + actual);
                actual = tank(base, i).getFluidInTank(0).copy();
            }
            int taken = stage.equals("finish") && (i == 2 || i == 3) ? 50 : 0;
            var expected = i > products.size() ? FluidStack.EMPTY
                : products.get(i-1).copyWithAmount(job.volumes.get(i-1) * count - taken);
            require(FluidStack.matches(expected, actual), job.name + " tray " + i + " got=" + actual + " expected=" + expected);
            report += " t" + i + "=" + actual.getAmount();
        }
        if (stage.equals("release")) connect(base, 5);
        if (stage.equals("collect")) {
            var result = SeparationMixer.start(level, tank(base, 2).drain(50, EXECUTE), tank(base, 3).drain(50, EXECUTE));
            require(result.startsWith("mixReady=PASS"), result);
            report += " " + result;
        }
        if (stage.equals("finish")) {
            var result = SeparationMixer.report(level);
            require(result.startsWith("mixDone=PASS"), result);
            report += " " + result;
        }
        return report;
    }
}
