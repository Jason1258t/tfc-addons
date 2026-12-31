package tfc.destroy.extras.separation;

import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.DestroyFluids;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.fluids.ProcessFraction;

/** Упрощённое игровое разделение без запуска реакций или машин Destroy. */
public final class MixtureSeparation {
    private MixtureSeparation() {}

    public static FluidStack example() {
        return MixtureFluid.of(1000, new LegacyMixture()
            .addMolecule(WATER, WATER.getPureConcentration() * .5F)
            .addMolecule(ETHANOL, ETHANOL.getPureConcentration() * .25F)
            .addMolecule(TOLUENE, TOLUENE.getPureConcentration() * .25F).setTemperature(298.15F));
    }

    private record Entry(String id, CompoundTag tag, double volume, double mass) {}
    private record Unit(List<Entry> entries, double volume, double key) {}

    static SeparationRecipe plan(String machine, FluidStack input) {
        boolean column = machine.equals("column");
        if (!column && !machine.equals("centrifuge")) return null;
        FluidStack raw = IdentifiedFluids.asMixture(input);
        if (!DestroyFluids.isMixture(raw)) return null;
        var mix = ProcessFraction.read(raw);
        if (mix == null || mix.parts().size() < 2) return null;
        var data = raw.get(DestroyDataComponents.MIXTURE);
        var contents = data.getList("Contents", Tag.TAG_COMPOUND);
        var units = new ArrayList<Unit>();
        var ions = new ArrayList<Entry>();
        for (int i = 0; i < mix.parts().size(); i++) {
            var part = mix.parts().get(i);
            var species = part.species();
            double mass = (double)part.concentration() * species.getMass();
            double volume = mass / species.getDensity();
            double key = column ? species.getBoilingPoint() : species.getDensity();
            if (!(volume > 0) || !Double.isFinite(volume) || !Double.isFinite(key) || key <= 0) return null;
            var entry = new Entry(species.getFullID(), contents.getCompound(i), volume, mass);
            if (species.getCharge() == 0) units.add(new Unit(List.of(entry), volume, key));
            else ions.add(entry);
        }
        // Ионы не расходятся по разным бакам. В колонне они остаются в кубе.
        if (!ions.isEmpty()) {
            ions.sort(Comparator.comparing(Entry::id));
            double volume = ions.stream().mapToDouble(Entry::volume).sum();
            double density = ions.stream().mapToDouble(Entry::mass).sum() / volume;
            units.add(new Unit(ions, volume, column ? Double.MAX_VALUE : density));
        }
        units.sort(Comparator.comparing(u -> u.entries.getFirst().id));
        var groups = FractionMath.groups(units.stream().mapToDouble(Unit::key).toArray(), column ? 5 : 2);
        if (groups.isEmpty() || input.getAmount() < groups.size()) return null;

        var weights = groups.stream().mapToDouble(group ->
            group.stream().mapToDouble(i -> units.get(i).volume).sum()).toArray();
        int[] amounts = FractionMath.allocate(input.getAmount(), weights);
        var products = new ArrayList<FluidStack>();
        for (int i = 0; i < groups.size(); i++) {
            var list = new ListTag();
            for (int index : groups.get(i)) for (var entry : units.get(index).entries) {
                var tag = entry.tag.copy();
                double moles = (double)tag.getFloat("Concentration") * input.getAmount() / 1000;
                float concentration = (float)(moles * 1000 / amounts[i]);
                if (!Float.isFinite(concentration) || concentration <= 0) return null;
                tag.putFloat("Concentration", concentration);
                list.add(tag);
            }
            var output = raw.copyWithAmount(amounts[i]);
            var component = data.copy();
            component.remove("TranslationKey");
            component.putBoolean("AtEquilibrium", false);
            component.put("Contents", list);
            output.set(DestroyDataComponents.MIXTURE, component);
            var identified = IdentifiedFluids.fraction(output);
            if (identified.isEmpty()) return null;
            products.add(identified);
        }
        return SeparationRecipe.dynamic(machine, input, products, column ? 100 : 125);
    }
}
