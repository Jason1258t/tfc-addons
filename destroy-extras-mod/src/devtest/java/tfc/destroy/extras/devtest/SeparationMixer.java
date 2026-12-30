package tfc.destroy.extras.devtest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlockEntity;
import com.simibubi.create.content.kinetics.mixer.MixingRecipe;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.kinetics.simpleRelays.CogWheelBlock;
import com.simibubi.create.content.processing.basin.BasinBlock;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** Рабочая чаша получает только фракции из накопителей. Вторая чаша без привода служит для проверки порядка и отрицательных проб. */
final class SeparationMixer {
    private static final ResourceLocation RECIPE = ResourceLocation.parse("tfc_plans:create/gasoline_from_destroy_aromatics");
    private static final String GASOLINE = "createdieselgenerators:gasoline";
    private static final BlockPos BASIN = new BlockPos(38, -57, 8);
    private static final BlockPos CONTROL = BASIN.south(6);
    private static final BlockPos MIXER = BASIN.above(2);
    private static final BlockPos GEAR = MIXER.east();
    private static final BlockPos MOTOR = GEAR.above();

    private static String id(FluidStack stack) {
        return BuiltInRegistries.FLUID.getKey(stack.getFluid()).toString();
    }

    private static BasinBlockEntity basin(ServerLevel w, BlockPos pos) {
        if (w.getBlockEntity(pos) instanceof BasinBlockEntity basin) return basin;
        throw new IllegalStateException("Нет чаши " + pos);
    }

    private static IFluidHandler port(ServerLevel w, BlockPos pos) {
        var port = w.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
        if (port == null) throw new IllegalStateException("Нет входа чаши " + pos);
        return port;
    }

    private static LegacyMixture mixture(FluidStack sample) {
        return LegacyMixture.readNBT(sample.get(DestroyDataComponents.MIXTURE).copy());
    }

    // Две порции одной фракции могут объединиться в одном баке. Сверяем объём и компоненты до и после пробы.
    private static boolean control(ServerLevel w, MixingRecipe recipe, FluidStack first, FluidStack second) {
        var control = basin(w, CONTROL);
        var port = port(w, CONTROL);
        if (!control.isEmpty() || port.fill(first.copy(), EXECUTE) != 50 || port.fill(second.copy(), EXECUTE) != 50)
            throw new IllegalStateException("Не приняты две контрольные порции");
        boolean accepted = BasinRecipe.match(control, recipe);
        if (!FluidStack.matches(port.drain(first.copy(), EXECUTE), first)
                || !FluidStack.matches(port.drain(second.copy(), EXECUTE), second) || !control.isEmpty())
            throw new IllegalStateException("Изменился состав или объём в контрольной чаше");
        return accepted;
    }

