package tfc.destroy.extras.reactor;

import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture.ReactionContext;
import petrolpark.mc.destroy.chemistry.legacy.LegacySpecies;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.bridge.fluid.HydrochloricAcidAdapter;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.fluids.ProcessGas;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;

/** Только расчёт на копиях. Машина списывает сырьё после проверки обеих ёмкостей. */
final class ReactorChemistry {
    enum Run {
        UV(50, 50, 0), IRON(100, 400, 2), AMMONIA(300, 30, 0);
        final int left, right, consumed;
        Run(int left, int right, int consumed) {
            this.left = left;
            this.right = right;
            this.consumed = consumed;
        }
    }

    record Batch(FluidStack product, FluidStack gas) {}
    private static LegacyMixture read(FluidStack input) {
        return LegacyMixture.readNBT(IdentifiedFluids.asMixture(input)
            .getOrDefault(DestroyDataComponents.MIXTURE, new CompoundTag()).copy());
    }

    static boolean standard(FluidStack input, ProcessGas gas) {
        return gas.matches(input) && Math.abs(read(input).getConcentrationOf(gas.molecule()) - 1F) < 0.00001F;
    }

    static Batch process(Run run, FluidStack left, FluidStack right, ItemStack iron, int kelvin, int volume) {
        if (run == Run.IRON) return dissolve(left.copyWithAmount(run.left), iron, kelvin);
        LegacyMixture a = read(left);
        LegacyMixture b = read(right);
        int amount = run.left + run.right;
        // Газовая камера меняет рабочий объём. Во внешнюю линию возвращается весь запас вещества.
        var mix = LegacyMixture.mix(Map.of(a, (double)run.left, b, (double)run.right));
        mix = resize(mix, amount, volume, kelvin);
        boolean uv = run == Run.UV;
        var context = new ReactionContext(uv ? List.of() : List.of(iron.copyWithCount(1)), uv ? 256F : 0F, false);
        for (int tick = 0; tick < 100; tick++) {
            mix.setTemperature(kelvin);
            mix.disturbEquilibrium();
            mix.reactForTick(context, 1);
            if (uv && mix.getContents(false).size() == 1) break;
        }
        LegacyMixture out = resize(mix, volume, amount, kelvin);
        if (uv) {
            if (out.getContents(false).size() != 1 || !close(out.getConcentrationOf(HYDROCHLORIC_ACID), 1)) return null;
        } else {
            float nh3 = out.getConcentrationOf(AMMONIA);
            if (!(nh3 > 0) || !close((2 * out.getConcentrationOf(NITROGEN) + nh3) * amount,
                    2 * a.getConcentrationOf(NITROGEN) * run.left)
                    || !close((out.getConcentrationOf(HYDROGEN) + 1.5 * nh3) * amount, run.right)) return null;
        }
        var product = MixtureFluid.of(amount, out);
        if (uv) product = IdentifiedFluids.identify(product);
        return new Batch(product, FluidStack.EMPTY);
    }

    private static LegacyMixture resize(LegacyMixture input, int oldVolume, int volume, int kelvin) {
        var result = new LegacyMixture();
        for (LegacySpecies molecule : input.getContents(false))
            result.addMolecule(molecule, input.getConcentrationOf(molecule) * oldVolume / volume);
        return result.setTemperature(kelvin);
    }

    private static boolean close(double actual, double expected) {
        return Double.isFinite(actual) && Math.abs(actual - expected) < 0.0001 * Math.max(1, expected);
    }

    private static Batch dissolve(FluidStack hcl, ItemStack dust, int kelvin) {
        FluidStack water = MixtureFluid.of(Run.IRON.right, LegacyMixture.pure(WATER));
        FluidStack acid = HydrochloricAcidAdapter.absorb(IdentifiedFluids.asMixture(hcl), water);
        if (acid.isEmpty()) return null;
        int volume = acid.getAmount();
        var solution = read(acid).setTemperature(kelvin);
        var context = new ReactionContext(List.of(dust.copyWithCount(Run.IRON.consumed)), 0, false);
        var remainder = solution.dissolveItems(context, volume);
        if (remainder.stream().anyMatch(stack -> !stack.isEmpty())) return null;
        double hydrogen = solution.getConcentrationOf(HYDROGEN) * volume;
        if (!close(hydrogen, 27) || !close(solution.getConcentrationOf(IRON_III) * volume, 18)
            || !close(solution.getConcentrationOf(PROTON) * volume, 46)
            || !close(solution.getConcentrationOf(CHLORIDE) * volume, 100)) return null;
        int gasVolume = (int)Math.round(hydrogen);
        var recovered = new LegacyMixture().addMolecule(HYDROGEN, (float)(hydrogen / gasVolume)).setTemperature(kelvin);
        var liquid = new LegacyMixture();
        for (var molecule : solution.getContents(false))
            if (molecule != HYDROGEN) liquid.addMolecule(molecule, solution.getConcentrationOf(molecule));
        return new Batch(MixtureFluid.of(volume, liquid.setTemperature(kelvin)),
            IdentifiedFluids.identify(MixtureFluid.of(gasVolume, recovered)));
    }
}
