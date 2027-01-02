package tfc.destroy.extras.devtest;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;
import static tfc.destroy.extras.devtest.MetalsTest.*;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.processing.basin.BasinBlock;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import petrolpark.mc.destroy.content.processing.dynamo.DynamoBlockEntity;
import petrolpark.mc.destroy.core.pollution.PollutionHelper;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.LegacySpecies;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import petrolpark.mc.destroy.core.chemistry.basinreaction.ReactionInBasinRecipe;
import petrolpark.mc.destroy.core.chemistry.basinreaction.ExtendedBasinBehaviour;

/** Three static controls and three dynamo runs, fed only by recovered solution. */
final class DustTest {
    private static final String DUST = "destroy_extras:copper_dust";
    private static final BlockPos BASE = new BlockPos(4, -49, 39);

    private record Trial(int input, float concentration, int expected) {}
    private static final Trial[] TRIALS = new Trial[3];

    static void run(CommandSourceStack source) {
        var level = source.getLevel();
        var recipes = level.getRecipeManager();
        var copper = (BasinRecipe) recipes.byKey(id("destroy:electrolysis/copper_electrolysis")).orElseThrow().value();
        for (String pair : List.of("copper/copper_ii", "nickel/nickel_ion", "iron/iron_iii", "lead/lead_ii",
                "zinc/zinc_ion", "chromium/chromium_iii")) {
            String[] parts = pair.split("/");
            var r = (BasinRecipe) recipes.byKey(id("destroy:electrolysis/" + parts[0] + "_electrolysis")).orElseThrow().value();
            var ion = LegacySpecies.getMolecule("destroy:" + parts[1]);
            var in = r.getFluidIngredients().getFirst();
            var result = r.getRollableResults().getFirst().getStack();
            require(in.amount() == 25 && r.getProcessingDuration() == 200
                && result.getCount() == 1 && result.is(stack("destroy_extras:" + parts[0] + "_dust", 1).getItem()), pair);
            StringBuilder accepted = new StringBuilder();
            for (float c : new float[]{Math.nextDown(.30F), .30F, Math.nextDown(.36F), .36F, .40F, .50F, Math.nextUp(.50F)}) {
                boolean match = in.test(salt(ion, c, 25));
                accepted.append(match ? '1' : '0');
            }
            require(accepted.toString().equals("0001110"), pair + " " + accepted);
            require(!in.test(salt(ion, .4F, 24)) && !in.test(MixtureFluid.of(25, new LegacyMixture().addMolecule(ion, .4F))),
                pair + " missing volume or counter-ion");
            source.sendSystemMessage(Component.literal("B1 window " + pair + " " + accepted + " dose=" + in.amount()));
        }
        // A whole batch at the new inclusive limit, one mB short, and the previous float.
        measure(source, basin(source, 0), copper, salt(COPPER_II, .36F, 150), "limit");
        measure(source, basin(source, 1), copper, salt(COPPER_II, .36F, 149), "short");
        measure(source, basin(source, 2), copper, salt(COPPER_II, Math.nextDown(.36F), 150), "below");
    }

    // Create publishes BlockEntityBehaviourEvent during initialization on the first server tick.
    static void install(CommandSourceStack source) {
        for (int i = 3; i < 9; i++) basin(source, i);
    }

    private static BasinBlockEntity ready(CommandSourceStack source, int i) {
        var bowl = (BasinBlockEntity) source.getLevel().getBlockEntity(BASE.east(i * 3));
        require(bowl != null && bowl.isEmpty() && bowl.getBehaviour(ExtendedBasinBehaviour.TYPE) != null,
            "basin not initialized or not empty " + i);
        return bowl;
    }

