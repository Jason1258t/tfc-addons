package tfc.destroy.extras.fluids;

import com.simibubi.create.content.fluids.VirtualFluid;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.DestroyFluids;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.etching.EtchingChemistry;

/** Идентификатор меняется, фактический состав, температура и прочие компоненты остаются побитно прежними. */
public final class IdentifiedFluids {
    private static final DeferredRegister<FluidType> TYPES = DeferredRegister.create(NeoForgeRegistries.Keys.FLUID_TYPES, DestroyExtras.MOD_ID);
    private static final DeferredRegister<Fluid> FLUIDS = DeferredRegister.create(Registries.FLUID, DestroyExtras.MOD_ID);
    public static final DeferredHolder<FluidType, FluidType> ETCHANT_TYPE = TYPES.register("etching_solution",
        () -> new FluidType(FluidType.Properties.create().descriptionId("fluid.destroy_extras.etching_solution")));
    public static final DeferredHolder<Fluid, VirtualFluid> ETCHANT = FLUIDS.register("etching_solution",
        () -> VirtualFluid.createSource(properties()));
    public static final DeferredHolder<Fluid, VirtualFluid> FLOWING_ETCHANT = FLUIDS.register("flowing_etching_solution",
        () -> VirtualFluid.createFlowing(properties()));
    /** Минимум действующего рецепта L1: 2 × 3 моль Cu / 250 мБ. */
    public static final float MINIMUM_FERRIC_CONCENTRATION = 0.024F;

    private IdentifiedFluids() {}
    private static BaseFlowingFluid.Properties properties() {
        return new BaseFlowingFluid.Properties(ETCHANT_TYPE, ETCHANT, FLOWING_ETCHANT);
    }
    public static void register(IEventBus bus) {
        ProcessGas.register(TYPES, FLUIDS);
        ProcessFraction.register(TYPES, FLUIDS);
        TYPES.register(bus);
        FLUIDS.register(bus);
    }

    /** null означает повреждённую или постороннюю жидкость, FRACTION — пригодную без отдельного ID. */
    private static Fluid identity(FluidStack raw) {
        if (!DestroyFluids.isMixture(raw)) return null;
        var composition = ProcessFraction.read(raw);
        if (composition == null) return null;
        var gas = ProcessGas.detect(raw);
        if (gas != null) return gas.fluid();
        var pure = composition.pure();
        if (pure != null) return pure.fluid();
        if (composition.containsLiquid(DestroyMolecules.WATER)
            && composition.containsLiquid(DestroyMolecules.IRON_III)
            && EtchingChemistry.canEtch(raw.copyWithAmount(250), 250, 3.0F)) return ETCHANT.get();
        return ProcessFraction.FRACTION.fluid();
    }

    public static boolean recognises(FluidStack stack) {
        Fluid id = identity(stack);
        return id != null && id != ProcessFraction.FRACTION.fluid();
    }

    /** Анализатор оставляет непознанную смесь без изменений. */
    public static FluidStack identify(FluidStack stack) {
        Fluid id = identity(stack);
        return id == null || id == ProcessFraction.FRACTION.fluid() ? stack.copy() : convert(stack, id);
    }

    /** Разделитель всегда выдаёт технологическую жидкость. Неверный состав запрещает запуск. */
    public static FluidStack fraction(FluidStack raw) {
        Fluid id = identity(raw);
        return id == null ? FluidStack.EMPTY : convert(raw, id);
    }

    private static FluidStack convert(FluidStack stack, Fluid target) {
        var result = ProcessGas.convert(stack, target);
        var tag = stack.get(DestroyDataComponents.MIXTURE);
        if (tag != null) result.set(DestroyDataComponents.MIXTURE, tag.copy());
        return result;
    }

    /** Восстанавливаем стек без пересборки смеси. Поддельный ID не меняет вещество. */
    public static FluidStack asMixture(FluidStack stack) {
        if (stack.isEmpty()) return FluidStack.EMPTY;
        Fluid expected = null;
        if (stack.is(ETCHANT.get()) || stack.is(FLOWING_ETCHANT.get())) expected = ETCHANT.get();
        for (var gas : ProcessGas.values()) if (gas.named(stack)) expected = gas.fluid();
        for (var entry : ProcessFraction.values()) if (entry.named(stack)) expected = entry.fluid();
        if (expected == null) return stack;
        FluidStack raw = convert(stack, DestroyFluids.MIXTURE.get().getSource());
        return identity(raw) == expected ? raw : FluidStack.EMPTY;
    }
}
