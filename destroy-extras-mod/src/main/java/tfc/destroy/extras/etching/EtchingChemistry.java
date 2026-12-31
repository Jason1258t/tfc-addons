package tfc.destroy.extras.etching;

import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.DestroyFluids;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.fluids.ProcessFraction;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;

/** Cu + 2 Fe(III) → Cu(II) + 2 Fe(II) в существующей Destroy-смеси. */
public final class EtchingChemistry {
    public static final String SPENT_TRANSLATION_KEY = "destroy_extras.fluid.spent_etchant";

    private EtchingChemistry() {}

    /** Не передавать на пересборку в Destroy составы, которые он прочитает лишь частично. */
    public static boolean intact(FluidStack stack) {
        if (stack.isEmpty()) return true;
        if (DestroyFluids.isMixture(stack) || stack.is(IdentifiedFluids.ETCHANT.get())
            || stack.is(IdentifiedFluids.FLOWING_ETCHANT.get()) || stack.has(DestroyDataComponents.MIXTURE))
            return ProcessFraction.read(stack) != null;
        return true;
    }

    static boolean isPureAcidGas(FluidStack stack) {
        if (stack.isEmpty() || !intact(stack)) return false;
        LegacyMixture acid = mixture(stack);
        return acid.getContents(false).size() == 1 && acid.getConcentrationOf(DestroyMolecules.HYDROCHLORIC_ACID) > 0;
    }

    public static boolean canEtch(FluidStack input, int amount, float copperMoles) {
        if (input.isEmpty() || input.getAmount() < amount || amount <= 0 || !Float.isFinite(copperMoles)
            || copperMoles <= 0 || !input.has(DestroyDataComponents.MIXTURE) || !intact(input)) return false;
        double ferric = mixture(input).getConcentrationOf(DestroyMolecules.IRON_III) * (double) amount;
        return Double.isFinite(ferric) && ferric + 0.0001 >= 2.0 * copperMoles
            && (DestroyFluids.isMixture(input) || input.is(IdentifiedFluids.ETCHANT.get()) || input.is(IdentifiedFluids.FLOWING_ETCHANT.get()));
    }

    /** Сохраняет объём, температуру и все не участвующие в реакции компоненты входной смеси. */
    public static FluidStack spentEtchant(FluidStack input, int amount, float copperMoles) {
        if (!canEtch(input, amount, copperMoles)) return FluidStack.EMPTY;
        LegacyMixture result = mixture(input);
        float ferricChange = (float) (-2.0 * copperMoles / amount);
        result.addMolecule(DestroyMolecules.IRON_III, ferricChange);
        result.addMolecule(DestroyMolecules.IRON_II, -ferricChange);
        result.addMolecule(DestroyMolecules.COPPER_II, (float) (copperMoles / amount));
        return MixtureFluid.of(amount, result, SPENT_TRANSLATION_KEY);
    }

    public static double moles(FluidStack stack, petrolpark.mc.destroy.chemistry.legacy.LegacySpecies molecule) {
        return stack.isEmpty() || !intact(stack) ? 0 : mixture(stack).getConcentrationOf(molecule) * stack.getAmount();
    }

    private static LegacyMixture mixture(FluidStack stack) {
        CompoundTag tag = stack.getOrDefault(DestroyDataComponents.MIXTURE, new CompoundTag());
        return LegacyMixture.readNBT(tag.copy());
    }
}