    static void recover(CommandSourceStack source) {
        var level = source.getLevel();
        var copper = (BasinRecipe) level.getRecipeManager().byKey(id("destroy:electrolysis/copper_electrolysis"))
            .orElseThrow().value();
        // Six actual dust inputs supply 54 units. Use water to target the nominal and two edge compositions.
        for (int i = 0; i < 3; i++) {
            var bowl = ready(source, i + 3);
            int target = new int[]{146, 176, 152}[i];
            int volume = target;
            // Adjust for the ions' own volume and Destroy's truncation before rounding the liquid phase.
            float ambient = PollutionHelper.getLocalTemperature(level, bowl.getBlockPos());
            for (int attempt = 0; attempt < 4; attempt++) {
                var sim = read(acid(volume));
                var trial = sim.reactInBasin(volume, List.of(stack(DUST, 6)), 0, ambient);
                var phases = sim.separatePhases(trial.amount());
                int ml = (int)Math.round(phases.liquidVolume());
                if (Math.abs(ml - target) <= 1 || attempt == 3) {
                    source.sendSystemMessage(Component.literal("B1 phase target=" + target + " input=" + volume
                        + " recalc=" + trial.amount() + " liquid=" + phases.liquidVolume() + " rounded=" + ml
                        + " gas=" + phases.gasVolume() + " H2=" + phases.gasMixture().getConcentrationOf(HYDROGEN)));
                    break;
                }
                volume += target - ml;
                require(volume > 0 && volume < 1000, "phase volume " + volume);
            }
            var reagent = acid(volume);
            var solids = stack(DUST, 6);
            var probe = read(reagent);
            var left = probe.dissolveItems(new LegacyMixture.ReactionContext(List.of(solids.copy()), 0, false), volume);
            float units = probe.getConcentrationOf(COPPER_II) * volume;
            require(left.stream().allMatch(s -> s.isEmpty()) && Math.abs(units - 54) < .001, "dissolve " + units);
            var reaction = ReactionInBasinRecipe.create(List.of(reagent.copy()), List.of(solids.copy()), bowl);
            require(reaction != null && reaction.getRollableResults().isEmpty(), "Cu reaction " + volume);
            var product = reaction.getFluidResults().getFirst();
            require(bowl.inputTank.getCapability().fill(reagent.copy(), EXECUTE) == volume, "acid fill");
            bowl.getInvs().getFirst().setStackInSlot(0, solids);
            require(BasinRecipe.match(bowl, reaction) && BasinRecipe.apply(bowl, reaction), "dissolution transaction");
            var drained = bowl.getTanks().getSecond().getCapability().drain(1000, EXECUTE);
            require(FluidStack.matches(drained, product) && bowl.isEmpty(), "dissolution balance " + drained);
            var cell = ready(source, i + 6);
            int ml = drained.getAmount();
            float c = read(drained).getConcentrationOf(COPPER_II);
            int expected = copper.getFluidIngredients().getFirst().test(drained) ? ml / 25 : 0;
            require((c >= .36F) == (i == 0) && expected == (i == 0 ? ml / 25 : 0), "wrong guard " + c);
            TRIALS[i] = new Trial(ml, c, expected);
            source.sendSystemMessage(Component.literal("B1 dissolve dust=6 Cu=" + units + " acid=" + volume
                + " H+=112 liquid=" + ml + " c=" + c + " CuLiquid=" + ml*c + " expected=" + expected));
            require(Math.abs(ml - target) <= 1 && c >= .30F && c <= .50F, "recovered concentration " + c);
            var pos = cell.getBlockPos();
            level.setBlockAndUpdate(pos.above(2), BuiltInRegistries.BLOCK.get(id("destroy:dynamo")).defaultBlockState());
            level.setBlockAndUpdate(pos.above(3), AllBlocks.CREATIVE_MOTOR.getDefaultState()
                .setValue(CreativeMotorBlock.FACING, Direction.DOWN));
            ((CreativeMotorBlockEntity) level.getBlockEntity(pos.above(3))).generatedSpeed.setValue(128);
            require(cell.inputTank.getCapability().fill(drained, EXECUTE) == ml
                && BasinRecipe.match(cell, copper) == (expected > 0), "recovered input");
            cell.notifyChangeOfContents();
        }
    }

    private static FluidStack acid(int volume) {
        return MixtureFluid.of(volume, new LegacyMixture().addMolecule(PROTON, 112F / volume)
            .addMolecule(CHLORIDE, 112F / volume).addMolecule(WATER, WATER.getPureConcentration()).setTemperature(298));
    }