    static String start(ServerLevel w, FluidStack xylenes, FluidStack toluene) {
        var holder = w.getRecipeManager().byKey(RECIPE);
        if (holder.isEmpty() || !(holder.get().value() instanceof MixingRecipe recipe)
                || recipe.getFluidIngredients().size() != 2 || recipe.getFluidResults().size() != 1)
            return "mixReady=FAIL recipe=" + RECIPE + " reason=" + (holder.isEmpty() ? "missing" : "shape");
        if (xylenes.getAmount() != 50 || toluene.getAmount() != 50
                || !id(xylenes).equals("destroy:mixture") || !id(toluene).equals("destroy:mixture")
                || FluidStack.isSameFluidSameComponents(xylenes, toluene))
            return "mixReady=FAIL recipe=" + RECIPE + " reason=fractions";

        for (var pos : new BlockPos[]{BASIN, BASIN.above(), CONTROL, MIXER, GEAR, MOTOR})
            if (w.getBlockEntity(pos) != null) throw new IllegalStateException("Место занято " + pos);
        var state = AllBlocks.BASIN.getDefaultState().setValue(BasinBlock.FACING, Direction.DOWN);
        w.setBlockAndUpdate(CONTROL, state);
        boolean sameX = control(w, recipe, xylenes, xylenes);
        boolean sameT = control(w, recipe, toluene, toluene);
        boolean reverse = control(w, recipe, toluene, xylenes);
        var t = recipe.getFluidIngredients().get(0);
        var x = recipe.getFluidIngredients().get(1);
        boolean tt = t.test(toluene), tx = t.test(xylenes), xt = x.test(toluene), xx = x.test(xylenes);
        // Контроль на копиях: после смешения равных объёмов обе концентрации ниже порогов.
        var blend = LegacyMixture.mix(Map.of(mixture(xylenes), 50d, mixture(toluene), 50d));
        var sample = MixtureFluid.of(50, blend);
        boolean premixed = control(w, recipe, sample, sample);
        boolean blendT = t.test(sample), blendX = x.test(sample);
        var result = recipe.getFluidResults().getFirst();

        w.setBlockAndUpdate(BASIN.above(), Blocks.AIR.defaultBlockState());
        w.setBlockAndUpdate(BASIN, state);
        w.setBlockAndUpdate(MIXER, AllBlocks.MECHANICAL_MIXER.getDefaultState());
        // Миксер приводится боковым зацеплением малой шестерни, прямой вал не подходит.
        w.setBlockAndUpdate(GEAR, AllBlocks.COGWHEEL.getDefaultState().setValue(CogWheelBlock.AXIS, Direction.Axis.Y));
        w.setBlockAndUpdate(MOTOR, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(CreativeMotorBlock.FACING, Direction.DOWN));
        if (!(w.getBlockEntity(MOTOR) instanceof CreativeMotorBlockEntity motor)
                || !(w.getBlockEntity(MIXER) instanceof MechanicalMixerBlockEntity))
            throw new IllegalStateException("Не собран привод миксера");
        var basin = basin(w, BASIN);
        var port = port(w, BASIN);
        if (!basin.isEmpty()) throw new IllegalStateException("Непустая чаша");
        int xIn = port.fill(xylenes.copy(), EXECUTE);
        int tIn = port.fill(toluene.copy(), EXECUTE);
        boolean pair = BasinRecipe.match(basin, recipe);
        var input = basin.inputTank.getCapability();
        var layout = BasinInputs.inspect(input.getTanks(), input::getFluidInTank, FluidStack::isEmpty,
            stack -> FluidStack.matches(stack, xylenes), stack -> FluidStack.matches(stack, toluene));
        boolean separate = layout.separate();
        boolean outputEmpty = basin.getTanks().getSecond().isEmpty();
        boolean ok = t.amount() == 50 && x.amount() == 50 && tt && !tx && !xt && xx && !sameX && !sameT
                && !premixed && !blendT && !blendX && outputEmpty
                && xIn == 50 && tIn == 50 && pair && reverse && separate && id(result).equals(GASOLINE) && result.getAmount() == 100;
        if (ok) {
            motor.generatedSpeed.setValue(128);
            basin.notifyChangeOfContents();
        }
        return "mixReady=" + (ok ? "PASS" : "FAIL") + " recipe=" + RECIPE + " xIn=" + xIn + " tIn=" + tIn
            + " tAcceptT=" + tt + " tAcceptX=" + tx + " xAcceptT=" + xt + " xAcceptX=" + xx
            + " sameX=" + sameX + " sameT=" + sameT + " pair=" + pair + " reverse=" + reverse + " separate=" + separate
            + " tanks=" + layout.tanks() + " occupied=" + layout.occupied() + " xSlot=" + layout.xSlot() + " tSlot=" + layout.tSlot()
            + " premixed=" + premixed + " blendT=" + blendT + " blendX=" + blendX + " outputEmpty=" + outputEmpty
            + " result=" + id(result) + "*" + result.getAmount();
    }

    static String report(ServerLevel w) {
        if (!(w.getBlockEntity(MIXER) instanceof MechanicalMixerBlockEntity mixer))
            return "mixDone=FAIL reason=no_mixer";
        var basin = basin(w, BASIN);
        int input = 0, output = 0, gasoline = 0, items = 0;
        var in = basin.inputTank.getCapability();
        var out = basin.getTanks().getSecond().getCapability();
        for (int i = 0; i < in.getTanks(); i++) input += in.getFluidInTank(i).getAmount();
        for (int i = 0; i < out.getTanks(); i++) {
            var fluid = out.getFluidInTank(i);
            output += fluid.getAmount();
            if (!fluid.isEmpty() && id(fluid).equals(GASOLINE)) gasoline += fluid.getAmount();
        }
        for (var inventory : basin.getInvs())
            for (int i = 0; i < inventory.getSlots(); i++) items += inventory.getStackInSlot(i).getCount();
        float rpm = mixer.getSpeed();
        boolean ok = Math.abs(rpm) == 128 && mixer.isSpeedRequirementFulfilled() && input == 0
            && output == 100 && gasoline == 100 && items == 0 && basin(w, CONTROL).isEmpty();
        return "mixDone=" + (ok ? "PASS" : "FAIL") + " rpm=" + rpm + " input=" + input
            + " output=" + output + " gasoline=" + gasoline + " items=" + items;
    }
}
