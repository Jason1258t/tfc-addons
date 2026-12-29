package tfc.destroy.extras.metallurgy;

import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;

import java.util.List;
import java.util.Set;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.DestroyFluids;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.fluids.ProcessGas;
import tfc.destroy.extras.fluids.ProcessFraction;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

/** Игровая модель разделения M13. Учитываем только одну порцию, даже если на входе полный бак. */
public final class EtchantRegeneration {
    private EtchantRegeneration() {}

    public static List<FluidStack> plan(MetallurgyRecipe recipe, FluidStack feed, FluidStack gas) {
        var ingredients = recipe.getFluidIngredients();
        if (!recipe.regeneration() || ingredients.size() != 2 || !DestroyFluids.isMixture(feed)
            || !ProcessGas.CHLORINE.matches(gas)) return List.of();
        int dose = ingredients.get(1).amount();
        var tag = feed.get(DestroyDataComponents.MIXTURE);
        if (tag == null || ProcessFraction.read(feed) == null || ProcessFraction.read(gas) == null
            || tag.contains("Results") || gas.get(DestroyDataComponents.MIXTURE).contains("Results")
            || feed.getAmount() < 250 || gas.getAmount() < dose) return List.of();
        var solution = LegacyMixture.readNBT(tag.copy(), false);
        var parts = solution.getContents(false);
        float temp = solution.getTemperature();
        if (parts.size() != tag.getList("Contents", Tag.TAG_COMPOUND).size()
            || !Set.of(IRON_II, IRON_III, COPPER_II, CHLORIDE, WATER, PROTON).containsAll(parts)
            || !Float.isFinite(temp) || temp <= 0 || temp >= WATER.getBoilingPoint()) return List.of();
        for (var part : parts) {
            float c = solution.getConcentrationOf(part);
            if (!Float.isFinite(c) || c <= 0 || solution.getState(part) != 0) return List.of();
        }
        var chlorine = IdentifiedFluids.asMixture(gas);
        if (chlorine.isEmpty() || LegacyMixture.readNBT(chlorine.get(DestroyDataComponents.MIXTURE).copy(), false)
                .getConcentrationOf(CHLORINE) != 1F
            || !ingredients.get(0).test(feed) || !ingredients.get(1).test(chlorine)) return List.of();

        float ferrous = solution.getConcentrationOf(IRON_II) * 250;
        float ferric = solution.getConcentrationOf(IRON_III) * 250;
        float copper = solution.getConcentrationOf(COPPER_II) * 250;
        float acid = solution.getConcentrationOf(PROTON) * 250;
        float chloride = solution.getConcentrationOf(CHLORIDE) * 250;
        float water = solution.getConcentrationOf(WATER);
        if (water <= 0 || !Float.isFinite(chloride)
            || Math.abs(2 * ferrous + 3 * ferric + 2 * copper + acid - chloride) > .001F
            || ferrous < 2 * dose || chloride < 2 * copper) return List.of();

        // 2 Fe(II) + Cl₂ → 2 Fe(III) + 2 Cl⁻. Непрореагировавшее железо остаётся в возврате.
        var main = new LegacyMixture().addMolecule(WATER, water)
            .addMolecule(IRON_III, (ferric + 2 * dose) / 200)
            .addMolecule(CHLORIDE, (chloride + 2 * dose - 2 * copper) / 200);
        if (ferrous > 2 * dose) main.addMolecule(IRON_II, (ferrous - 2 * dose) / 200);
        if (acid > 0) main.addMolecule(PROTON, acid / 200);
        var side = new LegacyMixture().addMolecule(WATER, water).setTemperature(temp);
        if (copper > 0) side.addMolecule(COPPER_II, copper / 50).addMolecule(CHLORIDE, 2 * copper / 50);
        return List.of(MixtureFluid.of(200, main.setTemperature(temp), "destroy_extras.fluid.regenerated_ferric_chloride"),
            copper > 0 ? MixtureFluid.of(50, side, "destroy_extras.fluid.copper_chloride") : MixtureFluid.of(50, side));
    }
}