    static void result(CommandSourceStack source) {
        for (int i = 0; i < TRIALS.length; i++) {
            var trial = TRIALS[i];
            var pos = BASE.east((i + 6) * 3);
            var cell = (BasinBlockEntity)source.getLevel().getBlockEntity(pos);
            var dynamo = (DynamoBlockEntity)source.getLevel().getBlockEntity(pos.above(2));
            int left = 0, dust = 0;
            for (var tank : cell.getTanks()) {
                var port = tank.getCapability();
                for (int j = 0; j < port.getTanks(); j++) left += port.getFluidInTank(j).getAmount();
            }
            for (var inv : cell.getInvs()) for (int j = 0; j < inv.getSlots(); j++) {
                var stack = inv.getStackInSlot(j);
                require(stack.isEmpty() || stack.is(stack(DUST, 1).getItem()), "unexpected " + stack);
                dust += stack.getCount();
            }
            var text = "B1 dynamo rpm=" + dynamo.getSpeed() + " c=" + trial.concentration
                + " in=" + trial.input + " drained=" + (trial.input-left) + " left=" + left + " dust=6->" + dust;
            source.sendSystemMessage(Component.literal(text));
            require(Math.abs(dynamo.getSpeed()) == 128 && dust == trial.expected && left == trial.input - dust * 25, text);
            require(dust <= 6 && dust * 9 <= (trial.input - left) * trial.concentration + .0001F, text);
            require(dust * 9 + left * trial.concentration <= 54.001F, text);
        }
    }

    private static LegacyMixture read(FluidStack fluid) {
        return LegacyMixture.readNBT(fluid.getOrDefault(DestroyDataComponents.MIXTURE, new CompoundTag()).copy());
    }

    private static FluidStack salt(LegacySpecies ion, float concentration, int volume) {
        return MixtureFluid.of(volume, new LegacyMixture().addMolecule(ion, concentration)
            .addMolecule(CHLORIDE, concentration * ion.getCharge()).addMolecule(WATER, 40));
    }

    private static BasinBlockEntity basin(CommandSourceStack source, int i) {
        var level = source.getLevel();
        var pos = BASE.east(i * 3);
        require(level.isEmptyBlock(pos), "occupied " + pos);
        level.setBlockAndUpdate(pos, AllBlocks.BASIN.getDefaultState().setValue(BasinBlock.FACING, Direction.DOWN));
        return (BasinBlockEntity) level.getBlockEntity(pos);
    }

    private static void measure(CommandSourceStack source, BasinBlockEntity basin, BasinRecipe recipe,
                                FluidStack solution, String label) {
        int initial = solution.getAmount();
        float concentration = read(solution).getConcentrationOf(COPPER_II);
        var port = basin.inputTank.getCapability();
        require(port.fill(solution.copy(), EXECUTE) == initial, "electrolysis fill " + label);
        int batches = 0;
        while (BasinRecipe.match(basin, recipe)) {
            require(batches < initial / 25 && BasinRecipe.apply(basin, recipe), "extra batch " + label);
            batches++;
        }
        int remaining = 0, dust = 0;
        for (int i = 0; i < port.getTanks(); i++) remaining += port.getFluidInTank(i).getAmount();
        for (var inventory : basin.getInvs()) for (int i = 0; i < inventory.getSlots(); i++) {
            var output = inventory.getStackInSlot(i);
            if (!output.isEmpty()) {
                require(output.is(stack(DUST, 1).getItem()), "unexpected output " + output);
                dust += output.getCount();
            }
        }
        source.sendSystemMessage(Component.literal("B1 Cu " + label + " liquid=" + initial + " c=" + concentration
            + " CuLiquid=" + initial * concentration + " spent=" + (initial - remaining) + " remainder=" + remaining
            + " dustOut=" + dust + " CuOut=" + dust * 9));
        require(remaining == initial - 25*batches && dust == batches
            && batches == (recipe.getFluidIngredients().getFirst().test(solution) ? initial/25 : 0), "rounding " + label);
    }
}
